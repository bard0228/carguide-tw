package tw.carguide.feature.auto

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import tw.carguide.core.model.GuidanceEvent
import tw.carguide.core.model.LaneSlot
import tw.carguide.core.model.ManeuverType
import tw.carguide.core.model.NavigationUiState
import tw.carguide.core.model.RoadElevationIntent
import tw.carguide.core.parser.NavigationStateHolder

/**
 * Compatibility toggle for real-world Projection Head Unit firmware differences (ADR-002):
 * - [METADATA_ONLY_PRESERVE_MUSIC]: Publishes 512x512 album art + metadata with STATE_PAUSED/BUFFERING
 *   without requesting audio focus, maximizing background Spotify/YouTube Music continuity.
 * - [ACTIVE_PLAYBACK_TAKEOVER]: Sets STATE_PLAYING on the MediaSession so stricter head units
 *   immediately switch the Coolwalk secondary card to CarGuide TW (then releases after junction).
 */
enum class CoolwalkCompatibilityMode {
    METADATA_ONLY_PRESERVE_MUSIC,
    ACTIVE_PLAYBACK_TAKEOVER
}

data class CoolwalkCardDecision(
    val shouldActivateSession: Boolean,
    val title: String,
    val subtitle: String,
    val event: GuidanceEvent?
)

/**
 * Shared runtime configuration for `:feature-auto` (`LaneMediaBrowserService`) and `:app` UI.
 */
object CoolwalkRuntimeConfig {
    private val _enabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _compatibilityMode = MutableStateFlow(CoolwalkCompatibilityMode.METADATA_ONLY_PRESERVE_MUSIC)
    val compatibilityMode: StateFlow<CoolwalkCompatibilityMode> = _compatibilityMode.asStateFlow()

    private val _sessionActive = MutableStateFlow(false)
    val sessionActive: StateFlow<Boolean> = _sessionActive.asStateFlow()

    fun setEnabled(value: Boolean) {
        _enabled.value = value
    }

    fun setCompatibilityMode(mode: CoolwalkCompatibilityMode) {
        _compatibilityMode.value = mode
    }

    internal fun setSessionActive(active: Boolean) {
        _sessionActive.value = active
    }
}

/**
 * Pure JVM event-driven policy deciding when to activate or release Android Auto's Coolwalk MediaSession.
 */
object CoolwalkSessionPolicy {

    fun evaluate(
        uiState: NavigationUiState,
        coolwalkEnabled: Boolean
    ): CoolwalkCardDecision {
        val event = uiState.activeEvent
        if (!coolwalkEnabled || !uiState.isNavigating || event == null) {
            return CoolwalkCardDecision(
                shouldActivateSession = false,
                title = "CarGuide TW 待命中",
                subtitle = "進入路口自動顯示車道引導",
                event = null
            )
        }

        val inAlertZone = NavigationStateHolder.shouldAutoExpand(event)
        if (!inAlertZone) {
            // Cruise mode (>400m urban / >1200m expressway & not Hotfix):
            // Release MediaSession so the music app reclaims the Coolwalk secondary card.
            return CoolwalkCardDecision(
                shouldActivateSession = false,
                title = "",
                subtitle = "",
                event = null
            )
        }

        val (distNum, distUnit) = event.formattedDistance()
        val distText = if (event.distanceMeters > 0) "$distNum$distUnit" else ""
        val road = event.targetRoadName.ifBlank { "前方路口" }
        val title = listOf(distText, road).filter { it.isNotBlank() }.joinToString(" · ")

        val elevTag = when (event.elevationIntent) {
            RoadElevationIntent.ELEVATED_RAMP -> "上高架 / 匝道"
            RoadElevationIntent.EXIT_TO_SURFACE -> "下平面 / 匝道"
            RoadElevationIntent.SURFACE_ROAD -> "走平面 / 橋下"
            RoadElevationIntent.STAY_ELEVATED -> "維持高架主線"
            RoadElevationIntent.UNKNOWN -> ""
        }
        val laneSummary = summarizeRecommendedLanes(event.lanes)
        val subtitle = listOf(elevTag, laneSummary, maneuverShortLabel(event.maneuver))
            .filter { it.isNotBlank() }
            .joinToString(" · ")

        return CoolwalkCardDecision(
            shouldActivateSession = true,
            title = title,
            subtitle = subtitle,
            event = event
        )
    }

    private fun summarizeRecommendedLanes(lanes: List<LaneSlot>?): String {
        if (lanes.isNullOrEmpty()) return ""
        val total = lanes.size
        val rec = lanes.filter { it.isRecommended }.map { it.index }.sorted()
        if (rec.isEmpty()) return ""
        if (rec.size == 1) {
            val idx = rec[0]
            return when {
                idx == 0 -> "最左車道"
                idx == total - 1 -> "最右車道"
                idx >= total / 2 -> "右起第${total - idx}車道"
                else -> "左起第${idx + 1}車道"
            }
        }
        val distLeft = rec.first()
        val distRight = (total - 1) - rec.last()
        return if (distRight < distLeft) {
            "右起第${rec.map { total - it }.sorted().joinToString("、")}車道"
        } else {
            "左起第${rec.map { it + 1 }.joinToString("、")}車道"
        }
    }

    private fun maneuverShortLabel(maneuver: ManeuverType): String = when (maneuver) {
        ManeuverType.LEFT -> "左轉"
        ManeuverType.RIGHT -> "右轉"
        ManeuverType.SLIGHT_LEFT, ManeuverType.EXIT_LEFT -> "靠左"
        ManeuverType.SLIGHT_RIGHT, ManeuverType.EXIT_RIGHT -> "靠右"
        ManeuverType.MERGE_LEFT -> "左匯入"
        ManeuverType.MERGE_RIGHT -> "右匯入"
        ManeuverType.U_TURN -> "迴轉"
        ManeuverType.STRAIGHT -> "直行"
        ManeuverType.UNKNOWN -> ""
    }
}
