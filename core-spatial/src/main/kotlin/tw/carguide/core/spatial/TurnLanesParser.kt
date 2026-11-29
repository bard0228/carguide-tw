package tw.carguide.core.spatial

import tw.carguide.core.model.LaneSlot
import tw.carguide.core.model.ManeuverType
import java.util.Locale

/**
 * Parses raw OSM `turn:lanes` strings (e.g. `left|through;right|right`) into typed [LaneSlot]s
 * and applies Strict Fallback [LaneSanityGuard] validation.
 *
 * Strict Fallback invariant (ADR-003):
 * - If raw OSM `turn:lanes` is null/blank or malformed -> returns `null` (NEVER fabricates fake lanes).
 * - If OSM lanes contradict the requested [ManeuverType] (e.g. maneuver is RIGHT but only left lanes match,
 *   or no legal lane matches the maneuver) -> SanityGuard rejects and returns `null`.
 */
object TurnLanesParser {

    fun parseAndRecommend(
        rawTurnLanes: String?,
        targetManeuver: ManeuverType
    ): Pair<List<LaneSlot>?, Boolean> {
        if (rawTurnLanes.isNullOrBlank()) return null to false

        val laneTokens = rawTurnLanes.split('|')
        if (laneTokens.isEmpty() || laneTokens.size > 8) return null to false

        val parsedAllowed: List<Set<ManeuverType>> = laneTokens.map { slotRaw ->
            val trimmed = slotRaw.trim()
            if (trimmed.isEmpty() || trimmed.equals("none", ignoreCase = true)) {
                setOf(ManeuverType.STRAIGHT)
            } else {
                trimmed.split(';')
                    .mapNotNull { parseSingleToken(it) }
                    .toSet()
                    .ifEmpty { setOf(ManeuverType.UNKNOWN) }
            }
        }

        if (parsedAllowed.all { it == setOf(ManeuverType.UNKNOWN) }) {
            return null to false
        }

        val laneCount = parsedAllowed.size
        val slots = parsedAllowed.mapIndexed { idx, allowed ->
            val matches = isSlotCompatibleWithManeuver(allowed, targetManeuver)
            val sane = LaneSanityGuard.isLaneLegallySane(
                targetManeuver = targetManeuver,
                laneIndex = idx,
                laneCount = laneCount,
                allowedDirections = allowed
            )
            LaneSlot(
                index = idx,
                allowedDirections = allowed,
                isRecommended = matches && sane
            )
        }

        // Strict Fallback SanityGuard: if maneuver is concrete (not UNKNOWN) and ZERO lanes legally match,
        // hide the lane strip rather than displaying misleading arrows.
        val hasRecommendation = slots.any { it.isRecommended }
        if (targetManeuver != ManeuverType.UNKNOWN && !hasRecommendation) {
            return null to true
        }

        return slots to false
    }

    private fun parseSingleToken(rawToken: String): ManeuverType? {
        return when (rawToken.trim().lowercase(Locale.ROOT)) {
            "left", "sharp_left" -> ManeuverType.LEFT
            "slight_left" -> ManeuverType.SLIGHT_LEFT
            "right", "sharp_right" -> ManeuverType.RIGHT
            "slight_right" -> ManeuverType.SLIGHT_RIGHT
            "through", "straight", "none" -> ManeuverType.STRAIGHT
            "reverse" -> ManeuverType.U_TURN
            "merge_to_left" -> ManeuverType.MERGE_LEFT
            "merge_to_right" -> ManeuverType.MERGE_RIGHT
            else -> null
        }
    }

    private fun isSlotCompatibleWithManeuver(
        allowed: Set<ManeuverType>,
        target: ManeuverType
    ): Boolean = when (target) {
        ManeuverType.LEFT -> ManeuverType.LEFT in allowed || ManeuverType.SLIGHT_LEFT in allowed
        ManeuverType.RIGHT -> ManeuverType.RIGHT in allowed || ManeuverType.SLIGHT_RIGHT in allowed
        ManeuverType.SLIGHT_LEFT, ManeuverType.EXIT_LEFT ->
            ManeuverType.SLIGHT_LEFT in allowed || ManeuverType.LEFT in allowed || ManeuverType.EXIT_LEFT in allowed
        ManeuverType.SLIGHT_RIGHT, ManeuverType.EXIT_RIGHT ->
            ManeuverType.SLIGHT_RIGHT in allowed || ManeuverType.RIGHT in allowed || ManeuverType.EXIT_RIGHT in allowed
        ManeuverType.MERGE_LEFT ->
            ManeuverType.MERGE_LEFT in allowed || ManeuverType.SLIGHT_LEFT in allowed
        ManeuverType.MERGE_RIGHT ->
            ManeuverType.MERGE_RIGHT in allowed || ManeuverType.SLIGHT_RIGHT in allowed
        ManeuverType.U_TURN ->
            ManeuverType.U_TURN in allowed || ManeuverType.LEFT in allowed
        ManeuverType.STRAIGHT -> ManeuverType.STRAIGHT in allowed
        ManeuverType.UNKNOWN -> false
    }

    /**
     * Option B fallback: when OSM provides a known directional `lanes` count (2..6)
     * but lacks `turn:lanes`, conservatively highlights the legal edge lane(s) for the maneuver.
     * Caller MUST mark `GuidanceEvent.isLaneInferredFromCount = true`.
     */
    fun inferFromLaneCount(
        laneCount: Int?,
        targetManeuver: ManeuverType
    ): List<LaneSlot>? {
        if (laneCount == null || laneCount !in 2..6) return null
        if (targetManeuver == ManeuverType.UNKNOWN) return null

        return (0 until laneCount).map { idx ->
            val isRecommended = when (targetManeuver) {
                ManeuverType.LEFT,
                ManeuverType.SLIGHT_LEFT,
                ManeuverType.EXIT_LEFT,
                ManeuverType.MERGE_LEFT,
                ManeuverType.U_TURN -> idx == 0

                ManeuverType.RIGHT,
                ManeuverType.SLIGHT_RIGHT,
                ManeuverType.EXIT_RIGHT,
                ManeuverType.MERGE_RIGHT -> idx == laneCount - 1

                ManeuverType.STRAIGHT -> if (laneCount >= 3) idx in 1 until (laneCount - 1) else true
                ManeuverType.UNKNOWN -> false
            }
            val dir = if (isRecommended) targetManeuver else ManeuverType.STRAIGHT
            LaneSlot(
                index = idx,
                allowedDirections = setOf(dir),
                isRecommended = isRecommended
            )
        }
    }
}

/**
 * SanityGuard absorbed from friend's app (`DrivingSanityGuard`) and adapted to Strict Fallback:
 * prevents contradictory lane recommendations (e.g. recommending leftmost lane on a >=3-lane road for a right turn).
 */
object LaneSanityGuard {

    fun isLeftFamily(dir: ManeuverType): Boolean = dir in setOf(
        ManeuverType.LEFT,
        ManeuverType.SLIGHT_LEFT,
        ManeuverType.EXIT_LEFT,
        ManeuverType.MERGE_LEFT,
        ManeuverType.U_TURN
    )

    fun isRightFamily(dir: ManeuverType): Boolean = dir in setOf(
        ManeuverType.RIGHT,
        ManeuverType.SLIGHT_RIGHT,
        ManeuverType.EXIT_RIGHT,
        ManeuverType.MERGE_RIGHT
    )

    fun isLaneLegallySane(
        targetManeuver: ManeuverType,
        laneIndex: Int,
        laneCount: Int,
        allowedDirections: Set<ManeuverType>
    ): Boolean {
        if (laneCount <= 0 || laneIndex !in 0 until laneCount) return false

        if (isRightFamily(targetManeuver)) {
            // Never recommend a left-only lane or the leftmost lane on a >=3-lane road for a right maneuver.
            if (allowedDirections.all { isLeftFamily(it) }) return false
            if (laneCount >= 3 && laneIndex == 0 && ManeuverType.RIGHT !in allowedDirections && ManeuverType.SLIGHT_RIGHT !in allowedDirections) {
                return false
            }
            return true
        }

        if (isLeftFamily(targetManeuver)) {
            // Never recommend a right-only lane or the rightmost lane on a >=3-lane road for a left maneuver.
            if (allowedDirections.all { isRightFamily(it) }) return false
            if (laneCount >= 3 && laneIndex == laneCount - 1 && ManeuverType.LEFT !in allowedDirections && ManeuverType.SLIGHT_LEFT !in allowedDirections) {
                return false
            }
            return true
        }

        return true
    }
}
