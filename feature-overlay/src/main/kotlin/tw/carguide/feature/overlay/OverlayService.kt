package tw.carguide.feature.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import tw.carguide.core.parser.NavigationRuntime
import tw.carguide.feature.overlay.ui.CarGuideTheme
import tw.carguide.feature.overlay.ui.GuidanceOverlayCard
import kotlin.math.roundToInt

/**
 * Single-window clickable Jetpack Compose Overlay Service (`TYPE_APPLICATION_OVERLAY`).
 *
 * Hosts its own [LifecycleOwner], [ViewModelStoreOwner], and [SavedStateRegistryOwner]
 * so Compose spring animations and StateFlow collection run reliably outside an Activity.
 */
class OverlayService : Service() {

    companion object {
        const val ACTION_START = "tw.carguide.overlay.ACTION_START"
        const val ACTION_STOP = "tw.carguide.overlay.ACTION_STOP"
        private const val CHANNEL_ID = "carguide_overlay_channel"
        private const val NOTIFICATION_ID = 2001

        fun start(context: Context) {
            val intent = Intent(context, OverlayService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, OverlayService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }

    private lateinit var windowManager: WindowManager
    private var composeView: ComposeView? = null
    private var windowLayoutParams: WindowManager.LayoutParams? = null
    private var overlayOwner: OverlayLifecycleOwner? = null

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var staleTickerJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundSafely()

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        attachComposeOverlayIfNeeded()
        startStaleGraceTicker()
        NavigationRuntime.stateHolder.setOverlayRunning(true)
        return START_STICKY
    }

    override fun onDestroy() {
        staleTickerJob?.cancel()
        staleTickerJob = null
        detachComposeOverlay()
        NavigationRuntime.stateHolder.setOverlayRunning(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafely() {
        val notification = buildForegroundNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun attachComposeOverlayIfNeeded() {
        if (composeView != null) return

        val owner = OverlayLifecycleOwner().also {
            it.performRestore()
            it.moveToResumed()
        }
        overlayOwner = owner

        val density = resources.displayMetrics.density
        val screenHeight = resources.displayMetrics.heightPixels
        val initialY = (36f * density).roundToInt()

        // CRITICAL: Never set FLAG_BLUR_BEHIND on a non-modal overlay; on Pixel Android 14/15/16
        // it intercepts touches across the entire screen behind the overlay.
        val windowFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            windowFlags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = initialY
        }
        windowLayoutParams = params

        val view = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setViewTreeLifecycleOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)

            setContent {
                val uiState by NavigationRuntime.stateHolder.uiState.collectAsStateWithLifecycle()
                val isExpanded = uiState.isNavigating &&
                    uiState.activeEvent != null &&
                    uiState.displayMode == tw.carguide.core.model.DisplayMode.EXPANDED_OVERLAY

                val screenWidthPx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    windowManager.currentWindowMetrics.bounds.width()
                } else {
                    resources.displayMetrics.widthPixels
                }
                val expandedWindowWidthPx = (screenWidthPx - (16f * density).roundToInt()).coerceAtLeast(600)

                androidx.compose.runtime.LaunchedEffect(isExpanded) {
                    val lp = windowLayoutParams ?: return@LaunchedEffect
                    if (!isExpanded) {
                        // Wait for TopCenter fade-out (100ms) while Box(fillMaxWidth(), TopCenter) keeps
                        // the pill dead-center, then shrink WindowManager width to WRAP_CONTENT.
                        delay(115L)
                    }
                    val desiredWidth = if (isExpanded) {
                        expandedWindowWidthPx
                    } else {
                        WindowManager.LayoutParams.WRAP_CONTENT
                    }
                    if (lp.width != desiredWidth) {
                        lp.width = desiredWidth
                        runCatching { windowManager.updateViewLayout(this@apply, lp) }
                    }
                }

                CarGuideTheme(themeMode = uiState.themeMode) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        GuidanceOverlayCard(
                            uiState = uiState,
                            onToggleCollapse = {
                                NavigationRuntime.stateHolder.toggleManualCollapse()
                            },
                            onCloseOverlay = {
                                stopSelf()
                            },
                            onVerticalDrag = { deltaY ->
                                val lp = windowLayoutParams ?: return@GuidanceOverlayCard
                                val maxY = (screenHeight * 0.75f).roundToInt()
                                val nextY = (lp.y + deltaY.roundToInt()).coerceIn(0, maxY)
                                if (nextY != lp.y) {
                                    lp.y = nextY
                                    runCatching { windowManager.updateViewLayout(this@apply, lp) }
                                }
                            },
                            onOpenHud = {
                                val hudIntent = Intent("tw.carguide.hud.ACTION_OPEN_HUD")
                                    .setPackage(packageName)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                runCatching { startActivity(hudIntent) }
                            }
                        )
                    }
                }
            }
        }

        runCatching {
            windowManager.addView(view, params)
            composeView = view
        }.onFailure {
            owner.destroy()
            overlayOwner = null
        }
    }

    private fun detachComposeOverlay() {
        composeView?.let { view ->
            runCatching { windowManager.removeViewImmediate(view) }
        }
        composeView = null
        windowLayoutParams = null
        overlayOwner?.destroy()
        overlayOwner = null
    }

    private fun startStaleGraceTicker() {
        if (staleTickerJob != null) return
        staleTickerJob = serviceScope.launch {
            while (isActive) {
                delay(1_000L)
                NavigationRuntime.stateHolder.evaluateStaleGrace()
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "CarGuide TW 懸浮輔助服務",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "維持台灣車道與高架導航輔助懸浮卡片運作"
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun buildForegroundNotification(): Notification {
        val stopIntent = Intent(this, OverlayService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("CarGuide TW 懸浮輔助待命中")
            .setContentText("已連線 Google Maps 導航監聽，進入路口自動呈現引導")
            .setSmallIcon(android.R.drawable.ic_menu_directions)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "關閉懸浮窗", stopPendingIntent)
            .setOngoing(true)
            .build()
    }

    private class OverlayLifecycleOwner :
        LifecycleOwner,
        ViewModelStoreOwner,
        SavedStateRegistryOwner {

        private val lifecycleRegistry = LifecycleRegistry(this)
        private val savedStateController = SavedStateRegistryController.create(this)
        override val viewModelStore: ViewModelStore = ViewModelStore()

        override val lifecycle: Lifecycle
            get() = lifecycleRegistry

        override val savedStateRegistry: SavedStateRegistry
            get() = savedStateController.savedStateRegistry

        fun performRestore() {
            savedStateController.performAttach()
            savedStateController.performRestore(null)
            lifecycleRegistry.currentState = Lifecycle.State.CREATED
        }

        fun moveToResumed() {
            lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        }

        fun destroy() {
            lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
            viewModelStore.clear()
        }
    }
}
