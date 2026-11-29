package tw.carguide

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import tw.carguide.core.parser.GoogleMapsNotificationListener
import tw.carguide.core.parser.NavigationRuntime
import tw.carguide.feature.overlay.OverlayService

/**
 * Pure JVM state machine deciding whether OverlayService should be started or stopped
 * based on the current foreground package, debounce ticks, and manual-close suppression.
 */
class MapsForegroundPolicy {

    enum class Action { NONE, START_OVERLAY, STOP_OVERLAY }

    private var lastNonTransientPackage: String? = null
    private var nonMapsConsecutiveTicks: Int = 0
    private var suppressAutoStartUntilLeaveMaps: Boolean = false

    fun onForegroundPackageSample(
        detectedPackage: String?,
        isNavigating: Boolean,
        isOverlayRunning: Boolean,
        justManuallyClosed: Boolean = false
    ): Action {
        if (justManuallyClosed) {
            suppressAutoStartUntilLeaveMaps = true
        }

        val pkg = detectedPackage
        if (pkg != null && pkg !in TRANSIENT_SYSTEM_PACKAGES) {
            lastNonTransientPackage = pkg
        }

        val activePkg = lastNonTransientPackage ?: return Action.NONE
        val mapsActiveAndNavigating =
            activePkg == GoogleMapsNotificationListener.GOOGLE_MAPS_PACKAGE && isNavigating

        return if (mapsActiveAndNavigating) {
            nonMapsConsecutiveTicks = 0
            if (!isOverlayRunning && !suppressAutoStartUntilLeaveMaps) {
                Action.START_OVERLAY
            } else {
                Action.NONE
            }
        } else {
            if (activePkg != GoogleMapsNotificationListener.GOOGLE_MAPS_PACKAGE || !isNavigating) {
                suppressAutoStartUntilLeaveMaps = false
            }
            nonMapsConsecutiveTicks += 1
            if (isOverlayRunning && nonMapsConsecutiveTicks >= BACKGROUND_DEBOUNCE_TICKS) {
                Action.STOP_OVERLAY
            } else {
                Action.NONE
            }
        }
    }

    fun reset() {
        lastNonTransientPackage = null
        nonMapsConsecutiveTicks = 0
        suppressAutoStartUntilLeaveMaps = false
    }

    companion object {
        const val BACKGROUND_DEBOUNCE_TICKS = 2
        val TRANSIENT_SYSTEM_PACKAGES = setOf(
            "com.android.systemui",
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller"
        )
    }
}

/**
 * Watches foreground app transitions via `UsageStatsManager` (no AccessibilityService)
 * combined with [NavigationRuntime] active navigation state, and automatically starts/stops
 * [OverlayService] only when Google Maps is actively navigating in the foreground.
 */
object MapsForegroundWatcher {

    private val watcherScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watchJob: Job? = null
    private val policy = MapsForegroundPolicy()

    @Volatile
    private var lastKnownForegroundPkg: String? = null

    @Volatile
    private var wasOverlayRunningLastTick: Boolean = false

    fun setWatching(context: Context, enabled: Boolean) {
        if (!enabled) {
            stopWatching()
            return
        }
        startWatching(context.applicationContext)
    }

    private fun startWatching(appCtx: Context) {
        if (watchJob?.isActive == true) return
        policy.reset()
        lastKnownForegroundPkg = null
        wasOverlayRunningLastTick = NavigationRuntime.stateHolder.uiState.value.isOverlayRunning

        watchJob = watcherScope.launch {
            val usageStats = appCtx.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            val powerManager = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
            while (isActive) {
                val interactive = powerManager?.isInteractive ?: true
                if (!interactive) {
                    delay(3_000L)
                    continue
                }

                if (usageStats != null &&
                    PermissionChecker.isUsageAccessGranted(appCtx) &&
                    Settings.canDrawOverlays(appCtx)
                ) {
                    val fgPkg = queryForegroundPackage(usageStats)
                    val uiState = NavigationRuntime.stateHolder.uiState.value
                    val isNavigatingNow = uiState.isNavigating && uiState.activeEvent != null
                    val isRunningNow = uiState.isOverlayRunning
                    val justManuallyClosed = wasOverlayRunningLastTick && !isRunningNow

                    when (
                        policy.onForegroundPackageSample(
                            detectedPackage = fgPkg,
                            isNavigating = isNavigatingNow,
                            isOverlayRunning = isRunningNow,
                            justManuallyClosed = justManuallyClosed
                        )
                    ) {
                        MapsForegroundPolicy.Action.START_OVERLAY -> {
                            OverlayService.start(appCtx)
                            wasOverlayRunningLastTick = true
                        }
                        MapsForegroundPolicy.Action.STOP_OVERLAY -> {
                            OverlayService.stop(appCtx)
                            wasOverlayRunningLastTick = false
                        }
                        MapsForegroundPolicy.Action.NONE -> {
                            wasOverlayRunningLastTick = isRunningNow
                        }
                    }
                }
                delay(1_000L)
            }
        }
    }

    private fun stopWatching() {
        watchJob?.cancel()
        watchJob = null
        policy.reset()
    }

    private fun queryForegroundPackage(usageStats: UsageStatsManager): String? {
        val now = System.currentTimeMillis()
        val lookbackMs = if (lastKnownForegroundPkg == null) 3_600_000L else 12_000L
        val events = runCatching { usageStats.queryEvents(now - lookbackMs, now) }.getOrNull()
        var latestPkg: String? = null
        var latestTs = -1L

        if (events != null) {
            val ev = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(ev)
                val isForegroundEvent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ev.eventType == UsageEvents.Event.ACTIVITY_RESUMED
                } else {
                    @Suppress("DEPRECATION")
                    ev.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
                }
                if (isForegroundEvent && ev.timeStamp >= latestTs && !ev.packageName.isNullOrBlank()) {
                    latestTs = ev.timeStamp
                    latestPkg = ev.packageName
                }
            }
        }

        if (latestPkg != null) {
            lastKnownForegroundPkg = latestPkg
        }
        return lastKnownForegroundPkg
    }
}
