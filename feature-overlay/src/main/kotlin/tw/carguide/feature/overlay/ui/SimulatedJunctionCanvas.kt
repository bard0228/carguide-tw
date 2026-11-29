package tw.carguide.feature.overlay.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tw.carguide.core.model.GuidanceEvent
import tw.carguide.core.model.JunctionBranch
import tw.carguide.core.model.ManeuverType
import tw.carguide.core.model.RoadElevationIntent
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Hybrid Dual-Track Simulated Junction Preview (Ticket #3):
 * - Track A: Flat vector Taiwan Elevated / Surface split signboard when `elevationIntent != UNKNOWN`.
 * - Track B: Real heading-up OSM branch geometry Canvas when `junctionBranches` has >= 2 branches.
 * - Strict Fallback: Renders nothing when both elevation intent is UNKNOWN and no OSM branches exist.
 */
@Composable
fun SimulatedJunctionPreview(
    event: GuidanceEvent,
    urgencyColor: Color,
    modifier: Modifier = Modifier
) {
    val hasSignboard = event.elevationIntent != RoadElevationIntent.UNKNOWN
    val branches = event.junctionBranches?.takeIf { it.size >= 2 }
    if (!hasSignboard && branches == null) return

    val palette = LocalLiquidGlassPalette.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (palette.isDark) Color(0xFF0A101D) else Color(0xFFEAF0F8))
            .border(0.75.dp, palette.innerChipBorder, RoundedCornerShape(16.dp))
    ) {
        if (hasSignboard) {
            ElevationSplitSignboard(
                intent = event.elevationIntent,
                targetRoadName = event.targetRoadName,
                maneuver = event.maneuver
            )
        }

        if (branches != null) {
            OsmJunctionGeometryCanvas(
                branches = branches,
                vehicleHeadingDeg = event.vehicleHeadingDeg,
                maneuver = event.maneuver,
                trajectoryColor = urgencyColor,
                isDark = palette.isDark,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(108.dp)
            )
        }
    }
}

/**
 * Track A: Flat vector Taiwan gantry signboard contrasting Elevated vs Surface split.
 */
@Composable
private fun ElevationSplitSignboard(
    intent: RoadElevationIntent,
    targetRoadName: String,
    maneuver: ManeuverType
) {
    val shortTarget = targetRoadName.ifBlank { "目標路段" }
    val isLeftTarget = maneuver in setOf(
        ManeuverType.LEFT,
        ManeuverType.SLIGHT_LEFT,
        ManeuverType.EXIT_LEFT,
        ManeuverType.MERGE_LEFT
    )

    val leftTitle: String
    val leftSub: String
    val leftActive: Boolean
    val leftBg: Color

    val rightTitle: String
    val rightSub: String
    val rightActive: Boolean
    val rightBg: Color

    when (intent) {
        RoadElevationIntent.ELEVATED_RAMP -> {
            if (isLeftTarget) {
                leftTitle = "上高架 / 匝道"
                leftSub = shortTarget
                leftActive = true
                leftBg = Color(0xFF0F766E)
                rightTitle = "平面主線"
                rightSub = "非引道車道"
                rightActive = false
                rightBg = Color(0xFF1E293B)
            } else {
                leftTitle = "平面主線"
                leftSub = "非引道車道"
                leftActive = false
                leftBg = Color(0xFF1E293B)
                rightTitle = "上高架 / 匝道"
                rightSub = shortTarget
                rightActive = true
                rightBg = Color(0xFF0F766E)
            }
        }

        RoadElevationIntent.EXIT_TO_SURFACE -> {
            leftTitle = "高架主線"
            leftSub = "續行高架"
            leftActive = false
            leftBg = Color(0xFF1E293B)
            rightTitle = "下平面 / 匝道"
            rightSub = shortTarget
            rightActive = true
            rightBg = Color(0xFFB45309)
        }

        RoadElevationIntent.SURFACE_ROAD -> {
            leftTitle = "高架主線"
            leftSub = "切勿上橋"
            leftActive = false
            leftBg = Color(0xFF1E293B)
            rightTitle = "橋下平面"
            rightSub = shortTarget
            rightActive = true
            rightBg = Color(0xFFB45309)
        }

        RoadElevationIntent.STAY_ELEVATED -> {
            leftTitle = "維持高架主線"
            leftSub = shortTarget
            leftActive = true
            leftBg = Color(0xFF1D4ED8)
            rightTitle = "右側出口"
            rightSub = "勿下匝道"
            rightActive = false
            rightBg = Color(0xFF1E293B)
        }

        RoadElevationIntent.UNKNOWN -> return
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF0F172A))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        SignboardCell(
            title = leftTitle,
            subtitle = leftSub,
            isActive = leftActive,
            activeBg = leftBg,
            maneuver = if (leftActive) maneuver else ManeuverType.STRAIGHT,
            modifier = Modifier.weight(1f)
        )
        SignboardCell(
            title = rightTitle,
            subtitle = rightSub,
            isActive = rightActive,
            activeBg = rightBg,
            maneuver = if (rightActive) maneuver else ManeuverType.STRAIGHT,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun SignboardCell(
    title: String,
    subtitle: String,
    isActive: Boolean,
    activeBg: Color,
    maneuver: ManeuverType,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (isActive) activeBg else Color(0xFF1E293B).copy(alpha = 0.72f))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        ManeuverArrowIcon(
            maneuver = maneuver,
            tint = if (isActive) Color.White else Color(0xFF64748B),
            modifier = Modifier.size(18.dp),
            strokeRatio = 0.15f
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (isActive) Color.White else Color(0xFF94A3B8),
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = if (isActive) Color.White.copy(alpha = 0.88f) else Color(0xFF64748B),
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Track B: Heading-up OSM real branch geometry Canvas with high-contrast target trajectory curve.
 */
@Composable
private fun OsmJunctionGeometryCanvas(
    branches: List<JunctionBranch>,
    vehicleHeadingDeg: Float,
    maneuver: ManeuverType,
    trajectoryColor: Color,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.clipToBounds()) {
        val w = size.width
        val h = size.height
        val center = Offset(w * 0.50f, h * 0.56f)
        val edgeExtendRadius = kotlin.math.hypot(w, h)
        val trajectoryReach = minOf(w * 0.42f, h * 0.46f)

        val roadFill = if (isDark) Color(0xFF283244) else Color(0xFF64748B)
        val elevatedEdge = if (isDark) Color(0xFF38BDF8).copy(alpha = 0.72f) else Color(0xFF0284C7).copy(alpha = 0.72f)
        val normalEdge = if (isDark) Color(0xFF475569) else Color(0xFFCBD5E1)
        val laneDashColor = Color.White.copy(alpha = if (isDark) 0.42f else 0.65f)
        val laneDashEffect = PathEffect.dashPathEffect(floatArrayOf(9.dp.toPx(), 7.dp.toPx()), 0f)

        // Draw incoming approach leg flush to bottom card edge (thick asphalt + dashed center line)
        val approachStart = Offset(center.x, h + 4f)
        drawLine(
            color = normalEdge,
            start = approachStart,
            end = center,
            strokeWidth = 34.dp.toPx(),
            cap = StrokeCap.Butt
        )
        drawLine(
            color = roadFill,
            start = approachStart,
            end = center,
            strokeWidth = 28.dp.toPx(),
            cap = StrokeCap.Butt
        )
        drawLine(
            color = laneDashColor,
            start = approachStart,
            end = center,
            strokeWidth = 1.6.dp.toPx(),
            pathEffect = laneDashEffect
        )

        // Filter non-incoming branches and compute visual angles (spread narrow Y-forks for readability)
        val outgoing = branches.mapNotNull { branch ->
            val relDeg = normalizeRelativeAngleDeg(branch.bearingDegrees - vehicleHeadingDeg)
            if (abs(abs(relDeg) - 180f) < 25f) null else branch to relDeg
        }.sortedBy { it.second }

        val visualAngles = spreadNarrowForkAngles(outgoing.map { it.second })

        var selectedIdx = -1
        var bestAngleDiff = Float.MAX_VALUE
        val expectedRelAngle = expectedRelativeAngleDeg(maneuver)

        outgoing.forEachIndexed { idx, (branch, realRelDeg) ->
            val displayDeg = visualAngles[idx]
            val rad = Math.toRadians((displayDeg - 90f).toDouble())
            val end = Offset(
                x = center.x + (cos(rad) * edgeExtendRadius).toFloat(),
                y = center.y + (sin(rad) * edgeExtendRadius).toFloat()
            )
            val widthDp = when {
                branch.roadClass.startsWith("motorway") || branch.roadClass.startsWith("trunk") -> 28f
                branch.roadClass.startsWith("primary") || branch.roadClass.startsWith("secondary") -> 24f
                else -> 20f
            }

            // Outer road casing extending cleanly to card edge
            drawLine(
                color = if (branch.isElevated) elevatedEdge else normalEdge,
                start = center,
                end = end,
                strokeWidth = (widthDp + 5f).dp.toPx(),
                cap = StrokeCap.Butt
            )
            // Inner asphalt surface extending cleanly to card edge
            drawLine(
                color = roadFill,
                start = center,
                end = end,
                strokeWidth = widthDp.dp.toPx(),
                cap = StrokeCap.Butt
            )
            // Dashed lane marking along each road branch
            drawLine(
                color = laneDashColor,
                start = center,
                end = end,
                strokeWidth = 1.4.dp.toPx(),
                pathEffect = laneDashEffect
            )

            val angleDiff = abs(realRelDeg - expectedRelAngle)
            if (branch.isTargetRoute) {
                selectedIdx = idx
                bestAngleDiff = -1f
            } else if (bestAngleDiff >= 0f && angleDiff < bestAngleDiff) {
                bestAngleDiff = angleDiff
                selectedIdx = idx
            }
        }

        // Seamless asphalt hub circle joining approach and outgoing legs
        drawCircle(
            color = roadFill,
            radius = 15.dp.toPx(),
            center = center
        )

        // Draw high-contrast guidance trajectory following road geometry
        val targetDisplayDeg = if (selectedIdx in visualAngles.indices) {
            visualAngles[selectedIdx]
        } else {
            expectedRelAngle
        }

        val targetRad = Math.toRadians((targetDisplayDeg - 90f).toDouble())
        val tip = Offset(
            x = center.x + (cos(targetRad) * trajectoryReach).toFloat(),
            y = center.y + (sin(targetRad) * trajectoryReach).toFloat()
        )

        // Sharp / non-smooth turns (>= 55 deg) follow the road centerline with a crisp angled bend;
        // gentle Y-forks (< 55 deg) keep a subtle curve.
        val isSharpTurn = abs(targetDisplayDeg) >= 55f
        val curvePath = Path().apply {
            moveTo(approachStart.x, h - 6.dp.toPx())
            if (isSharpTurn) {
                lineTo(center.x, center.y)
                lineTo(tip.x, tip.y)
            } else {
                quadraticTo(center.x, center.y, tip.x, tip.y)
            }
        }

        // Dark contrast halo beneath trajectory
        drawPath(
            path = curvePath,
            color = Color(0xFF0F172A).copy(alpha = 0.78f),
            style = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        // Bright guidance trajectory stroke
        drawPath(
            path = curvePath,
            color = trajectoryColor,
            style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        // Trajectory arrowhead aligned with exit tangent
        val tangentAngle = atan2(tip.y - center.y, tip.x - center.x)
        val headLen = 12.dp.toPx()
        val spread = Math.toRadians(34.0).toFloat()
        val headPath = Path().apply {
            moveTo(
                tip.x - headLen * cos(tangentAngle - spread),
                tip.y - headLen * sin(tangentAngle - spread)
            )
            lineTo(tip.x, tip.y)
            lineTo(
                tip.x - headLen * cos(tangentAngle + spread),
                tip.y - headLen * sin(tangentAngle + spread)
            )
        }
        drawPath(
            path = headPath,
            color = trajectoryColor,
            style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

/**
 * Ensures adjacent branches separated by less than 32 deg (common in highway ramps / Y-forks)
 * are visually spread apart to at least 32 deg so drivers can distinguish them in 0.5s.
 */
private fun spreadNarrowForkAngles(sortedAngles: List<Float>): List<Float> {
    if (sortedAngles.size < 2) return sortedAngles
    val result = sortedAngles.toMutableList()
    val minSeparation = 32f
    for (i in 0 until result.lastIndex) {
        val gap = result[i + 1] - result[i]
        if (gap in 0f..minSeparation) {
            val push = (minSeparation - gap) * 0.5f
            result[i] -= push
            result[i + 1] += push
        }
    }
    return result
}

private fun normalizeRelativeAngleDeg(deg: Float): Float {
    var d = ((deg % 360f) + 360f) % 360f
    if (d > 180f) d -= 360f
    return d
}

private fun expectedRelativeAngleDeg(maneuver: ManeuverType): Float = when (maneuver) {
    ManeuverType.LEFT -> -90f
    ManeuverType.RIGHT -> 90f
    ManeuverType.SLIGHT_LEFT, ManeuverType.EXIT_LEFT, ManeuverType.MERGE_LEFT -> -38f
    ManeuverType.SLIGHT_RIGHT, ManeuverType.EXIT_RIGHT, ManeuverType.MERGE_RIGHT -> 38f
    ManeuverType.U_TURN -> -165f
    ManeuverType.STRAIGHT, ManeuverType.UNKNOWN -> 0f
}
