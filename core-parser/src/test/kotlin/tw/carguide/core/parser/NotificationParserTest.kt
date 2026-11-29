package tw.carguide.core.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.carguide.core.model.DistanceUrgencyTier
import tw.carguide.core.model.ManeuverType
import tw.carguide.core.model.RoadElevationIntent

class NotificationParserTest {

    @Test
    fun `parses Taiwan expressway ramp with km conversion and chained maneuver`() {
        val parsed = NotificationParser.parse(
            title = "1.2 公里",
            text = "靠右行駛出口匝道，前往國道1號南下，接著靠左行駛",
            subText = "24 分鐘 · 18.4 公里"
        )

        assertTrue(parsed.isValid)
        assertEquals(1200, parsed.distanceMeters)
        assertEquals(ManeuverType.EXIT_RIGHT, parsed.maneuver)
        assertEquals(ManeuverType.SLIGHT_LEFT, parsed.chainedManeuver)
        assertEquals(RoadElevationIntent.ELEVATED_RAMP, parsed.elevationIntent)
        assertTrue(parsed.roadClassIsExpressway)
        assertEquals("前往", parsed.roadPrefix)
        assertEquals("國道1號南下", parsed.targetRoadName)
    }

    @Test
    fun `surface negation overrides elevated keywords when staying on surface road`() {
        val parsed = NotificationParser.parse(
            title = "280 公尺",
            text = "靠右走橋下平面側車道前往市民大道四段，切勿上高架橋",
            subText = "9 分鐘 · 3.1 公里"
        )

        assertTrue(parsed.isValid)
        assertEquals(280, parsed.distanceMeters)
        assertEquals(ManeuverType.SLIGHT_RIGHT, parsed.maneuver)
        assertEquals(RoadElevationIntent.SURFACE_ROAD, parsed.elevationIntent)
        assertEquals("市民大道四段", parsed.targetRoadName)
        assertEquals(DistanceUrgencyTier.PREPARE, parsed.toMinimalGuidanceEvent().urgencyTier)
    }

    @Test
    fun `parses stay elevated mainline instruction`() {
        val parsed = NotificationParser.parse(
            title = "600 公尺",
            text = "保持高架主線繼續行駛台74線",
            subText = "15 分鐘 · 14.0 公里"
        )

        assertTrue(parsed.isValid)
        assertEquals(600, parsed.distanceMeters)
        assertEquals(RoadElevationIntent.STAY_ELEVATED, parsed.elevationIntent)
        assertTrue(parsed.roadClassIsExpressway)
    }

    @Test
    fun `parses exit ramp to surface instruction as EXIT_TO_SURFACE`() {
        val parsed = NotificationParser.parse(
            title = "350 公尺",
            text = "於 34出口下匝道，往草湖行駛",
            subText = "12 分鐘 · 8.5 公里"
        )

        assertTrue(parsed.isValid)
        assertEquals(350, parsed.distanceMeters)
        assertEquals(RoadElevationIntent.EXIT_TO_SURFACE, parsed.elevationIntent)
        assertEquals("往", parsed.roadPrefix)
        assertEquals("草湖", parsed.targetRoadName)
    }

    @Test
    fun `parses urban left turn with Strict Fallback UNKNOWN elevation intent`() {
        val parsed = NotificationParser.parse(
            title = "85 公尺",
            text = "向左轉進入公益路二段",
            subText = "5 分鐘 · 1.9 公里"
        )

        assertTrue(parsed.isValid)
        assertEquals(85, parsed.distanceMeters)
        assertEquals(ManeuverType.LEFT, parsed.maneuver)
        assertNull(parsed.chainedManeuver)
        assertEquals(RoadElevationIntent.UNKNOWN, parsed.elevationIntent)
        assertFalse(parsed.roadClassIsExpressway)
        assertEquals("進入", parsed.roadPrefix)
        assertEquals("公益路二段", parsed.targetRoadName)

        val event = parsed.toMinimalGuidanceEvent()
        assertEquals(DistanceUrgencyTier.IMMINENT, event.urgencyTier)
        assertNull(event.lanes)
        assertNull(event.osmSpeedLimitKmh)
    }

    @Test
    fun `never confuses subText total trip distance with maneuver distance`() {
        val parsed = NotificationParser.parse(
            title = "公益路二段",
            text = "左轉",
            subText = "32 分鐘 · 25.6 公里"
        )

        assertTrue(parsed.isValid)
        assertEquals(0, parsed.distanceMeters)
        assertEquals(ManeuverType.LEFT, parsed.maneuver)
        assertEquals("公益路二段", parsed.targetRoadName)
    }

    @Test
    fun `falls back to LARGE_ICON maneuver when notification text omits turn word`() {
        val parsed = NotificationParser.parse(
            title = "350 公尺",
            text = "中清路二段",
            subText = "11 分鐘 · 4.2 公里",
            iconClassifiedManeuver = ManeuverType.LEFT
        )

        assertTrue(parsed.isValid)
        assertEquals(350, parsed.distanceMeters)
        assertEquals(ManeuverType.LEFT, parsed.maneuver)
        assertEquals("中清路二段", parsed.targetRoadName)
    }

    @Test
    fun `prefers longer bigText over truncated text`() {
        val parsed = NotificationParser.parse(
            title = "450m",
            text = "靠右行駛...",
            bigText = "靠右行駛出口匝道前往快官系統交流道，接著向右轉"
        )

        assertTrue(parsed.isValid)
        assertEquals(450, parsed.distanceMeters)
        assertEquals(ManeuverType.EXIT_RIGHT, parsed.maneuver)
        assertEquals(ManeuverType.RIGHT, parsed.chainedManeuver)
        assertEquals(RoadElevationIntent.ELEVATED_RAMP, parsed.elevationIntent)
        assertTrue(parsed.roadClassIsExpressway)
        assertEquals("快官系統交流道", parsed.targetRoadName)
    }

    @Test
    fun `extracts metric distances across Taiwanese and English unit variants`() {
        assertEquals(1500, NotificationParser.extractDistanceMeters("1.5 公里後靠右"))
        assertEquals(800, NotificationParser.extractDistanceMeters("0.8 km"))
        assertEquals(350, NotificationParser.extractDistanceMeters("350 公尺"))
        assertEquals(45, NotificationParser.extractDistanceMeters("45 米"))
        assertEquals(120, NotificationParser.extractDistanceMeters("120m"))
        assertEquals(0, NotificationParser.extractDistanceMeters("無距離文字"))
    }

    @Test
    fun `rejects non-navigation Google Maps notifications cleanly`() {
        val offlineDownload = NotificationParser.parse(
            title = "下載離線地圖",
            text = "台中市地圖下載完成 (45 MB)"
        )
        assertFalse(offlineDownload.isValid)

        val empty = NotificationParser.parse(title = "", text = "   ")
        assertFalse(empty.isValid)
    }
}
