package tw.carguide.feature.overlay.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import tw.carguide.core.model.ManeuverType
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Bold, flat vector maneuver icons rendered with crisp rounded strokes (Zero Emoji).
 */
@Composable
fun ManeuverArrowIcon(
    maneuver: ManeuverType,
    tint: Color,
    modifier: Modifier = Modifier,
    strokeRatio: Float = 0.13f
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokeWidth = minOf(w, h) * strokeRatio
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val mutedTint = tint.copy(alpha = 0.30f)

        when (maneuver) {
            ManeuverType.STRAIGHT, ManeuverType.UNKNOWN -> {
                drawArrowSegment(
                    start = Offset(w * 0.50f, h * 0.84f),
                    end = Offset(w * 0.50f, h * 0.18f),
                    color = tint,
                    stroke = stroke,
                    headSize = minOf(w, h) * 0.24f
                )
            }

            ManeuverType.LEFT -> {
                val path = Path().apply {
                    moveTo(w * 0.68f, h * 0.84f)
                    lineTo(w * 0.68f, h * 0.42f)
                    quadraticTo(w * 0.68f, h * 0.28f, w * 0.52f, h * 0.28f)
                    lineTo(w * 0.22f, h * 0.28f)
                }
                drawPath(path = path, color = tint, style = stroke)
                drawArrowHead(
                    tip = Offset(w * 0.20f, h * 0.28f),
                    angleRad = Math.PI.toFloat(),
                    color = tint,
                    stroke = stroke,
                    headSize = minOf(w, h) * 0.22f
                )
            }

            ManeuverType.RIGHT -> {
                val path = Path().apply {
                    moveTo(w * 0.32f, h * 0.84f)
                    lineTo(w * 0.32f, h * 0.42f)
                    quadraticTo(w * 0.32f, h * 0.28f, w * 0.48f, h * 0.28f)
                    lineTo(w * 0.78f, h * 0.28f)
                }
                drawPath(path = path, color = tint, style = stroke)
                drawArrowHead(
                    tip = Offset(w * 0.80f, h * 0.28f),
                    angleRad = 0f,
                    color = tint,
                    stroke = stroke,
                    headSize = minOf(w, h) * 0.22f
                )
            }

            ManeuverType.SLIGHT_LEFT, ManeuverType.EXIT_LEFT -> {
                // Faded straight mainline branch for immediate fork recognition
                drawLine(
                    color = mutedTint,
                    start = Offset(w * 0.60f, h * 0.56f),
                    end = Offset(w * 0.60f, h * 0.18f),
                    strokeWidth = strokeWidth * 0.8f,
                    cap = StrokeCap.Round
                )
                val path = Path().apply {
                    moveTo(w * 0.60f, h * 0.84f)
                    lineTo(w * 0.60f, h * 0.54f)
                    lineTo(w * 0.26f, h * 0.22f)
                }
                drawPath(path = path, color = tint, style = stroke)
                val angle = atan2(h * 0.22f - h * 0.54f, w * 0.26f - w * 0.60f)
                drawArrowHead(
                    tip = Offset(w * 0.25f, h * 0.21f),
                    angleRad = angle,
                    color = tint,
                    stroke = stroke,
                    headSize = minOf(w, h) * 0.22f
                )
            }

            ManeuverType.SLIGHT_RIGHT, ManeuverType.EXIT_RIGHT -> {
                drawLine(
                    color = mutedTint,
                    start = Offset(w * 0.40f, h * 0.56f),
                    end = Offset(w * 0.40f, h * 0.18f),
                    strokeWidth = strokeWidth * 0.8f,
                    cap = StrokeCap.Round
                )
                val path = Path().apply {
                    moveTo(w * 0.40f, h * 0.84f)
                    lineTo(w * 0.40f, h * 0.54f)
                    lineTo(w * 0.74f, h * 0.22f)
                }
                drawPath(path = path, color = tint, style = stroke)
                val angle = atan2(h * 0.22f - h * 0.54f, w * 0.74f - w * 0.40f)
                drawArrowHead(
                    tip = Offset(w * 0.75f, h * 0.21f),
                    angleRad = angle,
                    color = tint,
                    stroke = stroke,
                    headSize = minOf(w, h) * 0.22f
                )
            }

            ManeuverType.MERGE_LEFT -> {
                drawLine(
                    color = mutedTint,
                    start = Offset(w * 0.36f, h * 0.84f),
                    end = Offset(w * 0.36f, h * 0.48f),
                    strokeWidth = strokeWidth * 0.8f,
                    cap = StrokeCap.Round
                )
                val path = Path().apply {
                    moveTo(w * 0.72f, h * 0.84f)
                    quadraticTo(w * 0.68f, h * 0.56f, w * 0.42f, h * 0.42f)
                    lineTo(w * 0.42f, h * 0.20f)
                }
                drawPath(path = path, color = tint, style = stroke)
                drawArrowHead(
                    tip = Offset(w * 0.42f, h * 0.18f),
                    angleRad = (-Math.PI / 2.0).toFloat(),
                    color = tint,
                    stroke = stroke,
                    headSize = minOf(w, h) * 0.22f
                )
            }

            ManeuverType.MERGE_RIGHT -> {
                drawLine(
                    color = mutedTint,
                    start = Offset(w * 0.64f, h * 0.84f),
                    end = Offset(w * 0.64f, h * 0.48f),
                    strokeWidth = strokeWidth * 0.8f,
                    cap = StrokeCap.Round
                )
                val path = Path().apply {
                    moveTo(w * 0.28f, h * 0.84f)
                    quadraticTo(w * 0.32f, h * 0.56f, w * 0.58f, h * 0.42f)
                    lineTo(w * 0.58f, h * 0.20f)
                }
                drawPath(path = path, color = tint, style = stroke)
                drawArrowHead(
                    tip = Offset(w * 0.58f, h * 0.18f),
                    angleRad = (-Math.PI / 2.0).toFloat(),
                    color = tint,
                    stroke = stroke,
                    headSize = minOf(w, h) * 0.22f
                )
            }

            ManeuverType.U_TURN -> {
                val path = Path().apply {
                    moveTo(w * 0.72f, h * 0.84f)
                    lineTo(w * 0.72f, h * 0.38f)
                    quadraticTo(w * 0.72f, h * 0.18f, w * 0.50f, h * 0.18f)
                    quadraticTo(w * 0.28f, h * 0.18f, w * 0.28f, h * 0.38f)
                    lineTo(w * 0.28f, h * 0.74f)
                }
                drawPath(path = path, color = tint, style = stroke)
                drawArrowHead(
                    tip = Offset(w * 0.28f, h * 0.76f),
                    angleRad = (Math.PI / 2.0).toFloat(),
                    color = tint,
                    stroke = stroke,
                    headSize = minOf(w, h) * 0.22f
                )
            }
        }
    }
}

private fun DrawScope.drawArrowSegment(
    start: Offset,
    end: Offset,
    color: Color,
    stroke: Stroke,
    headSize: Float
) {
    drawLine(
        color = color,
        start = start,
        end = end,
        strokeWidth = stroke.width,
        cap = StrokeCap.Round
    )
    val angle = atan2(end.y - start.y, end.x - start.x)
    drawArrowHead(tip = end, angleRad = angle, color = color, stroke = stroke, headSize = headSize)
}

private fun DrawScope.drawArrowHead(
    tip: Offset,
    angleRad: Float,
    color: Color,
    stroke: Stroke,
    headSize: Float
) {
    val spread = Math.toRadians(38.0).toFloat()
    val leftWing = Offset(
        x = tip.x - headSize * cos(angleRad - spread),
        y = tip.y - headSize * sin(angleRad - spread)
    )
    val rightWing = Offset(
        x = tip.x - headSize * cos(angleRad + spread),
        y = tip.y - headSize * sin(angleRad + spread)
    )
    val headPath = Path().apply {
        moveTo(leftWing.x, leftWing.y)
        lineTo(tip.x, tip.y)
        lineTo(rightWing.x, rightWing.y)
    }
    drawPath(path = headPath, color = color, style = stroke)
}
