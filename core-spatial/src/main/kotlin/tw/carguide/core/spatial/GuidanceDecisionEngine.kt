package tw.carguide.core.spatial

import tw.carguide.core.model.GuidanceEvent
import tw.carguide.core.model.LaneSlot
import tw.carguide.core.model.ManeuverType
import tw.carguide.core.model.ParsedNotification
import tw.carguide.core.model.RoadElevationIntent

/**
 * Core spatial & Strict Fallback decision engine (ADR-001 & ADR-003).
 *
 * Resolution hierarchy:
 * 1. GPS drift / tunnel freeze (`accuracy > 35m` or `age > 3s`): freeze spatial queries and output
 *    strictly notification-derived guidance (`lanes = null`, `osmSpeedLimitKmh = null`).
 * 2. Local `hotfix_interchanges.json` override: if matched within radius, heading tolerance, and keyword,
 *    forces verified lanes and elevation intent (`isHotfixMatched = true`).
 * 3. Offline OSM R*Tree spatial match: extracts directional `turn:lanes` (validated via [LaneSanityGuard]),
 *    pure OSM `maxspeed`, elevation topology (`bridge`/`layer`/`*_link`), and `junctionBranches`.
 * 4. Strict Fallback: missing `turn:lanes` or `maxspeed` ALWAYS yields `null` (never fabricated).
 */
class GuidanceDecisionEngine(
    private val spatialMatcher: SpatialMatcher,
    private val hotfixRepository: HotfixInterchangeRepository
) {
    data class DecisionResult(
        val event: GuidanceEvent,
        val diagnostics: DecisionDiagnostics
    )

    fun evaluate(
        notification: ParsedNotification,
        gps: GpsSample?,
        nowMs: Long = notification.timestampMs,
        allowLaneCountInference: Boolean = false
    ): DecisionResult {
        val currentSpeed = gps?.speedKmh?.coerceAtLeast(0) ?: 0

        // Rule 1: GPS drift / tunnel signal loss -> freeze spatial matching, strict notification-only fallback.
        if (gps == null) {
            return DecisionResult(
                event = notification.toMinimalGuidanceEvent(currentSpeedKmh = 0),
                diagnostics = DecisionDiagnostics(spatialFrozenReason = "NO_GPS_FIX")
            )
        }
        if (!gps.isReliable(nowMs)) {
            val reason = if (gps.accuracyMeters > GpsSample.MAX_ACCURACY_METERS) {
                "GPS_ACCURACY_DRIFT_${gps.accuracyMeters.toInt()}M"
            } else {
                "GPS_STALE_${(nowMs - gps.timestampMs).coerceAtLeast(0)}MS"
            }
            return DecisionResult(
                event = notification.toMinimalGuidanceEvent(currentSpeedKmh = currentSpeed),
                diagnostics = DecisionDiagnostics(spatialFrozenReason = reason)
            )
        }

        val fullContext = listOf(notification.rawTitle, notification.rawText, notification.targetRoadName)
            .filter { it.isNotBlank() }
            .joinToString(" ")

        // Run OSM spatial query so even Hotfix matches can still receive real OSM speed limit & junction geometry.
        val spatialMatch = spatialMatcher.match(
            lat = gps.lat,
            lng = gps.lng,
            headingDeg = gps.headingDeg,
            targetRoadHint = notification.targetRoadName,
            preferExpressway = notification.roadClassIsExpressway
        )

        // Rule 2: Hotfix Interchange Override
        val hotfix = hotfixRepository.findMatch(
            lat = gps.lat,
            lng = gps.lng,
            headingDeg = gps.headingDeg,
            notificationContextText = fullContext
        )
        if (hotfix != null) {
            val hotfixLanes = buildHotfixLanes(hotfix, notification.maneuver)
            val event = GuidanceEvent(
                timestampMs = nowMs,
                targetRoadName = notification.targetRoadName.ifBlank { hotfix.name },
                distanceMeters = notification.distanceMeters,
                maneuver = notification.maneuver,
                elevationIntent = if (hotfix.elevationIntent != RoadElevationIntent.UNKNOWN) {
                    hotfix.elevationIntent
                } else {
                    notification.elevationIntent
                },
                lanes = hotfixLanes,
                junctionBranches = spatialMatch?.upcomingBranches?.takeIf { it.isNotEmpty() },
                currentSpeedKmh = currentSpeed,
                osmSpeedLimitKmh = spatialMatch?.segment?.maxspeedKmh, // Pure OSM maxspeed or null
                isHotfixMatched = true,
                roadClassIsExpressway = notification.roadClassIsExpressway ||
                    (spatialMatch?.segment?.isExpresswayClass == true) ||
                    hotfix.triggerRadiusMeters >= 800,
                roadPrefix = notification.roadPrefix,
                chainedManeuver = notification.chainedManeuver,
                vehicleHeadingDeg = gps.headingDeg,
                ttsOverride = hotfix.ttsOverride
            )
            return DecisionResult(
                event = event,
                diagnostics = DecisionDiagnostics(
                    matchedWayId = spatialMatch?.segment?.wayId,
                    matchedRoadName = spatialMatch?.segment?.name,
                    hotfixId = hotfix.id,
                    matchedLanes = hotfixLanes
                )
            )
        }

        // Rule 3: Offline OSM Spatial Match + LaneSanityGuard + Optional Option-B Lane Count Inference
        val (osmLanes, sanityRejected) = TurnLanesParser.parseAndRecommend(
            rawTurnLanes = spatialMatch?.rawTurnLanesForDirection,
            targetManeuver = notification.maneuver
        )
        val inferredLanes = if (osmLanes == null && !sanityRejected && allowLaneCountInference && spatialMatch != null) {
            val seg = spatialMatch.segment
            val directionalCount = if (spatialMatch.isTravellingForward) {
                seg.lanesForward ?: seg.lanes?.let { if (seg.oneway != 0) it else (it / 2).coerceAtLeast(1) }
            } else {
                seg.lanesBackward ?: seg.lanes?.let { if (seg.oneway == -1) it else (it / 2).coerceAtLeast(1) }
            }
            TurnLanesParser.inferFromLaneCount(directionalCount, notification.maneuver)
        } else {
            null
        }
        val finalLanes = osmLanes ?: inferredLanes
        val isInferred = osmLanes == null && inferredLanes != null

        val resolvedElevation = resolveElevationIntent(
            notificationIntent = notification.elevationIntent,
            spatialMatch = spatialMatch,
            speedKmh = currentSpeed
        )

        val event = GuidanceEvent(
            timestampMs = nowMs,
            targetRoadName = notification.targetRoadName.ifBlank { spatialMatch?.segment?.name.orEmpty() },
            distanceMeters = notification.distanceMeters,
            maneuver = notification.maneuver,
            elevationIntent = resolvedElevation,
            lanes = finalLanes,
            junctionBranches = spatialMatch?.upcomingBranches?.takeIf { it.isNotEmpty() },
            currentSpeedKmh = currentSpeed,
            osmSpeedLimitKmh = spatialMatch?.segment?.maxspeedKmh, // Strictly null when OSM lacks maxspeed
            isHotfixMatched = false,
            roadClassIsExpressway = notification.roadClassIsExpressway ||
                (spatialMatch?.segment?.isExpresswayClass == true),
            roadPrefix = notification.roadPrefix,
            chainedManeuver = notification.chainedManeuver,
            vehicleHeadingDeg = gps.headingDeg,
            isLaneInferredFromCount = isInferred
        )

        return DecisionResult(
            event = event,
            diagnostics = DecisionDiagnostics(
                matchedWayId = spatialMatch?.segment?.wayId,
                matchedRoadName = spatialMatch?.segment?.name,
                sanityGuardRejected = sanityRejected,
                matchedLanes = finalLanes
            )
        )
    }

    /**
     * Jointly determines road elevation intent using notification intent + OSM `bridge`/`layer`/`*_link`
     * + upcoming fork topology + speed profile — NEVER GPS altitude or barometer (ADR-003).
     */
    private fun resolveElevationIntent(
        notificationIntent: RoadElevationIntent,
        spatialMatch: SpatialMatchResult?,
        speedKmh: Int
    ): RoadElevationIntent {
        // Explicit notification intent (including surface negation like "勿上高架") takes highest priority.
        if (notificationIntent != RoadElevationIntent.UNKNOWN) {
            return notificationIntent
        }
        val seg = spatialMatch?.segment ?: return RoadElevationIntent.UNKNOWN

        val hasElevatedTargetBranch = spatialMatch.upcomingBranches.any { it.isTargetRoute && it.isElevated }
        val hasSurfaceTargetBranch = spatialMatch.upcomingBranches.any { it.isTargetRoute && !it.isElevated }
        val hasElevatedForkAhead = spatialMatch.upcomingBranches.any { it.isElevated }

        return when {
            hasElevatedTargetBranch && !seg.isElevated -> RoadElevationIntent.ELEVATED_RAMP
            hasSurfaceTargetBranch && hasElevatedForkAhead -> RoadElevationIntent.SURFACE_ROAD
            seg.isLink && seg.isElevated -> RoadElevationIntent.ELEVATED_RAMP
            seg.isElevated && seg.isExpresswayClass && speedKmh >= 60 -> RoadElevationIntent.STAY_ELEVATED
            else -> RoadElevationIntent.UNKNOWN
        }
    }

    private fun buildHotfixLanes(
        hotfix: HotfixInterchange,
        maneuver: ManeuverType
    ): List<LaneSlot>? {
        if (hotfix.totalLanes <= 0) return null
        val recSet = hotfix.recommendedLaneIndices.toSet()
        return (0 until hotfix.totalLanes).map { idx ->
            val isRec = idx in recSet
            val dir = if (isRec && maneuver != ManeuverType.UNKNOWN) {
                maneuver
            } else {
                ManeuverType.STRAIGHT
            }
            LaneSlot(
                index = idx,
                allowedDirections = setOf(dir),
                isRecommended = isRec
            )
        }
    }
}
