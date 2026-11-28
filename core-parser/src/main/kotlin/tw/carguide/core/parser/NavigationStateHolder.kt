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
 * Implements the Spec resilience policy:
 * - When a malformed Google Maps notification arrives, preserves the previous valid state
 *   for up to [STALE_GRACE_PERIOD_MS] (5 seconds) before safely falling back to [DisplayMode.COLLAPSED_PILL].
 * - Resets manual collapse when advancing to a new junction (`targetRoadName` changes).
 */
class NavigationStateHolder(
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        const val STALE_GRACE_PERIOD_MS = 5_000L
    }

    private val _uiState = MutableStateFlow(NavigationUiState())
    val uiState: StateFlow<NavigationUiState> = _uiState.asStateFlow()

    private var lastValidEventTimestampMs: Long = 0L
    private var staleFallbackApplied: Boolean = false

    fun setListenerConnected(connected: Boolean) {
        _uiState.update { it.copy(isListenerConnected = connected) }
    }

    fun setOverlayRunning(running: Boolean) {
        _uiState.update { it.copy(isOverlayRunning = running) }
    }

    fun setThemeMode(mode: ThemeMode) {
        _uiState.update { it.copy(themeMode = mode) }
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
            val nextCollapsed = !currentlyCollapsed
            val nextMode = if (nextCollapsed) DisplayMode.COLLAPSED_PILL else DisplayMode.EXPANDED_OVERLAY
            if (!nextCollapsed) {
                // User explicitly expanded; do not let stale ticker yank it back.
                staleFallbackApplied = true
            }
            state.copy(
                isManuallyCollapsed = nextCollapsed,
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
        applyValidGuidanceEvent(event = event, parsed = parsed ?: _uiState.value.lastParsedNotification, nowMs = now)
    }

    private fun applyValidGuidanceEvent(
        event: GuidanceEvent,
        parsed: ParsedNotification?,
        nowMs: Long
    ) {
        lastValidEventTimestampMs = nowMs
        staleFallbackApplied = false
        _uiState.update { prev ->
            val isNewJunction = prev.activeEvent != null &&
                prev.activeEvent!!.targetRoadName.isNotBlank() &&
                prev.activeEvent!!.targetRoadName != event.targetRoadName
            val keepManualCollapse = prev.isManuallyCollapsed && !isNewJunction
            val nextMode = if (keepManualCollapse) {
                DisplayMode.COLLAPSED_PILL
            } else {
                DisplayMode.EXPANDED_OVERLAY
            }
            prev.copy(
                isNavigating = true,
                displayMode = nextMode,
                isManuallyCollapsed = keepManualCollapse,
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
}
