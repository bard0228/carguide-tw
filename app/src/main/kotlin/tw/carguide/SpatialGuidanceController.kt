package tw.carguide

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tw.carguide.core.model.ParsedNotification
import tw.carguide.core.parser.NavigationRuntime
import tw.carguide.core.parser.NotificationParser
import tw.carguide.core.spatial.AndroidSqliteRoadDataSource
import tw.carguide.core.spatial.DecisionDiagnostics
import tw.carguide.core.spatial.GpsSample
import tw.carguide.core.spatial.GuidanceDecisionEngine
import tw.carguide.core.spatial.HotfixInterchangeRepository
import tw.carguide.core.spatial.SpatialMatcher
import tw.carguide.feature.audio.NavigationTtsManager
import tw.carguide.feature.auto.CoolwalkCompatibilityMode
import tw.carguide.feature.auto.CoolwalkRuntimeConfig
import java.io.File
import kotlin.math.roundToInt

/**
 * Process-level coordinator bridging `:core-spatial` (`taiwan_roads.sqlite` +
 * user-editable `hotfix_interchanges.json`), `:feature-audio` (`NavigationTtsManager`),
 * `:feature-auto` (`CoolwalkRuntimeConfig`), and [NavigationRuntime].
 */
object SpatialGuidanceController {

    private const val PREFS_NAME = "carguide_prefs"
    private const val KEY_TTS_ENABLED = "tts_enabled"
    private const val KEY_VOICE_PROFILE = "tts_voice_profile"
    private const val KEY_COOLWALK_ENABLED = "coolwalk_enabled"
    private const val KEY_COOLWALK_COMPAT_MODE = "coolwalk_compat_mode"
    private const val KEY_AUTO_OVERLAY_MAPS = "auto_overlay_on_maps"
    private const val KEY_LANE_INFERENCE = "lane_count_inference_enabled"
    private const val KEY_AUTO_COLLAPSE = "auto_collapse_enabled"
    private const val KEY_OVERLAY_OPACITY = "overlay_opacity"

    private var dataSource: AndroidSqliteRoadDataSource? = null
    private var hotfixRepo: HotfixInterchangeRepository? = null
    private var hotfixFile: File? = null
    private var engine: GuidanceDecisionEngine? = null
    private var ttsManager: NavigationTtsManager? = null

    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var simulationJob: Job? = null
    private var ttsObserverJob: Job? = null
    private var liveEvalJob: Job? = null

    @Volatile
    private var latestGpsSample: GpsSample? = null

    @Volatile
    private var latestLiveNotification: ParsedNotification? = null

    @Volatile
    private var isGpsListening: Boolean = false

    private var locationManager: LocationManager? = null

    @Volatile
    private var lastRawLocation: Location? = null

    private val gpsListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val speedKmh = if (location.hasSpeed()) {
                (location.speed * 3.6f).roundToInt().coerceAtLeast(0)
            } else {
                0
            }
            val prevLoc = lastRawLocation
            val derivedBearing = if (prevLoc != null && prevLoc.distanceTo(location) >= 3f) {
                (prevLoc.bearingTo(location) + 360f) % 360f
            } else {
                latestGpsSample?.headingDeg ?: 0f
            }
            val heading = if (location.hasBearing() && location.bearing != 0f) {
                location.bearing
            } else {
                derivedBearing
            }
            val acc = if (location.hasAccuracy()) location.accuracy else 20f
            lastRawLocation = location
            latestGpsSample = GpsSample(
                lat = location.latitude,
                lng = location.longitude,
                headingDeg = heading,
                speedKmh = speedKmh,
                accuracyMeters = acc,
                timestampMs = System.currentTimeMillis()
            )
            val liveNotif = latestLiveNotification
            if (liveNotif != null && liveNotif.isValid) {
                evaluateLiveAsync(liveNotif)
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    private val _lastDiagnostics = MutableStateFlow(DecisionDiagnostics())
    val lastDiagnostics: StateFlow<DecisionDiagnostics> = _lastDiagnostics.asStateFlow()

    private val _hotfixCount = MutableStateFlow(0)
    val hotfixCount: StateFlow<Int> = _hotfixCount.asStateFlow()

    private val _isSimulatingSequence = MutableStateFlow(false)
    val isSimulatingSequence: StateFlow<Boolean> = _isSimulatingSequence.asStateFlow()

    private val _ttsEnabled = MutableStateFlow(true)
    val ttsEnabled: StateFlow<Boolean> = _ttsEnabled.asStateFlow()

    private val _voiceProfile = MutableStateFlow(NavigationTtsManager.VoiceProfile.STANDARD_FEMALE)
    val voiceProfile: StateFlow<NavigationTtsManager.VoiceProfile> = _voiceProfile.asStateFlow()

    private val _lastSpokenText = MutableStateFlow("")
    val lastSpokenText: StateFlow<String> = _lastSpokenText.asStateFlow()

    private val _autoOverlayOnMaps = MutableStateFlow(false)
    val autoOverlayOnMaps: StateFlow<Boolean> = _autoOverlayOnMaps.asStateFlow()

    private val _laneCountInferenceEnabled = MutableStateFlow(true)
    val laneCountInferenceEnabled: StateFlow<Boolean> = _laneCountInferenceEnabled.asStateFlow()

    @Synchronized
    fun ensureInitialized(context: Context) {
        if (engine != null) return
        runCatching {
            val appCtx = context.applicationContext
            val ds = AndroidSqliteRoadDataSource.openFromAssetsOrStorage(appCtx)
            val (repo, file) = HotfixInterchangeRepository.loadOrSeedOnAndroid(appCtx)
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val savedTts = prefs.getBoolean(KEY_TTS_ENABLED, true)
            val savedVoice = runCatching {
                NavigationTtsManager.VoiceProfile.valueOf(
                    prefs.getString(KEY_VOICE_PROFILE, NavigationTtsManager.VoiceProfile.STANDARD_FEMALE.name)
                        ?: NavigationTtsManager.VoiceProfile.STANDARD_FEMALE.name
                )
            }.getOrDefault(NavigationTtsManager.VoiceProfile.STANDARD_FEMALE)
            val savedCoolwalkEnabled = prefs.getBoolean(KEY_COOLWALK_ENABLED, true)
            val savedCompatMode = runCatching {
                CoolwalkCompatibilityMode.valueOf(
                    prefs.getString(
                        KEY_COOLWALK_COMPAT_MODE,
                        CoolwalkCompatibilityMode.METADATA_ONLY_PRESERVE_MUSIC.name
                    ) ?: CoolwalkCompatibilityMode.METADATA_ONLY_PRESERVE_MUSIC.name
                )
            }.getOrDefault(CoolwalkCompatibilityMode.METADATA_ONLY_PRESERVE_MUSIC)
            val savedAutoOverlay = prefs.getBoolean(KEY_AUTO_OVERLAY_MAPS, false)
            val savedLaneInference = prefs.getBoolean(KEY_LANE_INFERENCE, true)
            val savedAutoCollapse = prefs.getBoolean(KEY_AUTO_COLLAPSE, true)
            val savedOpacity = prefs.getFloat(KEY_OVERLAY_OPACITY, 0.85f).coerceIn(0.35f, 1.0f)

            dataSource = ds
            hotfixRepo = repo
            hotfixFile = file
            locationManager = appCtx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            _hotfixCount.value = repo.getAll().size
            engine = GuidanceDecisionEngine(
                spatialMatcher = SpatialMatcher(ds),
                hotfixRepository = repo
            )

            val manager = NavigationTtsManager(appCtx).also {
                it.setEnabled(savedTts)
                it.setVoiceProfile(savedVoice)
            }
            ttsManager = manager
            _ttsEnabled.value = savedTts
            _voiceProfile.value = savedVoice
            _autoOverlayOnMaps.value = savedAutoOverlay
            _laneCountInferenceEnabled.value = savedLaneInference
            NavigationRuntime.stateHolder.setAutoCollapseEnabled(savedAutoCollapse)
            NavigationRuntime.stateHolder.setOverlayOpacity(savedOpacity)
            CoolwalkRuntimeConfig.setEnabled(savedCoolwalkEnabled)
            CoolwalkRuntimeConfig.setCompatibilityMode(savedCompatMode)
            MapsForegroundWatcher.setWatching(appCtx, savedAutoOverlay)
            NavigationRuntime.onLiveParsedNotification = { parsed ->
                onLiveNotificationReceived(appCtx, parsed)
            }
            startTtsStateObserver(appCtx, manager)
        }.onFailure { err ->
            CrashReportVault.recordHandledError("SpatialGuidanceController.ensureInitialized", err)
            throw err
        }
    }

    private fun startTtsStateObserver(appCtx: Context, manager: NavigationTtsManager) {
        if (ttsObserverJob != null) return
        controllerScope.launch {
            manager.lastSpokenText.collectLatest { spoken ->
                _lastSpokenText.value = spoken
            }
        }
        ttsObserverJob = controllerScope.launch {
            NavigationRuntime.stateHolder.uiState.collectLatest { state ->
                val event = state.activeEvent
                if (state.isNavigating && event != null) {
                    startLiveGpsIfNeeded(appCtx)
                    manager.onGuidanceEvent(event)
                } else {
                    latestLiveNotification = null
                    stopLiveGpsIfNeeded()
                    manager.onNavigationCleared()
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLiveGpsIfNeeded(appCtx: Context) {
        if (isGpsListening) return
        val fineGranted = ContextCompat.checkSelfPermission(
            appCtx,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!fineGranted) return
        val lm = locationManager ?: return
        runCatching {
            val last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            if (last != null && latestGpsSample == null) {
                val speedKmh = if (last.hasSpeed()) (last.speed * 3.6f).roundToInt().coerceAtLeast(0) else 0
                latestGpsSample = GpsSample(
                    lat = last.latitude,
                    lng = last.longitude,
                    headingDeg = if (last.hasBearing()) last.bearing else 0f,
                    speedKmh = speedKmh,
                    accuracyMeters = if (last.hasAccuracy()) last.accuracy else 20f,
                    timestampMs = last.time
                )
            }
            val providers = buildList {
                if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    add(LocationManager.GPS_PROVIDER)
                }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
                    lm.allProviders.contains(LocationManager.FUSED_PROVIDER)
                ) {
                    add(LocationManager.FUSED_PROVIDER)
                }
                if (lm.allProviders.contains(LocationManager.PASSIVE_PROVIDER)) {
                    add(LocationManager.PASSIVE_PROVIDER)
                }
            }
            for (provider in providers) {
                runCatching {
                    lm.requestLocationUpdates(
                        provider,
                        1_000L,
                        0f,
                        gpsListener,
                        Looper.getMainLooper()
                    )
                    isGpsListening = true
                }
            }
        }
    }

    private fun stopLiveGpsIfNeeded() {
        if (!isGpsListening) return
        runCatching { locationManager?.removeUpdates(gpsListener) }
        isGpsListening = false
    }

    private fun onLiveNotificationReceived(appCtx: Context, parsed: ParsedNotification) {
        if (!parsed.isValid) {
            NavigationRuntime.stateHolder.onParsedNotification(parsed)
            return
        }
        latestLiveNotification = parsed
        startLiveGpsIfNeeded(appCtx)
        evaluateLiveAsync(parsed)
    }

    private fun evaluateLiveAsync(parsed: ParsedNotification) {
        val currentEngine = engine ?: return
        val infer = _laneCountInferenceEnabled.value
        val gps = latestGpsSample
        val now = System.currentTimeMillis()
        liveEvalJob?.cancel()
        liveEvalJob = controllerScope.launch {
            val decision = withContext(Dispatchers.IO) {
                currentEngine.evaluate(
                    notification = parsed,
                    gps = gps,
                    nowMs = now,
                    allowLaneCountInference = infer
                )
            }
            _lastDiagnostics.value = decision.diagnostics
            NavigationRuntime.stateHolder.onEnrichedGuidanceEvent(decision.event, parsed)
        }
    }

    fun setAutoCollapseEnabled(context: Context, enabled: Boolean) {
        ensureInitialized(context)
        NavigationRuntime.stateHolder.setAutoCollapseEnabled(enabled)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_COLLAPSE, enabled)
            .apply()
    }

    fun setOverlayOpacity(context: Context, opacity: Float) {
        ensureInitialized(context)
        val clamped = opacity.coerceIn(0.35f, 1.0f)
        NavigationRuntime.stateHolder.setOverlayOpacity(clamped)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putFloat(KEY_OVERLAY_OPACITY, clamped)
            .apply()
    }

    fun setAutoOverlayOnMaps(context: Context, enabled: Boolean) {
        ensureInitialized(context)
        _autoOverlayOnMaps.value = enabled
        MapsForegroundWatcher.setWatching(context.applicationContext, enabled)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_OVERLAY_MAPS, enabled)
            .apply()
    }

    fun setLaneCountInferenceEnabled(context: Context, enabled: Boolean) {
        ensureInitialized(context)
        _laneCountInferenceEnabled.value = enabled
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_LANE_INFERENCE, enabled)
            .apply()
    }

    fun setTtsEnabled(context: Context, enabled: Boolean) {
        ensureInitialized(context)
        _ttsEnabled.value = enabled
        ttsManager?.setEnabled(enabled)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_TTS_ENABLED, enabled)
            .apply()
    }

    fun setVoiceProfile(context: Context, profile: NavigationTtsManager.VoiceProfile) {
        ensureInitialized(context)
        _voiceProfile.value = profile
        ttsManager?.setVoiceProfile(profile)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_VOICE_PROFILE, profile.name)
            .apply()
    }

    fun setCoolwalkEnabled(context: Context, enabled: Boolean) {
        ensureInitialized(context)
        CoolwalkRuntimeConfig.setEnabled(enabled)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_COOLWALK_ENABLED, enabled)
            .apply()
    }

    fun setCoolwalkCompatibilityMode(context: Context, mode: CoolwalkCompatibilityMode) {
        ensureInitialized(context)
        CoolwalkRuntimeConfig.setCompatibilityMode(mode)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_COOLWALK_COMPAT_MODE, mode.name)
            .apply()
    }

    fun speakDuckingTest(context: Context) {
        ensureInitialized(context)
        ttsManager?.speak(
            text = "前方一公里準備靠最右側車道，切入國道一號南下匝道",
            flushQueue = true
        )
    }

    fun reloadHotfixFile(): Int {
        val file = hotfixFile ?: return 0
        val repo = hotfixRepo ?: return 0
        if (!file.exists()) return repo.getAll().size
        val loaded = runCatching {
            repo.loadFromJsonString(file.readText(Charsets.UTF_8))
        }.onFailure { err ->
            CrashReportVault.recordHandledError("SpatialGuidanceController.reloadHotfixFile", err)
        }.getOrNull() ?: return repo.getAll().size
        _hotfixCount.value = loaded.size
        return loaded.size
    }

    fun cancelSequenceSimulation() {
        simulationJob?.cancel()
        simulationJob = null
        _isSimulatingSequence.value = false
    }

    /**
     * Runs a single GPS coordinate + Google Maps notification through the real SQLite spatial
     * engine & Hotfix repository, publishing the enriched GuidanceEvent to the live overlay.
     */
    fun replayTrajectoryPoint(
        context: Context,
        title: String,
        text: String,
        lat: Double,
        lng: Double,
        headingDeg: Float,
        speedKmh: Int,
        accuracyMeters: Float = 6f
    ) {
        cancelSequenceSimulation()
        evaluateAndPublish(context, title, text, lat, lng, headingDeg, speedKmh, accuracyMeters)
    }

    /**
     * Ticket #3 end-to-end automated lifecycle sequence:
     * 1. 1.5km expressway cruise -> auto-collapsed pill
     * 2. 900m THW 74 -> N1 South Hotfix -> auto-expands with Elevated signboard + 3 lanes + OSM limit 80
     * 3. 240m Taichung Chongde/Huanzhong -> OSM 4-way geometry Canvas + 4 lanes + OSM limit 50
     * 4. 85m imminent urban turn -> red urgency countdown
     * 5. Passed junction into 900m straight cruise -> auto-collapses back to compact pill
     */
    fun startDynamicLifecycleSimulation(context: Context) {
        cancelSequenceSimulation()
        val appCtx = context.applicationContext
        _isSimulatingSequence.value = true
        simulationJob = controllerScope.launch {
            try {
                // Step 1: Cruise (1.5km > 1200m threshold -> COLLAPSED_PILL)
                evaluateAndPublish(
                    appCtx,
                    title = "1.5 公里",
                    text = "靠右行駛出口匝道，前往國道1號南下",
                    lat = 24.1912,
                    lng = 120.6650,
                    headingDeg = 270f,
                    speedKmh = 82
                )
                delay(2_600L)

                // Step 2: Expressway Approach + Hotfix (900m <= 1200m -> EXPANDED_OVERLAY + Signboard + 3 lanes)
                evaluateAndPublish(
                    appCtx,
                    title = "900 公尺",
                    text = "靠右行駛出口匝道，前往國道1號南下，接著靠左行駛",
                    lat = 24.1912,
                    lng = 120.6480,
                    headingDeg = 270f,
                    speedKmh = 78
                )
                delay(3_200L)

                // Step 3: Urban Complex Junction (240m <= 400m -> EXPANDED_OVERLAY + OSM 4-way Canvas)
                evaluateAndPublish(
                    appCtx,
                    title = "240 公尺",
                    text = "向左轉前往環中路一段",
                    lat = 24.20066,
                    lng = 120.68669,
                    headingDeg = 2f,
                    speedKmh = 46
                )
                delay(3_200L)

                // Step 4: Imminent turn (<100m -> Red urgency)
                evaluateAndPublish(
                    appCtx,
                    title = "75 公尺",
                    text = "向左轉前往環中路一段",
                    lat = 24.20080,
                    lng = 120.68669,
                    headingDeg = 0f,
                    speedKmh = 28
                )
                delay(2_500L)

                // Step 5: Passed junction -> Next straight leg 950m urban (>400m -> auto-collapse to COLLAPSED_PILL)
                evaluateAndPublish(
                    appCtx,
                    title = "950 公尺",
                    text = "右轉前往文心路一段",
                    lat = 24.1945,
                    lng = 120.6820,
                    headingDeg = 270f,
                    speedKmh = 52
                )
            } finally {
                _isSimulatingSequence.value = false
            }
        }
    }

    private fun evaluateAndPublish(
        context: Context,
        title: String,
        text: String,
        lat: Double,
        lng: Double,
        headingDeg: Float,
        speedKmh: Int,
        accuracyMeters: Float = 6f
    ) {
        runCatching {
            ensureInitialized(context)
            val now = System.currentTimeMillis()
            val parsed = NotificationParser.parse(
                title = title,
                text = text,
                subText = "",
                timestampMs = now
            )
            val gps = GpsSample(
                lat = lat,
                lng = lng,
                headingDeg = headingDeg,
                speedKmh = speedKmh,
                accuracyMeters = accuracyMeters,
                timestampMs = now
            )
            val decision = engine!!.evaluate(
                notification = parsed,
                gps = gps,
                nowMs = now,
                allowLaneCountInference = _laneCountInferenceEnabled.value
            )
            _lastDiagnostics.value = decision.diagnostics
            NavigationRuntime.stateHolder.onEnrichedGuidanceEvent(decision.event, parsed)
        }.onFailure { err ->
            CrashReportVault.recordHandledError("SpatialGuidanceController.evaluateAndPublish", err)
        }
    }
}
