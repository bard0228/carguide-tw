package tw.carguide

import org.junit.Assert.assertEquals
import org.junit.Test
import tw.carguide.MapsForegroundPolicy.Action
import tw.carguide.core.parser.GoogleMapsNotificationListener

class MapsForegroundPolicyTest {

    private val mapsPkg = GoogleMapsNotificationListener.GOOGLE_MAPS_PACKAGE

    @Test
    fun `starts overlay when Google Maps enters foreground and stops after debounce when leaving`() {
        val policy = MapsForegroundPolicy()

        // Maps enters foreground -> immediately start
        assertEquals(Action.START_OVERLAY, policy.onForegroundPackageSample(mapsPkg, isOverlayRunning = false))
        assertEquals(Action.NONE, policy.onForegroundPackageSample(mapsPkg, isOverlayRunning = true))

        // Transient SystemUI (notification shade / volume panel) should NOT stop overlay
        assertEquals(Action.NONE, policy.onForegroundPackageSample("com.android.systemui", isOverlayRunning = true))
        assertEquals(Action.NONE, policy.onForegroundPackageSample("com.android.systemui", isOverlayRunning = true))

        // Switch to another app -> debounce 2 ticks then stop
        assertEquals(Action.NONE, policy.onForegroundPackageSample("com.android.chrome", isOverlayRunning = true))
        assertEquals(Action.STOP_OVERLAY, policy.onForegroundPackageSample("com.android.chrome", isOverlayRunning = true))
    }

    @Test
    fun `manual close inside Google Maps suppresses immediate re-open until user leaves Maps`() {
        val policy = MapsForegroundPolicy()

        // Running in Maps, user taps × to close manually
        assertEquals(
            Action.NONE,
            policy.onForegroundPackageSample(mapsPkg, isOverlayRunning = false, justManuallyClosed = true)
        )
        // Still in Maps -> stays suppressed
        assertEquals(Action.NONE, policy.onForegroundPackageSample(mapsPkg, isOverlayRunning = false))

        // User leaves Maps for 2 ticks, then returns -> auto-starts again
        assertEquals(Action.NONE, policy.onForegroundPackageSample("com.android.launcher", isOverlayRunning = false))
        assertEquals(Action.START_OVERLAY, policy.onForegroundPackageSample(mapsPkg, isOverlayRunning = false))
    }
}
