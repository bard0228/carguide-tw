package tw.carguide.core.parser

import org.junit.Assert.assertEquals
import org.junit.Test
import tw.carguide.core.model.ManeuverType

class LargeIconFeatureClassifierTest {

    private fun createMask(size: Int = 32, draw: (set: (Int, Int) -> Unit) -> Unit): BooleanArray {
        val mask = BooleanArray(size * size)
        draw { x, y ->
            if (x in 0 until size && y in 0 until size) {
                mask[y * size + x] = true
            }
        }
        return mask
    }

    private fun drawThickLine(
        set: (Int, Int) -> Unit,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        thickness: Int = 2
    ) {
        val steps = maxOf(kotlin.math.abs(x1 - x0), kotlin.math.abs(y1 - y0), 1)
        for (i in 0..steps) {
            val x = x0 + ((x1 - x0) * i) / steps
            val y = y0 + ((y1 - y0) * i) / steps
            for (dy in -thickness..thickness) {
                for (dx in -thickness..thickness) {
                    set(x + dx, y + dy)
                }
            }
        }
    }

    @Test
    fun `classifies straight arrow glyph`() {
        val mask = createMask { set ->
            // Vertical shaft at center x=16
            drawThickLine(set, 16, 6, 16, 28, thickness = 1)
            // Symmetric arrowhead at top
            drawThickLine(set, 16, 4, 11, 10, thickness = 1)
            drawThickLine(set, 16, 4, 21, 10, thickness = 1)
        }
        assertEquals(ManeuverType.STRAIGHT, LargeIconFeatureClassifier.classifyMask(mask, 32, 32))
    }

    @Test
    fun `classifies 90-degree left turn glyph`() {
        val mask = createMask { set ->
            // Vertical stem on right side x=22 going up to y=10
            drawThickLine(set, 22, 28, 22, 10, thickness = 1)
            // Horizontal bar turning left to x=6
            drawThickLine(set, 22, 10, 6, 10, thickness = 1)
            // Arrowhead pointing left
            drawThickLine(set, 6, 10, 11, 6, thickness = 1)
            drawThickLine(set, 6, 10, 11, 14, thickness = 1)
        }
        assertEquals(ManeuverType.LEFT, LargeIconFeatureClassifier.classifyMask(mask, 32, 32))
    }

    @Test
    fun `classifies 90-degree right turn glyph`() {
        val mask = createMask { set ->
            // Vertical stem on left side x=10 going up to y=10
            drawThickLine(set, 10, 28, 10, 10, thickness = 1)
            // Horizontal bar turning right to x=26
            drawThickLine(set, 10, 10, 26, 10, thickness = 1)
            // Arrowhead pointing right
            drawThickLine(set, 26, 10, 21, 6, thickness = 1)
            drawThickLine(set, 26, 10, 21, 14, thickness = 1)
        }
        assertEquals(ManeuverType.RIGHT, LargeIconFeatureClassifier.classifyMask(mask, 32, 32))
    }

    @Test
    fun `classifies slight right fork glyph`() {
        val mask = createMask { set ->
            // Vertical lower stem centered at x=14
            drawThickLine(set, 14, 28, 14, 16, thickness = 1)
            // Moderate diagonal to upper-right (18, 6)
            drawThickLine(set, 14, 16, 20, 6, thickness = 1)
        }
        assertEquals(ManeuverType.SLIGHT_RIGHT, LargeIconFeatureClassifier.classifyMask(mask, 32, 32))
    }

    @Test
    fun `classifies U-turn glyph with two separated vertical stems and top arch`() {
        val mask = createMask { set ->
            // Right upward stem
            drawThickLine(set, 23, 28, 23, 8, thickness = 1)
            // Top horizontal bridge
            drawThickLine(set, 23, 8, 9, 8, thickness = 1)
            // Left downward stem
            drawThickLine(set, 9, 8, 9, 25, thickness = 1)
        }
        assertEquals(ManeuverType.U_TURN, LargeIconFeatureClassifier.classifyMask(mask, 32, 32))
    }

    @Test
    fun `returns UNKNOWN for blank or solid filled image`() {
        val blank = BooleanArray(32 * 32) { false }
        val solid = BooleanArray(32 * 32) { true }
        assertEquals(ManeuverType.UNKNOWN, LargeIconFeatureClassifier.classifyMask(blank, 32, 32))
        assertEquals(ManeuverType.UNKNOWN, LargeIconFeatureClassifier.classifyMask(solid, 32, 32))
    }
}
