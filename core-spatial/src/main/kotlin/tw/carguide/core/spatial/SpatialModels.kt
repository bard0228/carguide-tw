package tw.carguide.core.spatial

import tw.carguide.core.model.JunctionBranch
import tw.carguide.core.model.LaneSlot
import tw.carguide.core.model.RoadElevationIntent

/**
 * GPS kinematics sample (ADR-003: intentionally excludes GPS altitude/barometer).
 */
data class GpsSample(
    val lat: Double,
    val lng: Double,
    val headingDeg: Float,
    val speedKmh: Int,
    val accuracyMeters: Float,
    val timestampMs: Long
) {
    fun isReliable(nowMs: Long = timestampMs): Boolean {
        if (accuracyMeters <= 0f || accuracyMeters > MAX_ACCURACY_METERS) return false
        val ageMs = nowMs - timestampMs
        return ageMs in 0..MAX_AGE_MS
    }

    companion object {
        const val MAX_ACCURACY_METERS = 35f
        const val MAX_AGE_MS = 3_000L
    }
}

/**
 * Candidate road segment returned from `taiwan_roads.sqlite` R*Tree spatial index.
 */
data class RoadSegmentCandidate(
    val segId: Long,
    val wayId: Long,
    val name: String,
    val ref: String,
    val highway: String,
    val oneway: Int,
    val lanes: Int?,
    val lanesForward: Int?,
    val lanesBackward: Int?,
    val turnLanes: String?,
    val turnLanesForward: String?,
    val turnLanesBackward: String?,
    val maxspeedKmh: Int?,
    val isBridge: Boolean,
    val layer: Int,
    val isLink: Boolean,
    val startNodeId: Long,
    val endNodeId: Long,
    val startLat: Double,
    val startLng: Double,
    val endLat: Double,
    val endLng: Double,
    val bearingDeg: Float
) {
    val isElevated: Boolean
        get() = isBridge || layer > 0

    val isExpresswayClass: Boolean
        get() = highway in setOf("motorway", "motorway_link", "trunk", "trunk_link")
}

data class JunctionBranchRecord(
    val nodeId: Long,
    val lat: Double,
    val lng: Double,
    val branchWayId: Long,
    val bearingDeg: Float,
    val isElevated: Boolean,
    val roadClass: String,
    val roadName: String
)

data class SpatialMatchResult(
    val segment: RoadSegmentCandidate,
    val isTravellingForward: Boolean,
    val distanceToSegmentMeters: Double,
    val headingDiffDeg: Double,
    val rawTurnLanesForDirection: String?,
    val upcomingBranches: List<JunctionBranch>
)

data class HotfixInterchange(
    val id: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val headingDeg: Float,
    val headingToleranceDeg: Float,
    val triggerRadiusMeters: Int,
    val requiredKeyword: String,
    val elevationIntent: RoadElevationIntent,
    val totalLanes: Int,
    val recommendedLaneIndices: List<Int>,
    val ttsOverride: String?
)

/**
 * Storage abstraction over `taiwan_roads.sqlite` R*Tree index.
 * Implemented by [AndroidSqliteRoadDataSource] on Android and by JDBC in JVM integration tests.
 */
interface RoadSpatialDataSource {
    fun querySegmentsInBounds(
        minLat: Double,
        maxLat: Double,
        minLng: Double,
        maxLng: Double
    ): List<RoadSegmentCandidate>

    fun queryJunctionBranches(nodeId: Long): List<JunctionBranchRecord>
}

data class DecisionDiagnostics(
    val spatialFrozenReason: String? = null,
    val matchedWayId: Long? = null,
    val matchedRoadName: String? = null,
    val hotfixId: String? = null,
    val sanityGuardRejected: Boolean = false,
    val matchedLanes: List<LaneSlot>? = null
)
