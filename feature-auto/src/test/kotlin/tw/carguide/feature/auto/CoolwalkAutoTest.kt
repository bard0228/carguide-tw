package tw.carguide.feature.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.carguide.core.model.DisplayMode
import tw.carguide.core.model.GuidanceEvent
import tw.carguide.core.model.LaneSlot
import tw.carguide.core.model.ManeuverType
import tw.carguide.core.model.NavigationUiState
import tw.carguide.core.model.RoadElevationIntent

class CoolwalkAutoTest {

    @Test
    fun `event-driven policy activates only in alert zone and releases on cruise or disabled`() {
        val expresswayCruise = GuidanceEvent(
            timestampMs = 1_000L,
            targetRoadName = "國道1號南下",
            distanceMeters = 1500,
            maneuver = ManeuverType.EXIT_RIGHT,
            elevationIntent = RoadElevationIntent.ELEVATED_RAMP,
            roadClassIsExpressway = true
        )
        val cruiseState = NavigationUiState(
            isNavigating = true,
            displayMode = DisplayMode.COLLAPSED_PILL,
            activeEvent = expresswayCruise
        )
        assertFalse(CoolwalkSessionPolicy.evaluate(cruiseState, coolwalkEnabled = true).shouldActivateSession)

        // Approaching 900m expressway -> activates Coolwalk card
        val alertState = cruiseState.copy(
            displayMode = DisplayMode.EXPANDED_OVERLAY,
            activeEvent = expresswayCruise.copy(distanceMeters = 900)
        )
        val decision = CoolwalkSessionPolicy.evaluate(alertState, coolwalkEnabled = true)
        assertTrue(decision.shouldActivateSession)
        assertTrue(decision.title.contains("900m"))
        assertTrue(decision.subtitle.contains("上高架"))

        // Toggle disabled -> releases immediately
        assertFalse(CoolwalkSessionPolicy.evaluate(alertState, coolwalkEnabled = false).shouldActivateSession)
    }

    @Test
    fun `CoolwalkCardLayoutSpec fits 2 to 5 lanes within 512x512 bounds without overflow`() {
        for (laneCount in 2..5) {
            val lanes = (0 until laneCount).map { idx ->
                LaneSlot(idx, setOf(ManeuverType.STRAIGHT), idx == laneCount - 1)
            }
            val event = GuidanceEvent(
                timestampMs = 1_000L,
                targetRoadName = "崇德路三段",
                distanceMeters = 240,
                maneuver = ManeuverType.RIGHT,
                elevationIntent = RoadElevationIntent.ELEVATED_RAMP,
                lanes = lanes,
                osmSpeedLimitKmh = 50
            )
            val spec = CoolwalkCardLayoutSpec.compute(event, 512)
            assertTrue(spec.showElevationBanner)
            assertTrue(spec.showSpeedLimitBadge)
            assertEquals(laneCount, spec.laneBoxes.size)
            for (i in spec.laneBoxes.indices) {
                val box = spec.laneBoxes[i]
                assertTrue("box left in bounds", box.left >= 0f)
                assertTrue("box right in bounds", box.right <= 512f)
                assertTrue("box top in bounds", box.top >= 0f)
                assertTrue("box bottom in bounds", box.bottom <= 512f)
                assertTrue("box width positive", box.right - box.left >= 40f)
                if (i > 0) {
                    assertTrue("boxes non-overlapping", box.left > spec.laneBoxes[i - 1].right)
                }
            }
        }
    }

    @Test
    fun `CoolwalkCardLayoutSpec enforces Strict Fallback when lanes and speedLimit are null`() {
        val fallbackEvent = GuidanceEvent(
            timestampMs = 1_000L,
            targetRoadName = "大墩路",
            distanceMeters = 120,
            maneuver = ManeuverType.RIGHT,
            elevationIntent = RoadElevationIntent.UNKNOWN,
            lanes = null,
            osmSpeedLimitKmh = null
        )
        val spec = CoolwalkCardLayoutSpec.compute(fallbackEvent, 512)
        assertFalse(spec.showElevationBanner)
        assertFalse(spec.showSpeedLimitBadge)
        assertTrue(spec.laneBoxes.isEmpty())
    }
}
