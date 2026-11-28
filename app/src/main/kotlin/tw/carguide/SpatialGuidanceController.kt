package tw.carguide

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import tw.carguide.core.parser.NavigationRuntime
import tw.carguide.core.parser.NotificationParser
import tw.carguide.core.spatial.AndroidSqliteRoadDataSource
import tw.carguide.core.spatial.DecisionDiagnostics
import tw.carguide.core.spatial.GpsSample
import tw.carguide.core.spatial.GuidanceDecisionEngine
import tw.carguide.core.spatial.HotfixInterchangeRepository
import tw.carguide.core.spatial.SpatialMatcher
import java.io.File

/**
 * Process-level coordinator bridging `:core-spatial` (`taiwan_roads.sqlite` +
 * user-editable `hotfix_interchanges.json`) with [NavigationRuntime] and trajectory simulations.
 */
object SpatialGuidanceController {

    private var dataSource: AndroidSqliteRoadDataSource? = null
    private var hotfixRepo: HotfixInterchangeRepository? = null
    private var hotfixFile: File? = null
    private var engine: GuidanceDecisionEngine? = null

    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var simulationJob: Job? = null

    private val _lastDiagnostics = MutableStateFlow(DecisionDiagnostics())
    val lastDiagnostics: StateFlow<DecisionDiagnostics> = _lastDiagnostics.asStateFlow()

    private val _hotfixCount = MutableStateFlow(0)
    val hotfixCount: StateFlow<Int> = _hotfixCount.asStateFlow()

    private val _isSimulatingSequence = MutableStateFlow(false)
    val isSimulatingSequence: StateFlow<Boolean> = _isSimulatingSequence.asStateFlow()

    @Synchronized
    fun ensureInitialized(context: Context) {
        if (engine != null) return
        runCatching {
            val appCtx = context.applicationContext
            val ds = AndroidSqliteRoadDataSource.openFromAssetsOrStorage(appCtx)
            val (repo, file) = HotfixInterchangeRepository.loadOrSeedOnAndroid(appCtx)

            dataSource = ds
            hotfixRepo = repo
            hotfixFile = file
            _hotfixCount.value = repo.getAll().size
            engine = GuidanceDecisionEngine(
                spatialMatcher = SpatialMatcher(ds),
                hotfixRepository = repo
            )
        }.onFailure { err ->
            CrashReportVault.recordHandledError("SpatialGuidanceController.ensureInitialized", err)
            throw err
        }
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

                // Step 3: Urban Complex Junction (240m <= 400m -> EXPANDED_OVERLAY + OSM 4-way Canvas + 4 lanes)
                evaluateAndPublish(
                    appCtx,
                    title = "240 公尺",
                    text = "向左轉前往環中路一段",
                    lat = 24.1932,
                    lng = 120.6848,
                    headingDeg = 2f,
                    speedKmh = 46
                )
                delay(3_200L)

                // Step 4: Imminent turn (<100m -> Red urgency)
                evaluateAndPublish(
                    appCtx,
                    title = "75 公尺",
                    text = "向左轉前往環中路一段",
                    lat = 24.1940,
                    lng = 120.6848,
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
            val decision = engine!!.evaluate(parsed, gps, nowMs = now)
            _lastDiagnostics.value = decision.diagnostics
            NavigationRuntime.stateHolder.onEnrichedGuidanceEvent(decision.event, parsed)
        }.onFailure { err ->
            CrashReportVault.recordHandledError("SpatialGuidanceController.evaluateAndPublish", err)
        }
    }
}
