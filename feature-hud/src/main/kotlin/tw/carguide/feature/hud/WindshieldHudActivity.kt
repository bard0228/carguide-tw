package tw.carguide.feature.hud

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import tw.carguide.core.model.DistanceUrgencyTier
import tw.carguide.core.model.LaneSlot
import tw.carguide.core.model.ManeuverType
import tw.carguide.core.model.RoadElevationIntent
import tw.carguide.core.parser.NavigationRuntime

/**
 * Full-screen Windshield HUD Mode (Ticket #6).
 *
 * - Pure `#000000` background for zero windshield glare at night.
 * - Horizontal mirror flip (`scaleX = -1f`) for direct dashboard reflection onto windshield.
 * - `FLAG_KEEP_SCREEN_ON` + immersive system-bar hiding.
 * - Subtle 60-second OLED anti-burn-in pixel shift (4–8 dp via [HudBurnInShiftPolicy]).
 * - Single tap anywhere on screen immediately finishes back to Google Maps (zero mis-tap risk).
 * - Manual entry only (strictly NO gyroscope auto-switching).
 */
class WindshieldHudActivity : ComponentActivity() {

    companion object {
        const val ACTION_OPEN_HUD = "tw.carguide.hud.ACTION_OPEN_HUD"

        fun createIntent(context: Context): Intent =
            Intent(context, WindshieldHudActivity::class.java)
                .setAction(ACTION_OPEN_HUD)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        enterImmersiveMode()

        setContent {
            val uiState by NavigationRuntime.stateHolder.uiState.collectAsStateWithLifecycle()
            val snapshot = remember(uiState) { HudDisplaySnapshot.from(uiState) }
            WindshieldHudScreen(
                snapshot = snapshot,
                onExitHud = { finish() }
            )
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            enterImmersiveMode()
        }
    }

    private fun enterImmersiveMode() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}

@Composable
private fun WindshieldHudScreen(
    snapshot: HudDisplaySnapshot,
    onExitHud: () -> Unit
) {
    var shiftStep by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(HudBurnInShiftPolicy.SHIFT_INTERVAL_MS)
            shiftStep = (shiftStep + 1) % HudBurnInShiftPolicy.stepCount()
        }
    }

    val targetShift = HudBurnInShiftPolicy.offsetForStep(shiftStep)
    val offsetX by animateDpAsState(
        targetValue = targetShift.xDp.dp,
        animationSpec = tween(durationMillis = 800),
        label = "hudShiftX"
    )
    val offsetY by animateDpAsState(
        targetValue = targetShift.yDp.dp,
        animationSpec = tween(durationMillis = 800),
        label = "hudShiftY"
    )

    val urgencyColor = when (snapshot.urgencyTier) {
        DistanceUrgencyTier.CALM -> Color(0xFF00E5FF)
        DistanceUrgencyTier.PREPARE -> Color(0xFFFFB020)
        DistanceUrgencyTier.IMMINENT -> Color(0xFFFF3B30)
    }

    // Root pure-black screen: tap anywhere to return to Google Maps with zero mis-tap risk
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onExitHud
            ),
        contentAlignment = Alignment.Center
    ) {
        // Horizontal mirror flip + 60-second OLED anti-burn-in drift
        Column(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { scaleX = -1f }
                .offset(x = offsetX, y = offsetY)
                .padding(horizontal = 28.dp, vertical = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top strip: Elevation split badge + OSM speed limit (both Strict Fallback)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (snapshot.elevationBadgeText != null) {
                    val badgeColor = when (snapshot.elevationIntent) {
                        RoadElevationIntent.ELEVATED_RAMP,
                        RoadElevationIntent.STAY_ELEVATED -> Color(0xFF22C55E)
                        RoadElevationIntent.EXIT_TO_SURFACE,
                        RoadElevationIntent.SURFACE_ROAD -> Color(0xFFF59E0B)
                        RoadElevationIntent.UNKNOWN -> Color.Transparent
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(badgeColor)
                            .padding(horizontal = 22.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = snapshot.elevationBadgeText,
                            color = Color.Black,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.5.sp
                        )
                    }
                }

                if (snapshot.osmSpeedLimitKmh != null) {
                    if (snapshot.elevationBadgeText != null) {
                        Spacer(modifier = Modifier.width(16.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(Color.Black)
                            .border(4.dp, Color(0xFFFF3B30), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = snapshot.osmSpeedLimitKmh.toString(),
                            color = Color.White,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Black,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }
                }
            }

            // Center hero: Giant maneuver arrow + distance + target road
            if (!snapshot.isActive) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "HUD 待命中",
                        color = Color(0xFF00E5FF),
                        fontSize = 40.sp,
                        fontWeight = FontWeight.Black
                    )
                    Text(
                        text = "開啟 Google Maps 導航後自動投影車道與高架引導",
                        color = Color(0xFF94A3B8),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(22.dp)
                    ) {
                        HudManeuverVector(
                            maneuver = snapshot.maneuver,
                            color = urgencyColor,
                            modifier = Modifier.size(116.dp)
                        )

                        if (snapshot.distanceNumber.isNotEmpty()) {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    text = snapshot.distanceNumber,
                                    color = urgencyColor,
                                    fontSize = 76.sp,
                                    fontWeight = FontWeight.Black,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                    lineHeight = 78.sp
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = snapshot.distanceUnit,
                                    color = Color(0xFFE2E8F0),
                                    fontSize = 28.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(bottom = 12.dp)
                                )
                            }
                        }
                    }

                    if (snapshot.targetRoadName.isNotBlank()) {
                        Text(
                            text = snapshot.targetRoadName,
                            color = Color.White,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }

                    snapshot.nextManeuver?.let { chained ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .border(1.5.dp, Color(0xFF475569), RoundedCornerShape(12.dp))
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "接著",
                                color = Color(0xFFCBD5E1),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                            HudManeuverVector(
                                maneuver = chained,
                                color = Color(0xFF00E5FF),
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }

                    // Strict Fallback lane guidance strip (completely hidden when lanes == null)
                    snapshot.lanes?.let { lanes ->
                        Spacer(modifier = Modifier.height(8.dp))
                        HudLaneGuidanceStrip(lanes = lanes)
                    }
                }
            }

            // Bottom strip: Live speed + subtle tap-to-exit hint
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (snapshot.currentSpeedKmh > 0) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = snapshot.currentSpeedKmh.toString(),
                            color = Color.White,
                            fontSize = 44.sp,
                            fontWeight = FontWeight.Black,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "km/h",
                            color = Color(0xFF94A3B8),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                }
                Text(
                    text = "輕觸畫面任意處返回導航",
                    color = Color(0xFF475569),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun HudLaneGuidanceStrip(lanes: List<LaneSlot>) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .border(1.5.dp, Color(0xFF1E293B), RoundedCornerShape(18.dp))
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        lanes.forEach { slot ->
            val laneColor = if (slot.isRecommended) Color(0xFF00F0FF) else Color(0xFF334155)
            val borderColor = if (slot.isRecommended) Color(0xFF00F0FF) else Color.Transparent
            val primaryDirection = slot.allowedDirections.firstOrNull() ?: ManeuverType.STRAIGHT
            Box(
                modifier = Modifier
                    .size(width = 56.dp, height = 74.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .border(
                        width = if (slot.isRecommended) 2.5.dp else 0.dp,
                        color = borderColor,
                        shape = RoundedCornerShape(12.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                HudManeuverVector(
                    maneuver = primaryDirection,
                    color = laneColor,
                    modifier = Modifier.size(44.dp)
                )
            }
        }
    }
}

@Composable
private fun HudManeuverVector(
    maneuver: ManeuverType,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokeWidth = (w * 0.14f).coerceAtLeast(4f)
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)

        val shaft = Path()
        val head = Path()
        when (maneuver) {
            ManeuverType.LEFT -> {
                shaft.moveTo(w * 0.62f, h * 0.86f)
                shaft.lineTo(w * 0.62f, h * 0.40f)
                shaft.lineTo(w * 0.22f, h * 0.40f)
                head.moveTo(w * 0.38f, h * 0.22f)
                head.lineTo(w * 0.18f, h * 0.40f)
                head.lineTo(w * 0.38f, h * 0.58f)
            }
            ManeuverType.RIGHT -> {
                shaft.moveTo(w * 0.38f, h * 0.86f)
                shaft.lineTo(w * 0.38f, h * 0.40f)
                shaft.lineTo(w * 0.78f, h * 0.40f)
                head.moveTo(w * 0.62f, h * 0.22f)
                head.lineTo(w * 0.82f, h * 0.40f)
                head.lineTo(w * 0.62f, h * 0.58f)
            }
            ManeuverType.SLIGHT_LEFT, ManeuverType.EXIT_LEFT, ManeuverType.MERGE_LEFT -> {
                shaft.moveTo(w * 0.64f, h * 0.86f)
                shaft.lineTo(w * 0.64f, h * 0.54f)
                shaft.lineTo(w * 0.28f, h * 0.20f)
                head.moveTo(w * 0.26f, h * 0.42f)
                head.lineTo(w * 0.26f, h * 0.18f)
                head.lineTo(w * 0.50f, h * 0.18f)
            }
            ManeuverType.SLIGHT_RIGHT, ManeuverType.EXIT_RIGHT, ManeuverType.MERGE_RIGHT -> {
                shaft.moveTo(w * 0.36f, h * 0.86f)
                shaft.lineTo(w * 0.36f, h * 0.54f)
                shaft.lineTo(w * 0.72f, h * 0.20f)
                head.moveTo(w * 0.74f, h * 0.42f)
                head.lineTo(w * 0.74f, h * 0.18f)
                head.lineTo(w * 0.50f, h * 0.18f)
            }
            ManeuverType.U_TURN -> {
                shaft.moveTo(w * 0.68f, h * 0.86f)
                shaft.lineTo(w * 0.68f, h * 0.34f)
                shaft.quadraticBezierTo(w * 0.50f, h * 0.10f, w * 0.32f, h * 0.34f)
                shaft.lineTo(w * 0.32f, h * 0.64f)
                head.moveTo(w * 0.18f, h * 0.50f)
                head.lineTo(w * 0.32f, h * 0.68f)
                head.lineTo(w * 0.46f, h * 0.50f)
            }
            ManeuverType.STRAIGHT, ManeuverType.UNKNOWN -> {
                shaft.moveTo(w * 0.50f, h * 0.86f)
                shaft.lineTo(w * 0.50f, h * 0.20f)
                head.moveTo(w * 0.30f, h * 0.38f)
                head.lineTo(w * 0.50f, h * 0.16f)
                head.lineTo(w * 0.70f, h * 0.38f)
            }
        }
        drawPath(path = shaft, color = color, style = stroke)
        drawPath(path = head, color = color, style = stroke)
    }
}
