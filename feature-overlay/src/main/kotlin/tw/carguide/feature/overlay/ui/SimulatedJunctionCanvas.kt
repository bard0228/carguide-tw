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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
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
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val center = Offset(w * 0.50f, h * 0.54f)
        val armRadius = minOf(w * 0.40f, h * 0.44f)

        val roadFill = if (isDark) Color(0xFF334155) else Color(0xFF94A3B8)
        val elevatedEdge = if (isDark) Color(0xFF38BDF8).copy(alpha = 0.55f) else Color(0xFF0284C7).copy(alpha = 0.55f)
        val normalEdge = if (isDark) Color(0xFF475569) else Color(0xFFCBD5E1)

        // Draw incoming approach leg from bottom center (180 deg relative to heading-up)
        val approachStart = Offset(center.x, h * 0.94f)
        drawLine(
            color = normalEdge,
            start = approachStart,
            end = center,
            strokeWidth = 19.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            color = roadFill,
            start = approachStart,
            end = center,
            strokeWidth = 15.dp.toPx(),
            cap = StrokeCap.Round
        )

        // Draw every real OSM branch rotated relative to vehicleHeadingDeg (0 deg = straight up)
        var selectedBranch: JunctionBranch? = null
        var bestAngleDiff = Float.MAX_VALUE
        val expectedRelAngle = expectedRelativeAngleDeg(maneuver)

        for (branch in branches) {
            val relDeg = normalizeRelativeAngleDeg(branch.bearingDegrees - vehicleHeadingDeg)
            // Skip drawing the incoming leg duplicate (within 25 deg of 180)
            if (abs(abs(relDeg) - 180f) < 25f) continue

            val rad = Math.toRadians((relDeg - 90f).toDouble())
            val end = Offset(
                x = center.x + (cos(rad) * armRadius).toFloat(),
                y = center.y + (sin(rad) * armRadius).toFloat()
            )
            val widthDp = when {
                branch.roadClass.startsWith("motorway") || branch.roadClass.startsWith("trunk") -> 16f
                branch.roadClass.startsWith("primary") || branch.roadClass.startsWith("secondary") -> 13f
                else -> 10f
            }

            // Outer road casing
            drawLine(
                color = if (branch.isElevated) elevatedEdge else normalEdge,
                start = center,
                end = end,
                strokeWidth = (widthDp + 4f).dp.toPx(),
                cap = StrokeCap.Round
            )
            // Inner asphalt surface
            drawLine(
                color = roadFill,
                start = center,
                end = end,
                strokeWidth = widthDp.dp.toPx(),
                cap = StrokeCap.Round
            )

            // Pick target branch: explicit isTargetRoute first, otherwise closest angle to maneuver
            val angleDiff = abs(relDeg - expectedRelAngle)
            if (branch.isTargetRoute) {
                selectedBranch = branch
                bestAngleDiff = -1f
            } else if (bestAngleDiff >= 0f && angleDiff < bestAngleDiff) {
                bestAngleDiff = angleDiff
                selectedBranch = branch
            }
        }

        // Draw crisp hub circle at intersection center
        drawCircle(
            color = roadFill,
            radius = 9.dp.toPx(),
            center = center
        )

        // Draw high-contrast guidance trajectory curve from approach into the target OSM branch
        val targetRelDeg = selectedBranch?.let {
            normalizeRelativeAngleDeg(it.bearingDegrees - vehicleHeadingDeg)
        } ?: expectedRelAngle

        val targetRad = Math.toRadians((targetRelDeg - 90f).toDouble())
        val tip = Offset(
            x = center.x + (cos(targetRad) * armRadius * 0.86f).toFloat(),
            y = center.y + (sin(targetRad) * armRadius * 0.86f).toFloat()
        )

        val curvePath = Path().apply {
            moveTo(approachStart.x, approachStart.y - 4.dp.toPx())
            quadraticTo(center.x, center.y, tip.x, tip.y)
        }

        // Dark contrast halo beneath trajectory curve
        drawPath(
            path = curvePath,
            color = Color(0xFF0F172A).copy(alpha = 0.72f),
            style = Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        // Bright guidance trajectory stroke
        drawPath(
            path = curvePath,
            color = trajectoryColor,
            style = Stroke(width = 5.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        // Trajectory arrowhead aligned with exit tangent
        val tangentAngle = atan2(tip.y - center.y, tip.x - center.x)
        val headLen = 11.dp.toPx()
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
            style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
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
