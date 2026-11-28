package tw.carguide

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import tw.carguide.core.parser.GoogleMapsNotificationListener

data class PermissionSnapshot(
    val notificationAccessGranted: Boolean,
    val overlayPermissionGranted: Boolean,
    val fineLocationGranted: Boolean,
    val postNotificationsGranted: Boolean
) {
    val allCoreGranted: Boolean
        get() = notificationAccessGranted && overlayPermissionGranted && fineLocationGranted
}

object PermissionChecker {

    fun snapshot(context: Context): PermissionSnapshot = PermissionSnapshot(
        notificationAccessGranted = isNotificationListenerEnabled(context),
        overlayPermissionGranted = Settings.canDrawOverlays(context),
        fineLocationGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED,
        postNotificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    )

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val flat = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        val target = ComponentName(context, GoogleMapsNotificationListener::class.java)
            .flattenToString()
        val shortTarget = ComponentName(context, GoogleMapsNotificationListener::class.java)
            .flattenToShortString()
        return flat.split(':').any { it == target || it == shortTarget }
    }

    fun notificationSettingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun overlaySettingsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
