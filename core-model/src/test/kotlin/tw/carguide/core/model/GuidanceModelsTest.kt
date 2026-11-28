package tw.carguide.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuidanceModelsTest {

    @Test
    fun `distance urgency tiers match 300m and 100m boundaries`() {
        assertEquals(DistanceUrgencyTier.CALM, DistanceUrgencyTier.fromDistanceMeters(450))
        assertEquals(DistanceUrgencyTier.CALM, DistanceUrgencyTier.fromDistanceMeters(301))
        assertEquals(DistanceUrgencyTier.PREPARE, DistanceUrgencyTier.fromDistanceMeters(300))
        assertEquals(DistanceUrgencyTier.PREPARE, DistanceUrgencyTier.fromDistanceMeters(100))
        assertEquals(DistanceUrgencyTier.IMMINENT, DistanceUrgencyTier.fromDistanceMeters(99))
        assertEquals(DistanceUrgencyTier.IMMINENT, DistanceUrgencyTier.fromDistanceMeters(25))
    }

    @Test
    fun `formattedDistance formats meters and kilometers cleanly`() {
        val near = GuidanceEvent(
            timestampMs = 1L,
            targetRoadName = "公益路",
            distanceMeters = 280,
            maneuver = ManeuverType.LEFT,
            elevationIntent = RoadElevationIntent.UNKNOWN
        )
        assertEquals("280" to "m", near.formattedDistance())

        val far = near.copy(distanceMeters = 1250, roadClassIsExpressway = true)
        assertEquals("1.3" to "km", far.formattedDistance())
        assertTrue(near.distanceProgressRatio() in 0.14f..1.0f)
    }
}
