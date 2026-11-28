package tw.carguide.feature.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.carguide.core.model.GuidanceEvent
import tw.carguide.core.model.LaneSlot
import tw.carguide.core.model.ManeuverType
import tw.carguide.core.model.RoadElevationIntent

class TtsAnnouncementPlannerTest {

    @Test
    fun `expressway announces once at 1000m FAR and once at 400m NEAR with deduplication`() {
        val planner = TtsAnnouncementPlanner()
        val base = GuidanceEvent(
            timestampMs = 1_000L,
            targetRoadName = "國道1號南下",
            distanceMeters = 1500,
            maneuver = ManeuverType.EXIT_RIGHT,
            elevationIntent = RoadElevationIntent.ELEVATED_RAMP,
            lanes = listOf(
                LaneSlot(0, setOf(ManeuverType.STRAIGHT), false),
                LaneSlot(1, setOf(ManeuverType.STRAIGHT), false),
                LaneSlot(2, setOf(ManeuverType.EXIT_RIGHT), true)
            ),
            isHotfixMatched = true,
            roadClassIsExpressway = true,
            ttsOverride = "前方一公里準備靠最右側車道，切入國道一號南下匝道"
        )

        // 1500m -> outside announcement threshold
        assertNull(planner.plan(base))

        // 1000m -> FAR stage uses Hotfix ttsOverride verbatim
        val far = planner.plan(base.copy(distanceMeters = 1000))
        assertNotNull(far)
        assertEquals(TtsAnnouncementPlanner.AnnouncementStage.FAR, far!!.stage)
        assertTrue(far.isHotfixOverride)
        assertEquals("前方一公里準備靠最右側車道，切入國道一號南下匝道", far.text)

        // 850m same junction -> deduplicated (no spam)
        assertNull(planner.plan(base.copy(distanceMeters = 850)))

        // 400m -> NEAR stage concise confirmation with rightmost lane + elevated ramp
        val near = planner.plan(base.copy(distanceMeters = 400))
        assertNotNull(near)
        assertEquals(TtsAnnouncementPlanner.AnnouncementStage.NEAR, near!!.stage)
        assertTrue(near.text.contains("最右側車道"))
        assertTrue(near.text.contains("高架匝道"))

        // 250m same junction NEAR -> deduplicated
        assertNull(planner.plan(base.copy(distanceMeters = 250)))
    }

    @Test
    fun `urban road triggers at 350m FAR and 100m NEAR and includes concrete lane number`() {
        val planner = TtsAnnouncementPlanner()
        val urban = GuidanceEvent(
            timestampMs = 2_000L,
            targetRoadName = "環中路一段",
            distanceMeters = 500,
            maneuver = ManeuverType.LEFT,
            elevationIntent = RoadElevationIntent.UNKNOWN,
            lanes = listOf(
                LaneSlot(0, setOf(ManeuverType.LEFT), true),
                LaneSlot(1, setOf(ManeuverType.STRAIGHT), false),
                LaneSlot(2, setOf(ManeuverType.STRAIGHT), false),
                LaneSlot(3, setOf(ManeuverType.RIGHT), false)
            ),
            roadClassIsExpressway = false
        )

        // 500m -> outside 350m urban window
        assertNull(planner.plan(urban))

        // 350m -> FAR stage announces leftmost lane + left turn
        val far = planner.plan(urban.copy(distanceMeters = 350))
        assertNotNull(far)
        assertEquals(TtsAnnouncementPlanner.AnnouncementStage.FAR, far!!.stage)
        assertTrue(far.text.contains("最左側車道"))
        assertTrue(far.text.contains("左轉"))
        assertTrue(far.text.contains("環中路一段"))

        // 100m -> NEAR stage
        val near = planner.plan(urban.copy(distanceMeters = 100))
        assertNotNull(near)
        assertEquals(TtsAnnouncementPlanner.AnnouncementStage.NEAR, near!!.stage)
    }

    @Test
    fun `Strict Fallback omits lane numbers when lanes is null`() {
        val planner = TtsAnnouncementPlanner()
        val fallbackEvent = GuidanceEvent(
            timestampMs = 3_000L,
            targetRoadName = "市民大道四段",
            distanceMeters = 280,
            maneuver = ManeuverType.SLIGHT_RIGHT,
            elevationIntent = RoadElevationIntent.SURFACE_ROAD,
            lanes = null,
            roadClassIsExpressway = false
        )

        val announced = planner.plan(fallbackEvent)
        assertNotNull(announced)
        assertFalse(announced!!.text.contains("車道"))
        assertTrue(announced.text.contains("橋下平面道路"))
        assertTrue(announced.text.contains("切勿上高架"))
    }

    @Test
    fun `advancing to a new junction resets deduplication cleanly`() {
        val planner = TtsAnnouncementPlanner()
        val first = GuidanceEvent(
            timestampMs = 1_000L,
            targetRoadName = "公益路二段",
            distanceMeters = 300,
            maneuver = ManeuverType.LEFT,
            elevationIntent = RoadElevationIntent.UNKNOWN
        )
        assertNotNull(planner.plan(first))
        assertNull(planner.plan(first.copy(distanceMeters = 250)))

        val second = first.copy(targetRoadName = "文心路一段", maneuver = ManeuverType.RIGHT, distanceMeters = 300)
        assertNotNull(planner.plan(second))
    }

    @Test
    fun `right-side multi-lane guidance speaks from right edge (右起第1、2車道)`() {
        val planner = TtsAnnouncementPlanner()
        val civicSurface = GuidanceEvent(
            timestampMs = 4_000L,
            targetRoadName = "市民大道四段",
            distanceMeters = 280,
            maneuver = ManeuverType.SLIGHT_RIGHT,
            elevationIntent = RoadElevationIntent.SURFACE_ROAD,
            lanes = listOf(
                LaneSlot(0, setOf(ManeuverType.STRAIGHT), false),
                LaneSlot(1, setOf(ManeuverType.STRAIGHT), false),
                LaneSlot(2, setOf(ManeuverType.SLIGHT_RIGHT), true),
                LaneSlot(3, setOf(ManeuverType.SLIGHT_RIGHT), true)
            ),
            roadClassIsExpressway = false
        )

        val announced = planner.plan(civicSurface)
        assertNotNull(announced)
        assertTrue(announced!!.text.contains("右起第1、2車道"))
        assertFalse(announced.text.contains("左起"))
    }
}
