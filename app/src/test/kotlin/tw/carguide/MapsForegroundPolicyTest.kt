package tw.carguide

import org.junit.Assert.assertEquals
import org.junit.Test
import tw.carguide.MapsForegroundPolicy.Action
import tw.carguide.core.parser.GoogleMapsNotificationListener

class MapsForegroundPolicyTest {

    private val mapsPkg = GoogleMapsNotificationListener.GOOGLE_MAPS_PACKAGE

    @Test
    fun `does not start overlay when browsing Google Maps without active navigation`() {
        val policy = MapsForegroundPolicy()

        assertEquals(
            Action.NONE,
            policy.onForegroundPackageSample(mapsPkg, isNavigating = false, isOverlayRunning = false)
        )
        assertEquals(
            Action.NONE,
            policy.onForegroundPackageSample(mapsPkg, isNavigating = false, isOverlayRunning = false)
        )
    }

    @Test
    fun `starts overlay when Google Maps is navigating in foreground and stops on background or nav end`() {
        val policy = MapsForegroundPolicy()

        // Maps foreground + navigating -> immediately start
        assertEquals(
            Action.START_OVERLAY,
            policy.onForegroundPackageSample(mapsPkg, isNavigating = true, isOverlayRunning = false)
        )
        assertEquals(
            Action.NONE,
            policy.onForegroundPackageSample(mapsPkg, isNavigating = true, isOverlayRunning = true)
        )

        // Transient SystemUI (notification shade / volume panel) should NOT stop overlay
        assertEquals(
            Action.NONE,
            policy.onForegroundPackageSample("com.android.systemui", isNavigating = true, isOverlayRunning = true)
        )
        assertEquals(
            Action.NONE,
            policy.onForegroundPackageSample("com.android.systemui", isNavigating = true, isOverlayRunning = true)
        )

        // Switch to another app -> debounce 2 ticks then stop
        assertEquals(
            Action.NONE,
            policy.onForegroundPackageSample("com.android.chrome", isNavigating = true, isOverlayRunning = true)
        )
        assertEquals(
            Action.STOP_OVERLAY,
            policy.onForegroundPackageSample("com.android.chrome", isNavigating = true, isOverlayRunning = true)
        )

        // Back in Maps while navigating -> resets debounce
        assertEquals(
            Action.NONE,
            policy.onForegroundPackageSample(mapsPkg, isNavigating = true, isOverlayRunning = true)
        )

        // Navigation ends while in Maps -> debounce 2 ticks then stop
        assertEquals(
            Action.NONE,
            policy.onForegroundPackageSample(mapsPkg, isNavigating = false, isOverlayRunning = true)
        )
        assertEquals(
            Action.STOP_OVERLAY,
            policy.onForegroundPackageSample(mapsPkg, isNavigating = false, isOverlayRunning = true)
        )
    }

    @Test
    fun `manual close inside Google Maps suppresses immediate re-open until user leaves Maps`() {
        val policy = MapsForegroundPolicy()

        // Running in Maps, user taps × to close manually
        assertEquals(
            Action.NONE,
            policy.onForegroundPackageSample(
                mapsPkg,
                isNavigating = true,
                isOverlayRunning = false,
                justManuallyClosed = true
            )
        )
        // Still in Maps -> stays suppressed
        assertEquals(
            Action.NONE,
            policy.onForegroundPackageSample(mapsPkg, isNavigating = true, isOverlayRunning = false)
        )

        // User leaves Maps, then returns while navigating -> auto-starts again
        assertEquals(
            Action.NONE,
            policy.onForegroundPackageSample("com.android.launcher", isNavigating = true, isOverlayRunning = false)
        )
        assertEquals(
            Action.START_OVERLAY,
            policy.onForegroundPackageSample(mapsPkg, isNavigating = true, isOverlayRunning = false)
        )
    }
}
