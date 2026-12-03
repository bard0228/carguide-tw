package tw.carguide

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tw.carguide.core.model.NavigationUiState
import tw.carguide.core.model.ThemeMode
import tw.carguide.core.parser.NavigationRuntime
import tw.carguide.core.parser.NotificationParser
import tw.carguide.feature.audio.NavigationTtsManager
import tw.carguide.feature.auto.CoolwalkCardBitmapRenderer
import tw.carguide.feature.auto.CoolwalkCompatibilityMode
import tw.carguide.feature.auto.CoolwalkRuntimeConfig
import tw.carguide.feature.overlay.OverlayService
import tw.carguide.feature.overlay.ui.CarGuideTheme
import tw.carguide.feature.overlay.ui.GuidanceOverlayCard
import tw.carguide.feature.overlay.ui.LiquidGlassAmbientBackdrop
import tw.carguide.feature.overlay.ui.LocalLiquidGlassPalette
import tw.carguide.feature.overlay.ui.glassClickable
import tw.carguide.feature.overlay.ui.liquidGlassSurface

class MainActivity : ComponentActivity() {

    companion object {
        private const val PREFS_NAME = "carguide_prefs"
        private const val KEY_THEME_MODE = "theme_mode"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        SpatialGuidanceController.ensureInitialized(this)

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedTheme = when (prefs.getString(KEY_THEME_MODE, ThemeMode.LIGHT.name)) {
            ThemeMode.DARK.name -> ThemeMode.DARK
            else -> ThemeMode.LIGHT
        }
        NavigationRuntime.stateHolder.setThemeMode(savedTheme)

        setContent {
            val uiState by NavigationRuntime.stateHolder.uiState.collectAsStateWithLifecycle()

            LaunchedEffect(uiState.themeMode) {
                prefs.edit().putString(KEY_THEME_MODE, uiState.themeMode.name).apply()
                val isDark = uiState.themeMode == ThemeMode.DARK
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        )
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        )
                    }
                )
            }

            CarGuideTheme(themeMode = uiState.themeMode) {
                CarGuideHomeScreen(
                    uiState = uiState,
                    onSelectTheme = { mode -> NavigationRuntime.stateHolder.setThemeMode(mode) }
                )
            }
        }
    }
}

@Composable
private fun CarGuideHomeScreen(
    uiState: NavigationUiState,
    onSelectTheme: (ThemeMode) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val palette = LocalLiquidGlassPalette.current

    val diagnostics by SpatialGuidanceController.lastDiagnostics.collectAsStateWithLifecycle()
    val hotfixCount by SpatialGuidanceController.hotfixCount.collectAsStateWithLifecycle()
    val isSimulatingSeq by SpatialGuidanceController.isSimulatingSequence.collectAsStateWithLifecycle()
    val ttsEnabled by SpatialGuidanceController.ttsEnabled.collectAsStateWithLifecycle()
    val voiceProfile by SpatialGuidanceController.voiceProfile.collectAsStateWithLifecycle()
    val lastSpokenText by SpatialGuidanceController.lastSpokenText.collectAsStateWithLifecycle()
    val coolwalkEnabled by CoolwalkRuntimeConfig.enabled.collectAsStateWithLifecycle()
    val coolwalkCompatMode by CoolwalkRuntimeConfig.compatibilityMode.collectAsStateWithLifecycle()
    val coolwalkSessionActive by CoolwalkRuntimeConfig.sessionActive.collectAsStateWithLifecycle()
    val autoOverlayOnMaps by SpatialGuidanceController.autoOverlayOnMaps.collectAsStateWithLifecycle()

    var permissions by remember { mutableStateOf(PermissionChecker.snapshot(context)) }
    var hasCrashReport by remember { mutableStateOf(CrashReportVault.hasReport(context)) }
    var showErrorDialog by remember { mutableStateOf(false) }
    var secretTapCount by remember { mutableIntStateOf(0) }

    val runtimePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissions = PermissionChecker.snapshot(context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissions = PermissionChecker.snapshot(context)
                hasCrashReport = CrashReportVault.hasReport(context)
                SpatialGuidanceController.reloadHotfixFile()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var permissionsExpanded by remember { mutableStateOf(false) }

    @OptIn(ExperimentalFoundationApi::class)
    Box(modifier = Modifier.fillMaxSize()) {
        LiquidGlassAmbientBackdrop()

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // Top bar: Title (tap 5 times to open hidden Crash/Error Report drawer) + Light/Dark switcher
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        secretTapCount += 1
                        if (secretTapCount >= 5) {
                            secretTapCount = 0
                            hasCrashReport = CrashReportVault.hasReport(context)
                            showErrorDialog = true
                        }
                    }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "CarGuide TW",
                            color = palette.textPrimary,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = (-0.5).sp
                        )
                        if (hasCrashReport) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(palette.accentImminent)
                            )
                        }
                    }
                    Text(
                        text = "離線 OSM 空間引擎 · Hotfix $hotfixCount 筆",
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                ThemeSegmentedPill(
                    current = uiState.themeMode,
                    onSelect = onSelectTheme
                )
            }

            // Permissions card (collapsible, collapsed by default)
            val grantedCount = listOf(
                permissions.notificationAccessGranted,
                permissions.overlayPermissionGranted,
                permissions.fineLocationGranted,
                permissions.backgroundLocationGranted,
                permissions.usageAccessGranted
            ).count { it }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(palette = palette, shape = RoundedCornerShape(24.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { permissionsExpanded = !permissionsExpanded },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "系統權限狀態",
                            color = palette.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(palette.innerChipSurface)
                                .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(999.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = if (grantedCount == 5) "已就緒 5/5" else "已授權 $grantedCount/5",
                                color = if (grantedCount == 5) palette.statusReadyContent else palette.accentPrepare,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Text(
                        text = if (permissionsExpanded) "收合 ▲" else "展開 ▼",
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                AnimatedVisibility(visible = permissionsExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        PermissionRow(
                            title = "通知存取權",
                            subtitle = "監聽 Google Maps 導航通知",
                            granted = permissions.notificationAccessGranted,
                            onRequest = {
                                context.startActivity(PermissionChecker.notificationSettingsIntent())
                            }
                        )

                        PermissionRow(
                            title = "懸浮視窗權限",
                            subtitle = "顯示上方車道與高架引導卡片",
                            granted = permissions.overlayPermissionGranted,
                            onRequest = {
                                context.startActivity(PermissionChecker.overlaySettingsIntent(context))
                            }
                        )

                        PermissionRow(
                            title = "精準定位權限",
                            subtitle = "車速與離線圖資空間匹配",
                            granted = permissions.fineLocationGranted,
                            onRequest = {
                                val toRequest = buildList {
                                    add(Manifest.permission.ACCESS_FINE_LOCATION)
                                    add(Manifest.permission.ACCESS_COARSE_LOCATION)
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        add(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                }.toTypedArray()
                                runtimePermissionLauncher.launch(toRequest)
                            }
                        )

                        PermissionRow(
                            title = "背景定位權限（一律允許）",
                            subtitle = "必要！切換至 Google Maps 前景時持續取得 GPS 才能顯示車道線",
                            granted = permissions.backgroundLocationGranted,
                            onRequest = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && permissions.fineLocationGranted) {
                                    runtimePermissionLauncher.launch(
                                        arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                                    )
                                } else {
                                    context.startActivity(PermissionChecker.appDetailsSettingsIntent(context))
                                }
                            }
                        )

                        PermissionRow(
                            title = "使用情況存取權",
                            subtitle = "偵測 Google Maps 是否位於前景（自動開關懸浮窗）",
                            granted = permissions.usageAccessGranted,
                            onRequest = {
                                runCatching {
                                    context.startActivity(PermissionChecker.usageAccessSettingsIntent(context))
                                }.onFailure {
                                    context.startActivity(
                                        android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)
                                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            }
                        )
                    }
                }
            }

            // Overlay service control card + Google Maps foreground auto-toggle
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(palette = palette, shape = RoundedCornerShape(24.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "懸浮輔助視窗",
                            color = palette.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = if (uiState.isOverlayRunning) "服務執行中" else "尚未啟動",
                            color = if (uiState.isOverlayRunning) palette.statusReadyContent else palette.textMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (uiState.isOverlayRunning) palette.accentImminent else palette.accentPrimary
                            )
                            .glassClickable {
                                if (uiState.isOverlayRunning) {
                                    OverlayService.stop(context)
                                } else if (permissions.overlayPermissionGranted) {
                                    OverlayService.start(context)
                                } else {
                                    context.startActivity(PermissionChecker.overlaySettingsIntent(context))
                                }
                            }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (uiState.isOverlayRunning) "停止懸浮" else "啟動懸浮",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.innerChipSurface)
                        .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp)
                    ) {
                        Text(
                            text = "跟隨 Google Maps 導航自動開關",
                            color = palette.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = when {
                                !autoOverlayOnMaps -> "關閉中（手動控制懸浮視窗）"
                                !permissions.usageAccessGranted -> "需開啟「使用情況存取權」才能偵測前景"
                                else -> "Maps 導航且在前景才開啟 · 結束或退背景關閉"
                            },
                            color = when {
                                autoOverlayOnMaps && !permissions.usageAccessGranted -> palette.statusWarnContent
                                autoOverlayOnMaps -> palette.statusReadyContent
                                else -> palette.textSecondary
                            },
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Box(
                        modifier = Modifier
                            .heightIn(min = 38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (autoOverlayOnMaps) palette.elevatedBadgeBg else palette.glassSurfaceTop)
                            .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(12.dp))
                            .glassClickable {
                                val next = !autoOverlayOnMaps
                                SpatialGuidanceController.setAutoOverlayOnMaps(context, next)
                                if (next && !permissions.usageAccessGranted) {
                                    Toast.makeText(
                                        context,
                                        "請開啟「使用情況存取權」以偵測 Google Maps 前景",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    runCatching {
                                        context.startActivity(PermissionChecker.usageAccessSettingsIntent(context))
                                    }.onFailure {
                                        context.startActivity(
                                            android.content.Intent(
                                                android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS
                                            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    }
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (autoOverlayOnMaps) "已開啟" else "已關閉",
                            color = if (autoOverlayOnMaps) Color.White else palette.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // Option B: Conservative lane inference when OSM has `lanes` count but lacks `turn:lanes`
                val laneInferenceEnabled by SpatialGuidanceController.laneCountInferenceEnabled.collectAsStateWithLifecycle()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.innerChipSurface)
                        .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp)
                    ) {
                        Text(
                            text = "缺車道線時依總車道數推估",
                            color = palette.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (laneInferenceEnabled) {
                                "已知 OSM 總車道數時輔助高亮左／右車道"
                            } else {
                                "嚴格模式：僅顯示 OSM 完整標註之車道線"
                            },
                            color = if (laneInferenceEnabled) palette.statusReadyContent else palette.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Box(
                        modifier = Modifier
                            .heightIn(min = 38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (laneInferenceEnabled) palette.elevatedBadgeBg else palette.glassSurfaceTop)
                            .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(12.dp))
                            .glassClickable {
                                SpatialGuidanceController.setLaneCountInferenceEnabled(
                                    context,
                                    !laneInferenceEnabled
                                )
                            }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (laneInferenceEnabled) "已開啟" else "已關閉",
                            color = if (laneInferenceEnabled) Color.White else palette.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // #9: Smart auto-collapse / auto-expand toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.innerChipSurface)
                        .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp)
                    ) {
                        Text(
                            text = "直線巡航時自動收合",
                            color = palette.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (uiState.autoCollapseEnabled) {
                                "距路口 400m（高快速 1.2km）內展開，直線收成膠囊"
                            } else {
                                "關閉中：導航期間維持展開（除非手動收合）"
                            },
                            color = if (uiState.autoCollapseEnabled) palette.statusReadyContent else palette.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Box(
                        modifier = Modifier
                            .heightIn(min = 38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (uiState.autoCollapseEnabled) palette.elevatedBadgeBg else palette.glassSurfaceTop)
                            .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(12.dp))
                            .glassClickable {
                                SpatialGuidanceController.setAutoCollapseEnabled(
                                    context,
                                    !uiState.autoCollapseEnabled
                                )
                            }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (uiState.autoCollapseEnabled) "已開啟" else "已關閉",
                            color = if (uiState.autoCollapseEnabled) Color.White else palette.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // #10: Overlay opacity slider (35% .. 100%)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.innerChipSurface)
                        .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "懸浮視窗透明度",
                            color = palette.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${(uiState.overlayOpacity * 100).toInt()}%",
                            color = palette.accentPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }
                    Slider(
                        value = uiState.overlayOpacity,
                        onValueChange = { value ->
                            SpatialGuidanceController.setOverlayOpacity(context, value)
                        },
                        valueRange = 0.35f..1.0f,
                        colors = SliderDefaults.colors(
                            thumbColor = palette.accentPrimary,
                            activeTrackColor = palette.accentPrimary,
                            inactiveTrackColor = palette.innerChipBorder
                        )
                    )
                }
            }

            // Ticket #4: Dominant Navigation TTS & AudioFocus Ducking card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(palette = palette, shape = RoundedCornerShape(24.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "導航語音播報",
                            color = palette.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = if (ttsEnabled) "AudioFocus 壓低音樂不中斷" else "語音播報已靜音",
                            color = if (ttsEnabled) palette.statusReadyContent else palette.textMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .heightIn(min = 44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(palette.innerChipSurface)
                                .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(14.dp))
                                .glassClickable(enabled = ttsEnabled) {
                                    SpatialGuidanceController.speakDuckingTest(context)
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "試聽",
                                color = if (ttsEnabled) palette.textPrimary else palette.textMuted,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Box(
                            modifier = Modifier
                                .heightIn(min = 44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (ttsEnabled) palette.elevatedBadgeBg else palette.innerChipSurface)
                                .glassClickable {
                                    SpatialGuidanceController.setTtsEnabled(context, !ttsEnabled)
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (ttsEnabled) "已開啟" else "已關閉",
                                color = if (ttsEnabled) Color.White else palette.textSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // Voice timbre selector (Standard Female vs Deep Baritone Male)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val isFemale = voiceProfile == NavigationTtsManager.VoiceProfile.STANDARD_FEMALE
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isFemale) palette.accentPrimary else palette.innerChipSurface)
                            .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(12.dp))
                            .glassClickable {
                                SpatialGuidanceController.setVoiceProfile(
                                    context,
                                    NavigationTtsManager.VoiceProfile.STANDARD_FEMALE
                                )
                            }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "標準女聲",
                            color = if (isFemale) Color.White else palette.textSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (!isFemale) palette.accentPrimary else palette.innerChipSurface)
                            .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(12.dp))
                            .glassClickable {
                                SpatialGuidanceController.setVoiceProfile(
                                    context,
                                    NavigationTtsManager.VoiceProfile.DEEP_MALE
                                )
                            }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "穩重男聲",
                            color = if (!isFemale) Color.White else palette.textSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (lastSpokenText.isNotBlank()) {
                    Text(
                        text = "最近播報：$lastSpokenText",
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                }
                }
            }
            }

            // Sticky Header: Merged 即時儀表板預覽 × Android Auto 車機副卡 (pins at top when scrolling down)
            stickyHeader {
                val stickyBackdrop = if (palette.isDark) {
                    Color(0xFF0A1120).copy(alpha = 0.96f)
                } else {
                    Color(0xFFF1F5F9).copy(alpha = 0.96f)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(stickyBackdrop, RoundedCornerShape(24.dp))
                        .liquidGlassSurface(palette = palette, shape = RoundedCornerShape(24.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "即時儀表板 × 車機副卡",
                                color = palette.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = when {
                                    !coolwalkEnabled -> "Coolwalk 副卡已停用"
                                    coolwalkSessionActive -> "Coolwalk 推送中 · 過路口自動歸還"
                                    else -> "Coolwalk 待命 · 預警區自動推送 512×512"
                                },
                                color = when {
                                    !coolwalkEnabled -> palette.textMuted
                                    coolwalkSessionActive -> palette.accentPrimary
                                    else -> palette.statusReadyContent
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val preserveMusic =
                                coolwalkCompatMode == CoolwalkCompatibilityMode.METADATA_ONLY_PRESERVE_MUSIC
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(palette.innerChipSurface)
                                    .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(10.dp))
                                    .glassClickable {
                                        SpatialGuidanceController.setCoolwalkCompatibilityMode(
                                            context,
                                            if (preserveMusic) {
                                                CoolwalkCompatibilityMode.ACTIVE_PLAYBACK_TAKEOVER
                                            } else {
                                                CoolwalkCompatibilityMode.METADATA_ONLY_PRESERVE_MUSIC
                                            }
                                        )
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (preserveMusic) "保留音樂" else "強制接管",
                                    color = palette.textSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (coolwalkEnabled) palette.elevatedBadgeBg else palette.innerChipSurface)
                                    .glassClickable {
                                        SpatialGuidanceController.setCoolwalkEnabled(context, !coolwalkEnabled)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (coolwalkEnabled) "副卡開" else "副卡關",
                                    color = if (coolwalkEnabled) Color.White else palette.textSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    GuidanceOverlayCard(
                        uiState = uiState,
                        onToggleCollapse = { NavigationRuntime.stateHolder.toggleManualCollapse() },
                        onCloseOverlay = {
                            SpatialGuidanceController.cancelSequenceSimulation()
                            NavigationRuntime.stateHolder.onNavigationCleared()
                        },
                        onVerticalDrag = {}
                    )

                    val event = uiState.activeEvent
                    if (event != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                DiagnosticRow("模式", uiState.displayMode.name)
                                DiagnosticRow("OSM 路段", diagnostics.matchedRoadName ?: "未匹配")
                                DiagnosticRow("GPS 空間", diagnostics.spatialFrozenReason ?: "即時定位正常")
                                DiagnosticRow(
                                    "車道 / 速限",
                                    "lanes=${event.lanes?.size ?: "null"}, limit=${event.osmSpeedLimitKmh ?: "null"}"
                                )
                                DiagnosticRow("路口幾何", "${event.junctionBranches?.size ?: 0} 條分支")
                            }

                            val coolwalkPreview = remember(event) {
                                CoolwalkCardBitmapRenderer.render(event).asImageBitmap()
                            }
                            Image(
                                bitmap = coolwalkPreview,
                                contentDescription = "Android Auto Coolwalk 副卡預覽",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .size(76.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .border(1.dp, palette.innerChipBorder, RoundedCornerShape(14.dp))
                            )
                        }
                    }
                }
            }

            item {
            // Ticket #3: Dynamic Auto-Expand/Collapse & Hybrid Junction Simulator
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(palette = palette, shape = RoundedCornerShape(24.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "路口幾何與動態收合驗證",
                        color = palette.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(palette.innerChipSurface)
                            .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(999.dp))
                            .glassClickable {
                                SpatialGuidanceController.cancelSequenceSimulation()
                                NavigationRuntime.stateHolder.onNavigationCleared()
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "清除狀態",
                            color = palette.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // Primary Ticket #3 end-to-end automated lifecycle button
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isSimulatingSeq) palette.accentPrepare else palette.accentPrimary)
                        .glassClickable {
                            if (isSimulatingSeq) {
                                SpatialGuidanceController.cancelSequenceSimulation()
                            } else {
                                SpatialGuidanceController.startDynamicLifecycleSimulation(context)
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isSimulatingSeq) {
                            "停止動態巡航模擬"
                        } else {
                            "動態巡航模擬（1.5km 膠囊 → 自動展開 → 通過收合）"
                        },
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                DebugPresetButton(
                    label = "階段一實測①：台74北上 太平/振興出口 (3車道＋高架分流)",
                    onClick = {
                        SpatialGuidanceController.replayTrajectoryPoint(
                            context = context,
                            title = "350 公尺",
                            text = "靠右行駛出口匝道，前往太平／振興路",
                            lat = 24.13205,
                            lng = 120.70738,
                            headingDeg = 25f,
                            speedKmh = 74,
                            accuracyMeters = 6f
                        )
                    }
                )

                DebugPresetButton(
                    label = "階段一實測②：進化路×精武路 北行 (3車道 ↰↑|↑|↱＋4岔幾何)",
                    onClick = {
                        SpatialGuidanceController.replayTrajectoryPoint(
                            context = context,
                            title = "180 公尺",
                            text = "向左轉前往精武路",
                            lat = 24.14765,
                            lng = 120.69445,
                            headingDeg = 0f,
                            speedKmh = 42,
                            accuracyMeters = 6f
                        )
                    }
                )

                DebugPresetButton(
                    label = "階段一實測③：草湖交流道北上匝道口 (2車道 ↰|↑↱)",
                    onClick = {
                        SpatialGuidanceController.replayTrajectoryPoint(
                            context = context,
                            title = "220 公尺",
                            text = "向左轉上台74線北上匝道",
                            lat = 24.08005,
                            lng = 120.68236,
                            headingDeg = 10f,
                            speedKmh = 38,
                            accuracyMeters = 6f
                        )
                    }
                )

                DebugPresetButton(
                    label = "台中 崇德路三段左轉環中路 (OSM 4岔幾何＋加粗虛線＋折角)",
                    onClick = {
                        SpatialGuidanceController.replayTrajectoryPoint(
                            context = context,
                            title = "240 公尺",
                            text = "向左轉前往環中路一段",
                            lat = 24.20066,
                            lng = 120.68669,
                            headingDeg = 2f,
                            speedKmh = 46,
                            accuracyMeters = 6f
                        )
                    }
                )

                DebugPresetButton(
                    label = "台74線 34出口下平面匝道 (下平面/匝道＋加粗虛線道路＋折角)",
                    onClick = {
                        SpatialGuidanceController.replayTrajectoryPoint(
                            context = context,
                            title = "350 公尺",
                            text = "於 34出口下匝道，往草湖行駛，向左轉",
                            lat = 24.20066,
                            lng = 120.68669,
                            headingDeg = 2f,
                            speedKmh = 62,
                            accuracyMeters = 6f
                        )
                    }
                )

                DebugPresetButton(
                    label = "台74線 轉 國道1號南下 (高架招牌＋OSM分支＋Hotfix 3車道)",
                    onClick = {
                        SpatialGuidanceController.replayTrajectoryPoint(
                            context = context,
                            title = "900 公尺",
                            text = "靠右行駛出口匝道，前往國道1號南下，接著靠左行駛",
                            lat = 24.20114,
                            lng = 120.69350,
                            headingDeg = 270f,
                            speedKmh = 78,
                            accuracyMeters = 8f
                        )
                    }
                )

                DebugPresetButton(
                    label = "市民大道 橋下平面防誤上高架 (平面分流招牌 280m)",
                    onClick = {
                        SpatialGuidanceController.replayTrajectoryPoint(
                            context = context,
                            title = "280 公尺",
                            text = "靠右走橋下平面側車道前往市民大道四段，切勿上高架橋",
                            lat = 25.0451,
                            lng = 121.5360,
                            headingDeg = 90f,
                            speedKmh = 42,
                            accuracyMeters = 6f
                        )
                    }
                )

                DebugPresetButton(
                    label = "台中 大墩十一街無標籤路段 (嚴格降級隱藏幾何/車道/速限)",
                    onClick = {
                        SpatialGuidanceController.replayTrajectoryPoint(
                            context = context,
                            title = "120 公尺",
                            text = "向右轉前往大墩路",
                            lat = 24.1432,
                            lng = 120.6600,
                            headingDeg = 0f,
                            speedKmh = 28,
                            accuracyMeters = 6f
                        )
                    }
                )

                DebugPresetButton(
                    label = "GPS 飄移 / 隧道斷訊 (精度 48m · 凍結空間匹配)",
                    onClick = {
                        SpatialGuidanceController.replayTrajectoryPoint(
                            context = context,
                            title = "200 公尺",
                            text = "向左轉前往環中路一段",
                            lat = 24.1932,
                            lng = 120.6848,
                            headingDeg = 0f,
                            speedKmh = 42,
                            accuracyMeters = 48f
                        )
                    }
                )

                DebugPresetButton(
                    label = "異常通知格式測試 (5 秒保護窗安全降級)",
                    onClick = {
                        val parsed = NotificationParser.parse(
                            title = "系統同步中",
                            text = "",
                            subText = ""
                        )
                        NavigationRuntime.stateHolder.onParsedNotification(parsed)
                    }
                )
            }

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    if (showErrorDialog) {
        HiddenErrorReportDialog(
            reportText = CrashReportVault.readReport(context) ?: CrashReportVault.buildHealthySnapshot(context),
            hasCrash = hasCrashReport,
            onCopy = {
                if (CrashReportVault.copyReportToClipboard(context)) {
                    Toast.makeText(context, "已複製錯誤報告至剪貼簿", Toast.LENGTH_SHORT).show()
                }
            },
            onClear = {
                CrashReportVault.clearReport(context)
                hasCrashReport = false
                Toast.makeText(context, "已清除錯誤紀錄", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showErrorDialog = false }
        )
    }
}

@Composable
private fun HiddenErrorReportDialog(
    reportText: String,
    hasCrash: Boolean,
    onCopy: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(
                    palette = palette,
                    shape = RoundedCornerShape(24.dp),
                    isOverlay = true,
                    elevation = 16.dp
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (hasCrash) "異常與閃退報告" else "系統診斷快照",
                    color = palette.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(palette.innerChipSurface)
                        .glassClickable(onClick = onDismiss)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "關閉",
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 300.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (palette.isDark) Color(0xFF0A101D) else Color(0xFFF1F5F9))
                    .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(14.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(10.dp)
            ) {
                Text(
                    text = reportText,
                    color = palette.textPrimary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 15.sp
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.accentPrimary)
                        .glassClickable(onClick = onCopy)
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "一鍵複製報告",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (hasCrash) {
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.innerChipSurface)
                            .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(14.dp))
                            .glassClickable(onClick = onClear)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "清除",
                            color = palette.textSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeSegmentedPill(
    current: ThemeMode,
    onSelect: (ThemeMode) -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    Row(
        modifier = Modifier
            .liquidGlassSurface(
                palette = palette,
                shape = RoundedCornerShape(999.dp),
                cornerRadiusDp = 999.dp,
                elevation = 4.dp
            )
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        ThemeOptionChip(
            label = "淺色",
            selected = current == ThemeMode.LIGHT,
            onClick = { onSelect(ThemeMode.LIGHT) }
        )
        ThemeOptionChip(
            label = "深色",
            selected = current == ThemeMode.DARK,
            onClick = { onSelect(ThemeMode.DARK) }
        )
    }
}

@Composable
private fun ThemeOptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    Box(
        modifier = Modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) palette.accentPrimary else Color.Transparent)
            .glassClickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else palette.textSecondary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    onRequest: () -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(palette.innerChipSurface)
            .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(16.dp))
            .glassClickable(enabled = !granted, onClick = onRequest)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (granted) palette.statusReadyContent else palette.statusWarnContent)
            )
            Column {
                Text(
                    text = title,
                    color = palette.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = subtitle,
                    color = palette.textMuted,
                    fontSize = 11.sp
                )
            }
        }

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(if (granted) palette.statusReadyBg else palette.statusWarnBg)
                .padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Text(
                text = if (granted) "已開啟" else "前往設定",
                color = if (granted) palette.statusReadyContent else palette.statusWarnContent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun DebugPresetButton(
    label: String,
    onClick: () -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(palette.innerChipSurface)
            .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(14.dp))
            .glassClickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(
            text = label,
            color = palette.textPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun DiagnosticRow(label: String, value: String) {
    val palette = LocalLiquidGlassPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            color = palette.textMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = value,
            color = palette.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            style = TextStyle(fontFeatureSettings = "tnum")
        )
    }
}
