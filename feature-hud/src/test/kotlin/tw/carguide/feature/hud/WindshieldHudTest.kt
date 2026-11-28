package tw.carguide.feature.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.carguide.core.model.DisplayMode
import tw.carguide.core.model.DistanceUrgencyTier
import tw.carguide.core.model.GuidanceEvent
import tw.carguide.core.model.LaneSlot
import tw.carguide.core.model.ManeuverType
import tw.carguide.core.model.NavigationUiState
import tw.carguide.core.model.RoadElevationIntent
import kotlin.math.abs

class WindshieldHudTest {

    @Test
    fun `burn-in shift policy cycles deterministically within 4 to 8 dp every 60 seconds`() {
        assertEquals(60_000L, HudBurnInShiftPolicy.SHIFT_INTERVAL_MS)
        assertTrue(HudBurnInShiftPolicy.stepCount() >= 4)

        val origin = HudBurnInShiftPolicy.offsetForStep(0)
        val wrapped = HudBurnInShiftPolicy.offsetForStep(HudBurnInShiftPolicy.stepCount())
        assertEquals(origin, wrapped)

        for (step in 1 until HudBurnInShiftPolicy.stepCount()) {
            val offset = HudBurnInShiftPolicy.offsetForStep(step)
            val maxAxis = maxOf(abs(offset.xDp), abs(offset.yDp))
            assertTrue("Expected max axis shift in [4, 8] dp, got $maxAxis", maxAxis in 4f..8f)
        }
    }

    @Test
    fun `HUD snapshot enforces Strict Fallback when lanes, speed limit, and elevation are missing`() {
        val event = GuidanceEvent(
            timestampMs = 1_000L,
            maneuver = ManeuverType.RIGHT,
            distanceMeters = 120,
            targetRoadName = "大墩路",
            elevationIntent = RoadElevationIntent.UNKNOWN,
            lanes = null,
            osmSpeedLimitKmh = null,
            currentSpeedKmh = 32
        )
        val state = NavigationUiState(
            isNavigating = true,
            displayMode = DisplayMode.EXPANDED_OVERLAY,
            activeEvent = event
        )

        val snapshot = HudDisplaySnapshot.from(state)
        assertTrue(snapshot.isActive)
        assertEquals("120", snapshot.distanceNumber)
        assertEquals("m", snapshot.distanceUnit)
        assertEquals(DistanceUrgencyTier.PREPARE, snapshot.urgencyTier)
        assertNull(snapshot.lanes)
        assertNull(snapshot.osmSpeedLimitKmh)
        assertNull(snapshot.elevationBadgeText)
    }

    @Test
    fun `HUD snapshot preserves elevated badge, active lanes, and chained maneuver when available`() {
        val lanes = listOf(
            LaneSlot(0, setOf(ManeuverType.STRAIGHT), false),
            LaneSlot(1, setOf(ManeuverType.EXIT_RIGHT), true)
        )
        val event = GuidanceEvent(
            timestampMs = 2_000L,
            maneuver = ManeuverType.EXIT_RIGHT,
            chainedManeuver = ManeuverType.SLIGHT_LEFT,
            distanceMeters = 80,
            targetRoadName = "國道1號南下",
            elevationIntent = RoadElevationIntent.ELEVATED_RAMP,
            lanes = lanes,
            osmSpeedLimitKmh = 80,
            currentSpeedKmh = 72
        )
        val state = NavigationUiState(
            isNavigating = true,
            displayMode = DisplayMode.EXPANDED_OVERLAY,
            activeEvent = event
        )

        val snapshot = HudDisplaySnapshot.from(state)
        assertTrue(snapshot.isActive)
        assertEquals(DistanceUrgencyTier.IMMINENT, snapshot.urgencyTier)
        assertEquals("上高架 / 匝道", snapshot.elevationBadgeText)
        assertEquals(80, snapshot.osmSpeedLimitKmh)
        assertEquals(ManeuverType.SLIGHT_LEFT, snapshot.nextManeuver)
        assertEquals(2, snapshot.lanes?.size)

        val idle = HudDisplaySnapshot.from(NavigationUiState(isNavigating = false))
        assertFalse(idle.isActive)
    }
}
