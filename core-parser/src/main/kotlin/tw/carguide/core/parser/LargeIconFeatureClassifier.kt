package tw.carguide.core.parser

import android.graphics.Bitmap
import android.graphics.Color
import tw.carguide.core.model.ManeuverType
import kotlin.math.abs

/**
 * Lightweight geometric feature classifier for Google Maps notification `LARGE_ICON` turn glyphs.
 *
 * Google Maps frequently omits explicit direction words in notification text (e.g. title="350 公尺",
 * text="公益路二段") and communicates the turn solely via `LARGE_ICON`.
 *
 * Core classification operates on a pure `BooleanArray` foreground mask so it is 100% JVM unit-testable
 * without Android graphics stubs.
 */
object LargeIconFeatureClassifier {

    private const val SAMPLE_SIZE = 32
    private const val MIN_FOREGROUND_RATIO = 0.02f
    private const val MAX_FOREGROUND_RATIO = 0.65f

    /**
     * Extracts a 32x32 binary foreground mask from an Android [Bitmap] and classifies its turn direction.
     */
    fun classify(bitmap: Bitmap?): ManeuverType {
        if (bitmap == null || bitmap.width < 8 || bitmap.height < 8) {
            return ManeuverType.UNKNOWN
        }
        val scaled = if (bitmap.width == SAMPLE_SIZE && bitmap.height == SAMPLE_SIZE) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, SAMPLE_SIZE, SAMPLE_SIZE, true)
        }
        val mask = BooleanArray(SAMPLE_SIZE * SAMPLE_SIZE)
        for (y in 0 until SAMPLE_SIZE) {
            for (x in 0 until SAMPLE_SIZE) {
                val px = scaled.getPixel(x, y)
                val alpha = Color.alpha(px)
                val luminance = (Color.red(px) * 299 + Color.green(px) * 587 + Color.blue(px) * 114) / 1000
                // Google Maps turn glyphs are bright white/light-gray strokes over transparent or dark green/teal background.
                mask[y * SAMPLE_SIZE + x] = alpha >= 140 && luminance >= 195
            }
        }
        if (scaled !== bitmap) {
            scaled.recycle()
        }
        return classifyMask(mask, SAMPLE_SIZE, SAMPLE_SIZE)
    }

    /**
     * Pure JVM classifier operating on a binary foreground mask (`true` = arrow stroke pixel).
     */
    fun classifyMask(mask: BooleanArray, width: Int, height: Int): ManeuverType {
        if (width < 8 || height < 8 || mask.size < width * height) {
            return ManeuverType.UNKNOWN
        }

        var minX = width
        var maxX = -1
        var minY = height
        var maxY = -1
        var fgCount = 0

        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                if (mask[rowOffset + x]) {
                    fgCount++
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }

        val totalPixels = (width * height).toFloat()
        val ratio = fgCount / totalPixels
        if (ratio < MIN_FOREGROUND_RATIO || ratio > MAX_FOREGROUND_RATIO) {
            return ManeuverType.UNKNOWN
        }

        val boxW = (maxX - minX + 1).coerceAtLeast(1)
        val boxH = (maxY - minY + 1).coerceAtLeast(1)

        // Compute normalized X center-of-mass across top (0..38%), middle (38..68%), bottom (68..100%)
        // within the glyph's bounding box.
        var topSumX = 0.0
        var topCount = 0
        var bottomSumX = 0.0
        var bottomCount = 0

        // Also detect two separated vertical legs in the lower half (signature of U-turn glyph).
        val lowerColHits = IntArray(boxW)
        var upperCenterBridgeHits = 0
        var topExtremeLeftHits = 0
        var topExtremeRightHits = 0

        for (y in minY..maxY) {
            val normY = (y - minY).toFloat() / boxH.toFloat()
            val rowOffset = y * width
            for (x in minX..maxX) {
                if (!mask[rowOffset + x]) continue
                val relX = x - minX
                val normX = relX.toFloat() / (boxW - 1).coerceAtLeast(1).toFloat()

                if (normY <= 0.40f) {
                    topSumX += normX
                    topCount++
                    if (normX in 0.30f..0.70f) upperCenterBridgeHits++
                    if (normX <= 0.25f) topExtremeLeftHits++
                    if (normX >= 0.75f) topExtremeRightHits++
                }
                if (normY >= 0.55f) {
                    lowerColHits[relX]++
                }
                if (normY >= 0.65f) {
                    bottomSumX += normX
                    bottomCount++
                }
            }
        }

        if (topCount == 0 || bottomCount == 0) {
            return ManeuverType.UNKNOWN
        }

        if (hasTwoSeparatedVerticalStems(lowerColHits, boxW) && upperCenterBridgeHits >= 2) {
            return ManeuverType.U_TURN
        }

        val topMeanX = (topSumX / topCount).toFloat()
        val bottomMeanX = (bottomSumX / bottomCount).toFloat()
        val deltaX = topMeanX - bottomMeanX
        val aspectRatio = boxW.toFloat() / boxH.toFloat()

        return when {
            // 90-degree turn: wide horizontal arm (aspectRatio >= 0.55) + strong lateral shift
            deltaX <= -0.25f && aspectRatio >= 0.55f && topExtremeLeftHits > 0 -> ManeuverType.LEFT
            deltaX >= 0.25f && aspectRatio >= 0.55f && topExtremeRightHits > 0 -> ManeuverType.RIGHT
            // Slight turn: slender diagonal fork or moderate lateral shift
            deltaX <= -0.07f -> ManeuverType.SLIGHT_LEFT
            deltaX >= 0.07f -> ManeuverType.SLIGHT_RIGHT
            // Straight arrow: vertically aligned top & bottom mass with reasonable aspect ratio
            abs(deltaX) < 0.07f && aspectRatio <= 1.25f -> ManeuverType.STRAIGHT
            else -> ManeuverType.UNKNOWN
        }
    }

    private fun hasTwoSeparatedVerticalStems(lowerColHits: IntArray, boxW: Int): Boolean {
        if (boxW < 6) return false
        val leftEnd = (boxW * 0.38f).toInt().coerceAtLeast(1)
        val rightStart = (boxW * 0.62f).toInt().coerceAtMost(boxW - 1)
        if (leftEnd >= rightStart) return false

        val leftMax = (0 until leftEnd).maxOfOrNull { lowerColHits[it] } ?: 0
        val rightMax = (rightStart until boxW).maxOfOrNull { lowerColHits[it] } ?: 0
        val centerMin = (leftEnd until rightStart).minOfOrNull { lowerColHits[it] } ?: 0

        return leftMax >= 2 && rightMax >= 2 && centerMin == 0
    }
}
