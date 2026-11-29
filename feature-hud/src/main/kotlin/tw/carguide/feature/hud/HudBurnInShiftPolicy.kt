package tw.carguide.feature.hud

import tw.carguide.core.model.DistanceUrgencyTier
import tw.carguide.core.model.GuidanceEvent
import tw.carguide.core.model.LaneSlot
import tw.carguide.core.model.ManeuverType
import tw.carguide.core.model.NavigationUiState
import tw.carguide.core.model.RoadElevationIntent

/**
 * Pure JVM OLED anti-burn-in pixel shift policy for Windshield HUD Mode (Ticket #6).
 *
 * Cycles smoothly across an 8-point orbital pattern every 60 seconds, shifting HUD
 * graphics by 4–8 dp so static high-contrast elements never burn into OLED panels
 * during long nighttime highway drives.
 */
object HudBurnInShiftPolicy {

    const val SHIFT_INTERVAL_MS: Long = 60_000L

    data class ShiftOffsetDp(val xDp: Float, val yDp: Float)

    private val pattern: List<ShiftOffsetDp> = listOf(
        ShiftOffsetDp(0f, 0f),
        ShiftOffsetDp(6f, 4f),
        ShiftOffsetDp(8f, 0f),
        ShiftOffsetDp(6f, -4f),
        ShiftOffsetDp(0f, -6f),
        ShiftOffsetDp(-6f, -4f),
        ShiftOffsetDp(-8f, 0f),
        ShiftOffsetDp(-6f, 4f)
    )

    fun stepCount(): Int = pattern.size

    fun offsetForStep(step: Int): ShiftOffsetDp {
        val normalized = ((step % pattern.size) + pattern.size) % pattern.size
        return pattern[normalized]
    }
}

/**
 * Immutable 0.5-second glanceable HUD view model enforcing ADR-003 Strict Fallback:
 * - `lanes == null` -> lane strip completely hidden
 * - `osmSpeedLimitKmh == null` -> speed limit ring completely hidden
 * - `elevationIntent == UNKNOWN` -> elevation badge completely hidden
 * - Zero speed cameras, zero traffic lights, zero duplicate total ETA/distance.
 */
data class HudDisplaySnapshot(
    val isActive: Boolean,
    val distanceNumber: String,
    val distanceUnit: String,
    val urgencyTier: DistanceUrgencyTier,
    val maneuver: ManeuverType,
    val nextManeuver: ManeuverType?,
    val targetRoadName: String,
    val elevationBadgeText: String?,
    val elevationIntent: RoadElevationIntent,
    val lanes: List<LaneSlot>?,
    val osmSpeedLimitKmh: Int?,
    val currentSpeedKmh: Int
) {
    companion object {
        fun from(uiState: NavigationUiState): HudDisplaySnapshot {
            val event: GuidanceEvent? = uiState.activeEvent
            if (!uiState.isNavigating || event == null) {
                return HudDisplaySnapshot(
                    isActive = false,
                    distanceNumber = "",
                    distanceUnit = "",
                    urgencyTier = DistanceUrgencyTier.CALM,
                    maneuver = ManeuverType.STRAIGHT,
                    nextManeuver = null,
                    targetRoadName = "",
                    elevationBadgeText = null,
                    elevationIntent = RoadElevationIntent.UNKNOWN,
                    lanes = null,
                    osmSpeedLimitKmh = null,
                    currentSpeedKmh = 0
                )
            }

            val (num, unit) = event.formattedDistance()
            val elevText = when (event.elevationIntent) {
                RoadElevationIntent.ELEVATED_RAMP -> "上高架 / 匝道"
                RoadElevationIntent.EXIT_TO_SURFACE -> "下平面 / 匝道"
                RoadElevationIntent.SURFACE_ROAD -> "走平面 / 橋下"
                RoadElevationIntent.STAY_ELEVATED -> "維持高架主線"
                RoadElevationIntent.UNKNOWN -> null
            }

            return HudDisplaySnapshot(
                isActive = true,
                distanceNumber = if (event.distanceMeters > 0) num else "",
                distanceUnit = if (event.distanceMeters > 0) unit else "",
                urgencyTier = event.urgencyTier,
                maneuver = event.maneuver,
                nextManeuver = event.chainedManeuver,
                targetRoadName = event.targetRoadName,
                elevationBadgeText = elevText,
                elevationIntent = event.elevationIntent,
                lanes = event.lanes?.takeIf { it.isNotEmpty() },
                osmSpeedLimitKmh = event.osmSpeedLimitKmh,
                currentSpeedKmh = event.currentSpeedKmh
            )
        }
    }
}
