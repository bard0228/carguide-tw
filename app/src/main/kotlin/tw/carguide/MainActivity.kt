package tw.carguide

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tw.carguide.core.model.NavigationUiState
import tw.carguide.core.model.ThemeMode
import tw.carguide.core.parser.NavigationRuntime
import tw.carguide.core.parser.NotificationParser
import tw.carguide.feature.overlay.OverlayService
import tw.carguide.feature.overlay.ui.CarGuideTheme
import tw.carguide.feature.overlay.ui.GuidanceOverlayCard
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

    var permissions by remember { mutableStateOf(PermissionChecker.snapshot(context)) }

    val runtimePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissions = PermissionChecker.snapshot(context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissions = PermissionChecker.snapshot(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(palette.pageBackgroundTop, palette.pageBackgroundBottom)
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Top bar: Title + Light/Dark Liquid Glass switcher
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "CarGuide TW",
                        color = palette.textPrimary,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.5).sp
                    )
                    Text(
                        text = "台灣車道與高架導航輔助",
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

            // Permissions card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(palette = palette, shape = RoundedCornerShape(24.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "系統權限狀態",
                    color = palette.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )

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
            }

            // Overlay service control card
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(palette = palette, shape = RoundedCornerShape(24.dp))
                    .padding(16.dp),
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

            // Debug Notification Simulator Card (Ticket #1 Tracer Bullet Verification)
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
                        text = "模擬導航通知驗證",
                        color = palette.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(palette.innerChipSurface)
                            .glassClickable { NavigationRuntime.stateHolder.onNavigationCleared() }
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

                DebugPresetButton(
                    label = "台74線 轉 國道1號南下 (1.2km · 上高架＋連環轉向)",
                    onClick = {
                        val parsed = NotificationParser.parse(
                            title = "1.2 公里",
                            text = "靠右行駛出口匝道，前往國道1號南下，接著靠左行駛",
                            subText = "24 分鐘 · 18.4 公里"
                        )
                        NavigationRuntime.stateHolder.onParsedNotification(parsed)
                    }
                )

                DebugPresetButton(
                    label = "市民大道 橋下平面 (280m · 切勿上高架)",
                    onClick = {
                        val parsed = NotificationParser.parse(
                            title = "280 公尺",
                            text = "靠右走橋下平面側車道前往市民大道四段，切勿上高架橋",
                            subText = "9 分鐘 · 3.1 公里"
                        )
                        NavigationRuntime.stateHolder.onParsedNotification(parsed)
                    }
                )

                DebugPresetButton(
                    label = "市區 公益路二段左轉 (85m · 嚴格降級隱藏高架)",
                    onClick = {
                        val parsed = NotificationParser.parse(
                            title = "85 公尺",
                            text = "向左轉進入公益路二段",
                            subText = "5 分鐘 · 1.9 公里"
                        )
                        NavigationRuntime.stateHolder.onParsedNotification(parsed)
                    }
                )

                DebugPresetButton(
                    label = "異常通知格式測試 (驗證 5 秒保護與降級)",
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

            // Live inline overlay preview + parsed contract readout
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(palette = palette, shape = RoundedCornerShape(24.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "即時解析結果預覽",
                    color = palette.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )

                GuidanceOverlayCard(
                    uiState = uiState,
                    onToggleCollapse = { NavigationRuntime.stateHolder.toggleManualCollapse() },
                    onCloseOverlay = { NavigationRuntime.stateHolder.onNavigationCleared() },
                    onVerticalDrag = {}
                )

                val event = uiState.activeEvent
                if (event != null) {
                    DiagnosticRow("目標路名", event.targetRoadName.ifBlank { "--" })
                    DiagnosticRow("轉向距離", "${event.distanceMeters} m")
                    DiagnosticRow("主轉向 / 連環", "${event.maneuver.name} / ${event.chainedManeuver?.name ?: "NONE"}")
                    DiagnosticRow("高架分流意圖", event.elevationIntent.name)
                    DiagnosticRow("快速道路屬性", event.roadClassIsExpressway.toString())
                    DiagnosticRow("嚴格降級檢查", "lanes=${event.lanes}, speedLimit=${event.osmSpeedLimitKmh}")
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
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
