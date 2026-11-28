package tw.carguide.core.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.carguide.core.model.DisplayMode

class NavigationStateHolderTest {

    @Test
    fun `valid notification expands overlay and malformed notification respects 5s grace window`() {
        var now = 10_000L
        val holder = NavigationStateHolder(clockMs = { now })

        val valid = NotificationParser.parse(
            title = "350 公尺",
            text = "向左轉進入公益路二段",
            timestampMs = now
        )
        holder.onParsedNotification(valid)

        assertTrue(holder.uiState.value.isNavigating)
        assertEquals(DisplayMode.EXPANDED_OVERLAY, holder.uiState.value.displayMode)
        assertEquals("公益路二段", holder.uiState.value.activeEvent?.targetRoadName)
        assertFalse(holder.uiState.value.isStaleFallback)

        // Malformed notification at +3s (within 5s grace) preserves previous valid state
        now = 13_000L
        val malformedEarly = NotificationParser.parse(
            title = "???",
            text = "",
            timestampMs = now
        )
        holder.onParsedNotification(malformedEarly)

        assertEquals(DisplayMode.EXPANDED_OVERLAY, holder.uiState.value.displayMode)
        assertEquals("公益路二段", holder.uiState.value.activeEvent?.targetRoadName)
        assertFalse(holder.uiState.value.isStaleFallback)

        // Malformed notification at +5.1s degrades safely to COLLAPSED_PILL
        now = 15_100L
        val malformedLate = NotificationParser.parse(
            title = "???",
            text = "",
            timestampMs = now
        )
        holder.onParsedNotification(malformedLate)

        assertEquals(DisplayMode.COLLAPSED_PILL, holder.uiState.value.displayMode)
        assertTrue(holder.uiState.value.isStaleFallback)
        assertNotNull(holder.uiState.value.activeEvent)
    }

    @Test
    fun `manual collapse persists on same road and resets on next junction`() {
        val holder = NavigationStateHolder()

        holder.onParsedNotification(
            NotificationParser.parse(title = "300 公尺", text = "左轉進入公益路二段", timestampMs = 1_000L)
        )
        holder.toggleManualCollapse()
        assertEquals(DisplayMode.COLLAPSED_PILL, holder.uiState.value.displayMode)

        // Distance updates on same road -> stays collapsed
        holder.onParsedNotification(
            NotificationParser.parse(title = "180 公尺", text = "左轉進入公益路二段", timestampMs = 2_000L)
        )
        assertEquals(DisplayMode.COLLAPSED_PILL, holder.uiState.value.displayMode)

        // New road -> resets manual collapse and auto-expands
        holder.onParsedNotification(
            NotificationParser.parse(title = "400 公尺", text = "右轉進入文心路一段", timestampMs = 3_000L)
        )
        assertEquals(DisplayMode.EXPANDED_OVERLAY, holder.uiState.value.displayMode)
        assertFalse(holder.uiState.value.isManuallyCollapsed)
    }

    @Test
    fun `clearing navigation hides overlay cleanly`() {
        val holder = NavigationStateHolder()
        holder.onParsedNotification(
            NotificationParser.parse(title = "200 公尺", text = "右轉文心路", timestampMs = 1_000L)
        )
        holder.onNavigationCleared()

        assertFalse(holder.uiState.value.isNavigating)
        assertEquals(DisplayMode.HIDDEN, holder.uiState.value.displayMode)
        assertNull(holder.uiState.value.activeEvent)
    }

    @Test
    fun `manual expand after stale fallback is not reverted by subsequent stale ticks`() {
        var now = 10_000L
        val holder = NavigationStateHolder(clockMs = { now })

        holder.onParsedNotification(
            NotificationParser.parse(title = "280 公尺", text = "右轉公益路", timestampMs = now)
        )
        // Malformed notification triggers stale fallback after 5s
        now = 16_000L
        holder.onParsedNotification(
            NotificationParser.parse(title = "異常通知", text = "", timestampMs = now)
        )
        assertEquals(DisplayMode.COLLAPSED_PILL, holder.uiState.value.displayMode)
        assertTrue(holder.uiState.value.isStaleFallback)

        // User taps pill to expand -> MUST become EXPANDED_OVERLAY
        holder.toggleManualCollapse()
        assertEquals(DisplayMode.EXPANDED_OVERLAY, holder.uiState.value.displayMode)

        // Subsequent 1s ticker ticks MUST NOT yank it back to COLLAPSED_PILL
        now = 17_000L
        holder.evaluateStaleGrace(now)
        assertEquals(DisplayMode.EXPANDED_OVERLAY, holder.uiState.value.displayMode)
    }

    @Test
    fun `urban roads auto-collapse above 400m and auto-expand at or below 400m`() {
        val holder = NavigationStateHolder()

        // 550m urban cruise -> COLLAPSED_PILL
        holder.onParsedNotification(
            NotificationParser.parse(title = "550 公尺", text = "左轉進入公益路二段", timestampMs = 1_000L)
        )
        assertEquals(DisplayMode.COLLAPSED_PILL, holder.uiState.value.displayMode)

        // 400m urban approach -> EXPANDED_OVERLAY
        holder.onParsedNotification(
            NotificationParser.parse(title = "400 公尺", text = "左轉進入公益路二段", timestampMs = 2_000L)
        )
        assertEquals(DisplayMode.EXPANDED_OVERLAY, holder.uiState.value.displayMode)

        // Passed junction into next 900m urban straight leg -> auto-collapse back to COLLAPSED_PILL
        holder.onParsedNotification(
            NotificationParser.parse(title = "900 公尺", text = "右轉進入文心路一段", timestampMs = 3_000L)
        )
        assertEquals(DisplayMode.COLLAPSED_PILL, holder.uiState.value.displayMode)
    }

    @Test
    fun `expressways auto-collapse above 1200m and auto-expand at or below 1200m`() {
        val holder = NavigationStateHolder()

        // 1.5km expressway cruise -> COLLAPSED_PILL
        holder.onParsedNotification(
            NotificationParser.parse(
                title = "1.5 公里",
                text = "靠右行駛出口匝道，前往國道1號南下",
                timestampMs = 1_000L
            )
        )
        assertEquals(DisplayMode.COLLAPSED_PILL, holder.uiState.value.displayMode)

        // 1.2km expressway approach -> EXPANDED_OVERLAY
        holder.onParsedNotification(
            NotificationParser.parse(
                title = "1.2 公里",
                text = "靠右行駛出口匝道，前往國道1號南下",
                timestampMs = 2_000L
            )
        )
        assertEquals(DisplayMode.EXPANDED_OVERLAY, holder.uiState.value.displayMode)
    }
}
