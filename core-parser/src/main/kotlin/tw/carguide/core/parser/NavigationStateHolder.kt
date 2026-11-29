package tw.carguide.core.parser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import tw.carguide.core.model.DisplayMode
import tw.carguide.core.model.GuidanceEvent
import tw.carguide.core.model.NavigationUiState
import tw.carguide.core.model.ParsedNotification
import tw.carguide.core.model.ThemeMode

/**
 * Pure, testable state machine holding the current navigation guidance state.
 *
 * Implements the Spec state machine & resilience policy:
 * - No navigation -> [DisplayMode.HIDDEN]
 * - Cruise (`distanceMeters > threshold` and `!isHotfixMatched`) -> auto-collapse to [DisplayMode.COLLAPSED_PILL]
 *   (urban threshold = 400m, expressway/freeway threshold = 1200m)
 * - Approach / Alert (`distanceMeters <= threshold` or `isHotfixMatched`) -> auto-expand to [DisplayMode.EXPANDED_OVERLAY]
 * - Manual collapse/expand override persists for the current junction and resets cleanly upon advancing to a new junction.
 * - Malformed Google Maps notifications preserve the previous valid state for up to [STALE_GRACE_PERIOD_MS] (5s)
 *   before degrading once to [DisplayMode.COLLAPSED_PILL] without fighting subsequent user manual expansion.
 */
class NavigationStateHolder(
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        const val STALE_GRACE_PERIOD_MS = 5_000L
        const val URBAN_EXPAND_THRESHOLD_METERS = 400
        const val EXPRESSWAY_EXPAND_THRESHOLD_METERS = 1200

        fun expandThresholdMeters(event: GuidanceEvent): Int =
            if (event.roadClassIsExpressway) EXPRESSWAY_EXPAND_THRESHOLD_METERS else URBAN_EXPAND_THRESHOLD_METERS

        fun shouldAutoExpand(event: GuidanceEvent): Boolean {
            if (event.isHotfixMatched) return true
            if (event.distanceMeters <= 0) return true
            return event.distanceMeters <= expandThresholdMeters(event)
        }
    }

    private val _uiState = MutableStateFlow(NavigationUiState())
    val uiState: StateFlow<NavigationUiState> = _uiState.asStateFlow()

    private var lastValidEventTimestampMs: Long = 0L
    private var staleFallbackApplied: Boolean = false
    private var manualOverrideMode: DisplayMode? = null
    private var lastWasAlertZone: Boolean = false

    fun setListenerConnected(connected: Boolean) {
        _uiState.update { it.copy(isListenerConnected = connected) }
    }

    fun setOverlayRunning(running: Boolean) {
        _uiState.update { it.copy(isOverlayRunning = running) }
    }

    fun setThemeMode(mode: ThemeMode) {
        _uiState.update { it.copy(themeMode = mode) }
    }

    fun setAutoCollapseEnabled(enabled: Boolean) {
        _uiState.update { state ->
            val nextMode = if (!enabled && state.isNavigating && state.activeEvent != null && manualOverrideMode == null) {
                DisplayMode.EXPANDED_OVERLAY
            } else {
                state.displayMode
            }
            state.copy(autoCollapseEnabled = enabled, displayMode = nextMode)
        }
    }

    fun setOverlayOpacity(opacity: Float) {
        _uiState.update { it.copy(overlayOpacity = opacity.coerceIn(0.35f, 1.0f)) }
    }

    fun toggleThemeMode() {
        _uiState.update { state ->
            val next = if (state.themeMode == ThemeMode.LIGHT) ThemeMode.DARK else ThemeMode.LIGHT
            state.copy(themeMode = next)
        }
    }

    fun toggleManualCollapse() {
        _uiState.update { state ->
            if (!state.isNavigating) return@update state
            val currentlyCollapsed = state.displayMode == DisplayMode.COLLAPSED_PILL
            val nextMode = if (currentlyCollapsed) DisplayMode.EXPANDED_OVERLAY else DisplayMode.COLLAPSED_PILL
            manualOverrideMode = nextMode
            if (nextMode == DisplayMode.EXPANDED_OVERLAY) {
                staleFallbackApplied = true
            }
            state.copy(
                isManuallyCollapsed = nextMode == DisplayMode.COLLAPSED_PILL,
                displayMode = nextMode
            )
        }
    }

    /**
     * Ingests a parsed notification from [GoogleMapsNotificationListener] or the Debug simulator.
     */
    fun onParsedNotification(parsed: ParsedNotification) {
        val now = if (parsed.timestampMs > 0L) parsed.timestampMs else clockMs()
        if (parsed.isValid) {
            val event = parsed.toMinimalGuidanceEvent()
            applyValidGuidanceEvent(event = event, parsed = parsed, nowMs = now)
        } else {
            handleMalformedNotification(parsed, now)
        }
    }

    /**
     * Publishes an enriched [GuidanceEvent] produced by `:core-spatial` (`GuidanceDecisionEngine`).
     */
    fun onEnrichedGuidanceEvent(event: GuidanceEvent, parsed: ParsedNotification? = null) {
        val now = if (event.timestampMs > 0L) event.timestampMs else clockMs()
        applyValidGuidanceEvent(
            event = event,
            parsed = parsed ?: _uiState.value.lastParsedNotification,
            nowMs = now
        )
    }

    private fun applyValidGuidanceEvent(
        event: GuidanceEvent,
        parsed: ParsedNotification?,
        nowMs: Long
    ) {
        lastValidEventTimestampMs = nowMs
        staleFallbackApplied = false

        val inAlertZone = shouldAutoExpand(event)

        _uiState.update { prev ->
            val isNewJunction = prev.activeEvent != null &&
                prev.activeEvent!!.targetRoadName.isNotBlank() &&
                prev.activeEvent!!.targetRoadName != event.targetRoadName

            val crossedZoneBoundary = prev.activeEvent != null && lastWasAlertZone != inAlertZone
            if (isNewJunction || crossedZoneBoundary) {
                manualOverrideMode = null
            }
            lastWasAlertZone = inAlertZone

            val autoMode = if (!prev.autoCollapseEnabled || inAlertZone) {
                DisplayMode.EXPANDED_OVERLAY
            } else {
                DisplayMode.COLLAPSED_PILL
            }
            val resolvedMode = manualOverrideMode ?: autoMode

            prev.copy(
                isNavigating = true,
                displayMode = resolvedMode,
                isManuallyCollapsed = manualOverrideMode == DisplayMode.COLLAPSED_PILL,
                isStaleFallback = false,
                activeEvent = event,
                lastParsedNotification = parsed
            )
        }
    }

    /**
     * Periodic check to enforce the 5-second grace window once without overriding user manual expand.
     */
    fun evaluateStaleGrace(nowMs: Long = clockMs()) {
        val current = _uiState.value
        val previousValid = current.activeEvent ?: return
        if (!current.isNavigating || staleFallbackApplied) return

        val elapsed = nowMs - lastValidEventTimestampMs
        if (elapsed >= STALE_GRACE_PERIOD_MS && current.lastParsedNotification?.isValid == false) {
            staleFallbackApplied = true
            manualOverrideMode = null
            _uiState.update {
                it.copy(
                    displayMode = DisplayMode.COLLAPSED_PILL,
                    isManuallyCollapsed = false,
                    isStaleFallback = true,
                    activeEvent = previousValid
                )
            }
        }
    }

    /**
     * Clears navigation state when Google Maps navigation ends and removes its notification.
     */
    fun onNavigationCleared() {
        lastValidEventTimestampMs = 0L
        staleFallbackApplied = false
        manualOverrideMode = null
        lastWasAlertZone = false
        _uiState.update {
            it.copy(
                isNavigating = false,
                displayMode = DisplayMode.HIDDEN,
                isManuallyCollapsed = false,
                isStaleFallback = false,
                activeEvent = null,
                lastParsedNotification = null
            )
        }
    }

    private fun handleMalformedNotification(parsed: ParsedNotification, nowMs: Long) {
        val current = _uiState.value
        val existingEvent = current.activeEvent
        if (existingEvent == null || !current.isNavigating) {
            _uiState.update { it.copy(lastParsedNotification = parsed) }
            return
        }

        val elapsed = nowMs - lastValidEventTimestampMs
        if (elapsed < STALE_GRACE_PERIOD_MS) {
            staleFallbackApplied = false
            _uiState.update {
                it.copy(
                    lastParsedNotification = parsed,
                    isStaleFallback = false
                )
            }
        } else if (!staleFallbackApplied) {
            staleFallbackApplied = true
            manualOverrideMode = null
            _uiState.update {
                it.copy(
                    displayMode = DisplayMode.COLLAPSED_PILL,
                    isManuallyCollapsed = false,
                    isStaleFallback = true,
                    lastParsedNotification = parsed
                )
            }
        }
    }
}

/**
 * Process-scoped runtime holder connecting Android Services (`NotificationListenerService`, `OverlayService`)
 * and Compose UI without holding any `Context` reference.
 */
object NavigationRuntime {
    val stateHolder: NavigationStateHolder = NavigationStateHolder()

    @Volatile
    var onLiveParsedNotification: ((ParsedNotification) -> Unit)? = null
}
