package tw.carguide.core.spatial

import tw.carguide.core.model.JunctionBranch

/**
 * Matches a GPS position + heading against the offline R*Tree-indexed `taiwan_roads.sqlite`
 * road network and retrieves directional `turn:lanes` + upcoming intersection branch bearings.
 */
class SpatialMatcher(
    private val dataSource: RoadSpatialDataSource
) {
    companion object {
        const val SEARCH_RADIUS_METERS = 45.0
        const val MAX_SNAP_DISTANCE_METERS = 35.0
        const val MAX_HEADING_DIFF_DEG = 45.0
    }

    fun match(
        lat: Double,
        lng: Double,
        headingDeg: Float,
        targetRoadHint: String = "",
        preferExpressway: Boolean = false
    ): SpatialMatchResult? {
        val box = GeoMath.boundingBox(lat, lng, SEARCH_RADIUS_METERS)
        val candidates = dataSource.querySegmentsInBounds(box[0], box[1], box[2], box[3])
        if (candidates.isEmpty()) return null

        var bestCandidate: RoadSegmentCandidate? = null
        var bestForward = true
        var bestDist = Double.MAX_VALUE
        var bestHeadingDiff = Double.MAX_VALUE
        var bestScore = Double.MAX_VALUE

        for (seg in candidates) {
            val dist = GeoMath.pointToSegmentDistanceMeters(
                lat = lat,
                lng = lng,
                startLat = seg.startLat,
                startLng = seg.startLng,
                endLat = seg.endLat,
                endLng = seg.endLng
            )
            if (dist > MAX_SNAP_DISTANCE_METERS) continue

            val fwdDiff = GeoMath.minimumBearingDiffDeg(headingDeg, seg.bearingDeg)
            val revDiff = GeoMath.minimumBearingDiffDeg(headingDeg, (seg.bearingDeg + 180f) % 360f)

            val (isForward, headingDiff) = when (seg.oneway) {
                1 -> true to fwdDiff
                -1 -> false to revDiff
                else -> if (fwdDiff <= revDiff) (true to fwdDiff) else (false to revDiff)
            }

            if (headingDiff > MAX_HEADING_DIFF_DEG) continue

            // Prefer closer distance + tighter heading alignment; give a small bonus when road name/ref matches hint
            val nameBonus = if (targetRoadHint.isNotBlank() && (
                    (seg.name.isNotBlank() && targetRoadHint.contains(seg.name)) ||
                        (seg.ref.isNotBlank() && targetRoadHint.contains(seg.ref))
                    )
            ) {
                -6.0
            } else {
                0.0
            }
            val expresswayBonus = if (preferExpressway && (seg.isExpresswayClass || seg.isElevated)) -8.0 else 0.0
            val score = dist + (headingDiff * 0.35) + nameBonus + expresswayBonus
            if (score < bestScore) {
                bestScore = score
                bestCandidate = seg
                bestForward = isForward
                bestDist = dist
                bestHeadingDiff = headingDiff
            }
        }

        val matched = bestCandidate ?: return null
        val rawTurnLanes = resolveTurnLanesForDirection(matched, bestForward)

        val aheadNodeId = if (bestForward) matched.endNodeId else matched.startNodeId
        val rawBranches = dataSource.queryJunctionBranches(aheadNodeId)
        val branches = rawBranches.map { rec ->
            val isTarget = targetRoadHint.isNotBlank() &&
                rec.roadName.isNotBlank() &&
                (targetRoadHint.contains(rec.roadName) || rec.roadName.contains(targetRoadHint))
            JunctionBranch(
                bearingDegrees = rec.bearingDeg,
                isTargetRoute = isTarget,
                isElevated = rec.isElevated,
                roadClass = rec.roadClass
            )
        }

        return SpatialMatchResult(
            segment = matched,
            isTravellingForward = bestForward,
            distanceToSegmentMeters = bestDist,
            headingDiffDeg = bestHeadingDiff,
            rawTurnLanesForDirection = rawTurnLanes,
            upcomingBranches = branches
        )
    }

    private fun resolveTurnLanesForDirection(
        seg: RoadSegmentCandidate,
        isTravellingForward: Boolean
    ): String? {
        return if (isTravellingForward) {
            seg.turnLanesForward?.takeIf { it.isNotBlank() }
                ?: seg.turnLanes?.takeIf { it.isNotBlank() && seg.oneway >= 0 }
        } else {
            seg.turnLanesBackward?.takeIf { it.isNotBlank() }
                ?: seg.turnLanes?.takeIf { it.isNotBlank() && seg.oneway == -1 }
        }
    }
}
