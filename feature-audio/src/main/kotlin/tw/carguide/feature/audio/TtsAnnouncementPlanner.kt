package tw.carguide.feature.audio

import tw.carguide.core.model.GuidanceEvent
import tw.carguide.core.model.LaneSlot
import tw.carguide.core.model.ManeuverType
import tw.carguide.core.model.RoadElevationIntent
import kotlin.math.roundToInt

/**
 * Pure JVM announcement planner implementing Ticket #4 mileage-staged TTS triggers,
 * per-junction deduplication, Hotfix `ttsOverride` priority, and ADR-003 Strict Fallback
 * (never speaks fabricated lane numbers when `event.lanes == null`).
 */
class TtsAnnouncementPlanner {

    enum class AnnouncementStage {
        FAR,
        NEAR
    }

    data class PlannedAnnouncement(
        val junctionKey: String,
        val stage: AnnouncementStage,
        val text: String,
        val isHotfixOverride: Boolean
    )

    companion object {
        // Spec mileage thresholds:
        // Expressway / Freeway: 1000m (FAR) / 400m (NEAR)
        const val EXPRESSWAY_FAR_MAX_M = 1150
        const val EXPRESSWAY_FAR_MIN_M = 451
        const val EXPRESSWAY_NEAR_MAX_M = 450
        const val EXPRESSWAY_NEAR_MIN_M = 30

        // Urban road: 350m (FAR) / 100m (NEAR)
        const val URBAN_FAR_MAX_M = 380
        const val URBAN_FAR_MIN_M = 131
        const val URBAN_NEAR_MAX_M = 130
        const val URBAN_NEAR_MIN_M = 20
    }

    private val spokenKeys = LinkedHashSet<String>()
    private var lastJunctionKey: String? = null

    /**
     * Evaluates a [GuidanceEvent] and returns a [PlannedAnnouncement] if it crosses an unspoken
     * mileage stage for the current junction; returns `null` if outside range or already spoken.
     */
    fun plan(event: GuidanceEvent): PlannedAnnouncement? {
        val stage = resolveStage(event) ?: return null
        val junctionKey = buildJunctionKey(event)

        // When entering a brand-new junction, prune stale dedup keys so returning to a road later works cleanly.
        if (lastJunctionKey != null && lastJunctionKey != junctionKey) {
            spokenKeys.clear()
        }
        lastJunctionKey = junctionKey

        val dedupKey = "$junctionKey::${stage.name}"
        if (dedupKey in spokenKeys) {
            return null
        }

        val (text, isOverride) = buildSpeechText(event, stage)
        if (text.isBlank()) return null

        spokenKeys.add(dedupKey)
        return PlannedAnnouncement(
            junctionKey = junctionKey,
            stage = stage,
            text = text,
            isHotfixOverride = isOverride
        )
    }

    fun reset() {
        spokenKeys.clear()
        lastJunctionKey = null
    }

    internal fun resolveStage(event: GuidanceEvent): AnnouncementStage? {
        val d = event.distanceMeters
        if (d <= 0) return null

        val isExpressway = event.roadClassIsExpressway || event.isHotfixMatched
        return if (isExpressway) {
            when (d) {
                in EXPRESSWAY_NEAR_MIN_M..EXPRESSWAY_NEAR_MAX_M -> AnnouncementStage.NEAR
                in EXPRESSWAY_FAR_MIN_M..EXPRESSWAY_FAR_MAX_M -> AnnouncementStage.FAR
                else -> null
            }
        } else {
            when (d) {
                in URBAN_NEAR_MIN_M..URBAN_NEAR_MAX_M -> AnnouncementStage.NEAR
                in URBAN_FAR_MIN_M..URBAN_FAR_MAX_M -> AnnouncementStage.FAR
                else -> null
            }
        }
    }

    internal fun buildSpeechText(
        event: GuidanceEvent,
        stage: AnnouncementStage
    ): Pair<String, Boolean> {
        // Hotfix ttsOverride takes top priority at FAR stage (and concise reminder at NEAR stage)
        val override = event.ttsOverride?.trim()
        if (!override.isNullOrBlank() && stage == AnnouncementStage.FAR) {
            return override to true
        }

        val distancePhrase = formatDistanceSpeech(event.distanceMeters, stage)
        val lanePhrase = formatLaneSpeech(event.lanes)
        val elevationPhrase = formatElevationSpeech(event.elevationIntent)
        val actionPhrase = formatManeuverSpeech(event.maneuver)
        val roadPhrase = event.targetRoadName.trim()

        val parts = ArrayList<String>(5)
        if (distancePhrase.isNotBlank()) parts.add(distancePhrase)
        if (lanePhrase.isNotBlank()) parts.add(lanePhrase)
        if (elevationPhrase.isNotBlank()) {
            parts.add(elevationPhrase)
        } else if (actionPhrase.isNotBlank()) {
            parts.add(actionPhrase)
        }
        if (roadPhrase.isNotBlank()) {
            val prefix = when (event.elevationIntent) {
                RoadElevationIntent.STAY_ELEVATED -> "續行"
                else -> "前往"
            }
            parts.add("$prefix$roadPhrase")
        }

        return parts.joinToString("，") to false
    }

    private fun buildJunctionKey(event: GuidanceEvent): String {
        val road = event.targetRoadName.trim().ifBlank { "UNKNOWN_ROAD" }
        return "$road|${event.maneuver.name}|${event.elevationIntent.name}"
    }

    private fun formatDistanceSpeech(distanceMeters: Int, stage: AnnouncementStage): String {
        if (distanceMeters >= 950) {
            val km = (distanceMeters / 100.0).roundToInt() / 10.0
            return if (km == 1.0) "前方一公里" else "前方${km}公里"
        }
        val rounded = ((distanceMeters + 25) / 50) * 50
        val display = if (rounded <= 50) distanceMeters else rounded
        return if (stage == AnnouncementStage.NEAR && distanceMeters <= 120) {
            "前方${display}公尺準備"
        } else {
            "前方${display}公尺"
        }
    }

    /**
     * Strict Fallback: returns empty string when `lanes == null` or no lanes are recommended.
     * Speaks from whichever road edge (left or right) is closer for instant driver comprehension.
     */
    private fun formatLaneSpeech(lanes: List<LaneSlot>?): String {
        if (lanes.isNullOrEmpty()) return ""
        val total = lanes.size
        val recIndices = lanes.filter { it.isRecommended }.map { it.index }.sorted()
        if (recIndices.isEmpty()) return ""

        if (recIndices.size == 1) {
            val idx = recIndices[0]
            return when {
                idx == 0 -> "請走最左側車道"
                idx == total - 1 -> "請走最右側車道"
                idx >= total / 2 -> "請走右起第${total - idx}車道"
                else -> "請走左起第${idx + 1}車道"
            }
        }

        // Multiple recommended lanes: measure distance from left edge vs right edge
        val distFromLeft = recIndices.first()
        val distFromRight = (total - 1) - recIndices.last()
        return if (distFromRight < distFromLeft) {
            // Closer to right edge (e.g. indices [2, 3] of 4 lanes -> "請走右起第1、2車道")
            val rightNums = recIndices.map { total - it }.sorted().joinToString("、")
            "請走右起第${rightNums}車道"
        } else {
            val leftNums = recIndices.map { it + 1 }.joinToString("、")
            "請走左起第${leftNums}車道"
        }
    }

    private fun formatElevationSpeech(intent: RoadElevationIntent): String = when (intent) {
        RoadElevationIntent.ELEVATED_RAMP -> "準備上高架匝道"
        RoadElevationIntent.EXIT_TO_SURFACE -> "準備下平面匝道"
        RoadElevationIntent.SURFACE_ROAD -> "請走橋下平面道路，切勿上高架"
        RoadElevationIntent.STAY_ELEVATED -> "請維持高架主線"
        RoadElevationIntent.UNKNOWN -> ""
    }

    private fun formatManeuverSpeech(maneuver: ManeuverType): String = when (maneuver) {
        ManeuverType.LEFT -> "左轉"
        ManeuverType.RIGHT -> "右轉"
        ManeuverType.SLIGHT_LEFT, ManeuverType.EXIT_LEFT -> "靠左行駛"
        ManeuverType.SLIGHT_RIGHT, ManeuverType.EXIT_RIGHT -> "靠右行駛"
        ManeuverType.MERGE_LEFT -> "向左匯入"
        ManeuverType.MERGE_RIGHT -> "向右匯入"
        ManeuverType.U_TURN -> "迴轉"
        ManeuverType.STRAIGHT -> "直行"
        ManeuverType.UNKNOWN -> ""
    }
}
