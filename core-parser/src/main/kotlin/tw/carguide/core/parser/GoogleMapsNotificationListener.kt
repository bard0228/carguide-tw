package tw.carguide.core.parser

import android.app.Notification
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import tw.carguide.core.model.ManeuverType

/**
 * Passive NotificationListenerService observing Google Maps (`com.google.android.apps.maps`)
 * active navigation notifications (ADR-001: zero Root, zero AccessibilityService, zero cloud latency).
 */
class GoogleMapsNotificationListener : NotificationListenerService() {

    companion object {
        const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        NavigationRuntime.stateHolder.setListenerConnected(true)
        runCatching {
            activeNotifications?.forEach { sbn ->
                if (sbn.packageName == GOOGLE_MAPS_PACKAGE) {
                    processNotification(sbn)
                }
            }
        }
    }

    override fun onListenerDisconnected() {
        NavigationRuntime.stateHolder.setListenerConnected(false)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName != GOOGLE_MAPS_PACKAGE) return
        processNotification(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName != GOOGLE_MAPS_PACKAGE) return
        val hasOtherOngoingMapsNav = runCatching {
            activeNotifications?.any {
                it.packageName == GOOGLE_MAPS_PACKAGE && it.isOngoing && it.key != sbn.key
            } == true
        }.getOrDefault(false)

        if (!hasOtherOngoingMapsNav) {
            NavigationRuntime.stateHolder.onNavigationCleared()
        }
    }

    private fun processNotification(sbn: StatusBarNotification) {
        val notification = sbn.notification ?: return
        val extras = notification.extras ?: return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()

        val iconBitmap = extractLargeIconBitmap(notification)
        val iconManeuver = try {
            LargeIconFeatureClassifier.classify(iconBitmap)
        } finally {
            // Only recycle bitmaps we newly allocated via drawableToBitmap;
            // keep BitmapDrawable-owned bitmaps untouched.
        }

        val parsed = NotificationParser.parse(
            title = title,
            text = text,
            subText = subText,
            bigText = bigText,
            iconClassifiedManeuver = iconManeuver,
            timestampMs = System.currentTimeMillis()
        )
        val hook = NavigationRuntime.onLiveParsedNotification
        if (hook != null) {
            hook.invoke(parsed)
        } else {
            NavigationRuntime.stateHolder.onParsedNotification(parsed)
        }
    }

    @Suppress("DEPRECATION")
    private fun extractLargeIconBitmap(notification: Notification): Bitmap? {
        return runCatching {
            val icon = notification.getLargeIcon()
            val drawable = icon?.loadDrawable(this)
            if (drawable != null) {
                drawableToBitmap(drawable)
            } else {
                notification.extras?.getParcelable<Bitmap>(Notification.EXTRA_LARGE_ICON)
            }
        }.getOrNull()
    }

    private fun drawableToBitmap(drawable: Drawable): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return drawable.bitmap
        }
        val width = drawable.intrinsicWidth.coerceAtLeast(48)
        val height = drawable.intrinsicHeight.coerceAtLeast(48)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap
    }
}
