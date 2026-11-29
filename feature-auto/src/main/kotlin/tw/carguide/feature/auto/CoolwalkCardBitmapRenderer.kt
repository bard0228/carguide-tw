package tw.carguide.feature.auto

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import tw.carguide.core.model.DistanceUrgencyTier
import tw.carguide.core.model.GuidanceEvent
import tw.carguide.core.model.LaneSlot
import tw.carguide.core.model.ManeuverType
import tw.carguide.core.model.RoadElevationIntent
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure JVM layout geometry descriptor for the 512x512 Coolwalk card.
 * Tested in unit tests to guarantee zero overflow across 2..5 lanes and Strict Fallback hiding.
 */
data class CoolwalkCardLayoutSpec(
    val canvasSize: Int,
    val showElevationBanner: Boolean,
    val showSpeedLimitBadge: Boolean,
    val laneBoxes: List<LaneBoxSpec>
) {
    data class LaneBoxSpec(
        val index: Int,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val isRecommended: Boolean
    )

    companion object {
        const val CARD_SIZE_PX = 512

        fun compute(event: GuidanceEvent, sizePx: Int = CARD_SIZE_PX): CoolwalkCardLayoutSpec {
            val s = sizePx.toFloat()
            val showElevation = event.elevationIntent != RoadElevationIntent.UNKNOWN
            val showSpeedLimit = event.osmSpeedLimitKmh != null

            val lanes = event.lanes?.takeIf { it.isNotEmpty() }
            val boxes = if (lanes == null) {
                emptyList()
            } else {
                val count = lanes.size.coerceAtMost(6)
                val padX = s * 0.06f
                val gap = s * 0.025f
                val availableW = s - (padX * 2f) - (gap * (count - 1).coerceAtLeast(0))
                val cellW = (availableW / count).coerceAtLeast(16f)
                val top = s * 0.72f
                val bottom = s * 0.93f
                lanes.take(count).mapIndexed { i, slot ->
                    val left = padX + i * (cellW + gap)
                    LaneBoxSpec(
                        index = slot.index,
                        left = left,
                        top = top,
                        right = left + cellW,
                        bottom = bottom,
                        isRecommended = slot.isRecommended
                    )
                }
            }

            return CoolwalkCardLayoutSpec(
                canvasSize = sizePx,
                showElevationBanner = showElevation,
                showSpeedLimitBadge = showSpeedLimit,
                laneBoxes = boxes
            )
        }
    }
}

/**
 * Renders a 512x512 pure-black, ultra-high-contrast flat vector Coolwalk card Bitmap
 * written to `METADATA_KEY_ALBUM_ART` (0.5-second glance readability, zero decorative noise).
 */
object CoolwalkCardBitmapRenderer {

    fun render(event: GuidanceEvent, sizePx: Int = CoolwalkCardLayoutSpec.CARD_SIZE_PX): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val spec = CoolwalkCardLayoutSpec.compute(event, sizePx)
        val s = sizePx.toFloat()

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            color = Color.WHITE
        }

        // 1. Pure black high-contrast background
        canvas.drawColor(Color.BLACK)

        val urgencyColor = when (event.urgencyTier) {
            DistanceUrgencyTier.CALM -> Color.parseColor("#38BDF8")
            DistanceUrgencyTier.PREPARE -> Color.parseColor("#FBBF24")
            DistanceUrgencyTier.IMMINENT -> Color.parseColor("#F87171")
        }

        // 2. Top Elevation Split Color Block (strictly hidden when UNKNOWN)
        if (spec.showElevationBanner) {
            val (bannerBg, bannerText) = when (event.elevationIntent) {
                RoadElevationIntent.ELEVATED_RAMP -> Color.parseColor("#059669") to "上高架 / 匝道"
                RoadElevationIntent.EXIT_TO_SURFACE -> Color.parseColor("#D97706") to "下平面 / 匝道"
                RoadElevationIntent.SURFACE_ROAD -> Color.parseColor("#D97706") to "走平面 / 橋下"
                RoadElevationIntent.STAY_ELEVATED -> Color.parseColor("#2563EB") to "維持高架主線"
                RoadElevationIntent.UNKNOWN -> Color.TRANSPARENT to ""
            }
            fillPaint.color = bannerBg
            val bannerRight = if (spec.showSpeedLimitBadge) s * 0.76f else s * 0.94f
            canvas.drawRoundRect(
                RectF(s * 0.06f, s * 0.05f, bannerRight, s * 0.19f),
                s * 0.03f,
                s * 0.03f,
                fillPaint
            )
            textPaint.color = Color.WHITE
            textPaint.textSize = s * 0.068f
            textPaint.textAlign = Paint.Align.CENTER
            val bannerCenterX = (s * 0.06f + bannerRight) * 0.5f
            canvas.drawText(bannerText, bannerCenterX, s * 0.145f, textPaint)
        }

        // 3. Top-right pure OSM Speed Limit circle (strictly hidden when null)
        event.osmSpeedLimitKmh?.let { limit ->
            val cx = s * 0.87f
            val cy = s * 0.12f
            val radius = s * 0.072f
            fillPaint.color = Color.WHITE
            canvas.drawCircle(cx, cy, radius, fillPaint)
            strokePaint.color = Color.parseColor("#DC2626")
            strokePaint.strokeWidth = s * 0.016f
            canvas.drawCircle(cx, cy, radius - strokePaint.strokeWidth * 0.5f, strokePaint)
            textPaint.color = Color.parseColor("#0F172A")
            textPaint.textSize = s * 0.062f
            textPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(limit.toString(), cx, cy + s * 0.022f, textPaint)
        }

        // 4. Center Hero Area: oversized bold vector maneuver arrow + huge distance
        val heroCenterY = if (spec.laneBoxes.isNotEmpty()) s * 0.44f else s * 0.50f
        drawVectorArrow(
            canvas = canvas,
            maneuver = event.maneuver,
            bounds = RectF(s * 0.08f, heroCenterY - s * 0.16f, s * 0.40f, heroCenterY + s * 0.16f),
            color = urgencyColor,
            strokePaint = strokePaint
        )

        val (distNum, distUnit) = event.formattedDistance()
        textPaint.textAlign = Paint.Align.LEFT
        if (event.distanceMeters > 0) {
            textPaint.color = if (event.urgencyTier == DistanceUrgencyTier.IMMINENT) urgencyColor else Color.WHITE
            textPaint.textSize = s * 0.165f
            canvas.drawText("$distNum$distUnit", s * 0.43f, heroCenterY + s * 0.02f, textPaint)
        }

        val roadName = event.targetRoadName.ifBlank { "前方路口" }.take(8)
        textPaint.color = Color.parseColor("#CBD5E1")
        textPaint.textSize = s * 0.064f
        canvas.drawText(roadName, s * 0.43f, heroCenterY + s * 0.125f, textPaint)

        // 5. Bottom Pure Lane Arrow Strip (strictly hidden when event.lanes == null)
        if (spec.laneBoxes.isNotEmpty() && event.lanes != null) {
            val lanes = event.lanes!!
            for (box in spec.laneBoxes) {
                val slot = lanes.getOrNull(box.index) ?: continue
                val rect = RectF(box.left, box.top, box.right, box.bottom)
                fillPaint.color = if (box.isRecommended) {
                    Color.parseColor("#0EA5E9")
                } else {
                    Color.parseColor("#1E293B")
                }
                canvas.drawRoundRect(rect, s * 0.024f, s * 0.024f, fillPaint)

                val primaryDir = slot.allowedDirections.firstOrNull { it != ManeuverType.UNKNOWN }
                    ?: ManeuverType.STRAIGHT
                val inset = (box.right - box.left) * 0.18f
                val arrowRect = RectF(
                    box.left + inset,
                    box.top + (box.bottom - box.top) * 0.16f,
                    box.right - inset,
                    box.bottom - (box.bottom - box.top) * 0.16f
                )
                drawVectorArrow(
                    canvas = canvas,
                    maneuver = primaryDir,
                    bounds = arrowRect,
                    color = if (box.isRecommended) Color.WHITE else Color.parseColor("#64748B"),
                    strokePaint = strokePaint
                )
            }
        }

        return bitmap
    }

    private fun drawVectorArrow(
        canvas: Canvas,
        maneuver: ManeuverType,
        bounds: RectF,
        color: Int,
        strokePaint: Paint
    ) {
        val w = bounds.width()
        val h = bounds.height()
        val l = bounds.left
        val t = bounds.top
        val strokeW = minOf(w, h) * 0.14f
        val headSize = minOf(w, h) * 0.24f

        strokePaint.color = color
        strokePaint.strokeWidth = strokeW

        val path = Path()
        var tipX = l + w * 0.50f
        var tipY = t + h * 0.16f
        var angleRad = (-Math.PI / 2.0).toFloat()

        when (maneuver) {
            ManeuverType.STRAIGHT, ManeuverType.UNKNOWN -> {
                path.moveTo(l + w * 0.50f, t + h * 0.86f)
                path.lineTo(tipX, tipY)
            }

            ManeuverType.LEFT -> {
                tipX = l + w * 0.18f
                tipY = t + h * 0.28f
                angleRad = Math.PI.toFloat()
                path.moveTo(l + w * 0.70f, t + h * 0.86f)
                path.lineTo(l + w * 0.70f, t + h * 0.28f)
                path.lineTo(tipX, tipY)
            }

            ManeuverType.RIGHT -> {
                tipX = l + w * 0.82f
                tipY = t + h * 0.28f
                angleRad = 0f
                path.moveTo(l + w * 0.30f, t + h * 0.86f)
                path.lineTo(l + w * 0.30f, t + h * 0.28f)
                path.lineTo(tipX, tipY)
            }

            ManeuverType.SLIGHT_LEFT, ManeuverType.EXIT_LEFT, ManeuverType.MERGE_LEFT -> {
                tipX = l + w * 0.24f
                tipY = t + h * 0.20f
                val midX = l + w * 0.62f
                val midY = t + h * 0.54f
                angleRad = atan2(tipY - midY, tipX - midX)
                path.moveTo(midX, t + h * 0.86f)
                path.lineTo(midX, midY)
                path.lineTo(tipX, tipY)
            }

            ManeuverType.SLIGHT_RIGHT, ManeuverType.EXIT_RIGHT, ManeuverType.MERGE_RIGHT -> {
                tipX = l + w * 0.76f
                tipY = t + h * 0.20f
                val midX = l + w * 0.38f
                val midY = t + h * 0.54f
                angleRad = atan2(tipY - midY, tipX - midX)
                path.moveTo(midX, t + h * 0.86f)
                path.lineTo(midX, midY)
                path.lineTo(tipX, tipY)
            }

            ManeuverType.U_TURN -> {
                tipX = l + w * 0.28f
                tipY = t + h * 0.76f
                angleRad = (Math.PI / 2.0).toFloat()
                path.moveTo(l + w * 0.72f, t + h * 0.86f)
                path.lineTo(l + w * 0.72f, t + h * 0.34f)
                path.quadTo(l + w * 0.72f, t + h * 0.16f, l + w * 0.50f, t + h * 0.16f)
                path.quadTo(l + w * 0.28f, t + h * 0.16f, l + w * 0.28f, t + h * 0.34f)
                path.lineTo(tipX, tipY)
            }
        }

        canvas.drawPath(path, strokePaint)

        val spread = Math.toRadians(36.0).toFloat()
        val headPath = Path().apply {
            moveTo(tipX - headSize * cos(angleRad - spread), tipY - headSize * sin(angleRad - spread))
            lineTo(tipX, tipY)
            lineTo(tipX - headSize * cos(angleRad + spread), tipY - headSize * sin(angleRad + spread))
        }
        canvas.drawPath(headPath, strokePaint)
    }
}
