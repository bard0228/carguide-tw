package tw.carguide.feature.overlay.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import tw.carguide.core.model.DisplayMode
import tw.carguide.core.model.DistanceUrgencyTier
import tw.carguide.core.model.GuidanceEvent
import tw.carguide.core.model.LaneSlot
import tw.carguide.core.model.ManeuverType
import tw.carguide.core.model.NavigationUiState
import tw.carguide.core.model.RoadElevationIntent

private enum class OverlayVisualKind {
    STANDBY,
    COLLAPSED_PILL,
    EXPANDED_CARD
}

private data class OverlayRenderKey(
    val kind: OverlayVisualKind,
    val hasElevation: Boolean,
    val hasBranches: Boolean,
    val laneCount: Int
) {
    companion object {
        fun from(state: NavigationUiState): OverlayRenderKey {
            val event = state.activeEvent
            if (!state.isNavigating || event == null || state.displayMode == DisplayMode.HIDDEN) {
                return OverlayRenderKey(OverlayVisualKind.STANDBY, false, false, 0)
            }
            if (state.displayMode == DisplayMode.COLLAPSED_PILL) {
                return OverlayRenderKey(OverlayVisualKind.COLLAPSED_PILL, false, false, 0)
            }
            return OverlayRenderKey(
                kind = OverlayVisualKind.EXPANDED_CARD,
                hasElevation = event.elevationIntent != RoadElevationIntent.UNKNOWN,
                hasBranches = (event.junctionBranches?.size ?: 0) >= 2,
                laneCount = event.lanes?.size ?: 0
            )
        }
    }
}

/**
 * Single-window clickable Liquid Glass Compose overlay (Ticket #1-#6).
 *
 * - Enforces sequential two-phase choreography for ALL state/size switches:
 *   1. Full collapse of current card/pill to scale 0 at TopCenter
 *   2. Swap to target state
 *   3. Jelly spring expand from 0 -> 1 at TopCenter
 * - Live distance/speed updates within the same card shape update in place without re-collapsing.
 */
@Composable
fun GuidanceOverlayCard(
    uiState: NavigationUiState,
    onToggleCollapse: () -> Unit,
    onCloseOverlay: () -> Unit,
    onVerticalDrag: (Float) -> Unit,
    modifier: Modifier = Modifier,
    expandedCardWidthDp: androidx.compose.ui.unit.Dp = androidx.compose.ui.unit.Dp.Unspecified,
    onOpenHud: (() -> Unit)? = null
) {
    val palette = LocalLiquidGlassPalette.current
    val targetKey = OverlayRenderKey.from(uiState)

    var displayedState by remember { mutableStateOf(uiState) }
    var displayedKey by remember { mutableStateOf(targetKey) }
    val scaleAnim = remember { Animatable(1f) }
    val alphaAnim = remember { Animatable(1f) }

    if (targetKey == displayedKey) {
        displayedState = uiState
    }

    LaunchedEffect(targetKey) {
        if (targetKey == displayedKey) return@LaunchedEffect
        // Phase 1: Fully collapse current card/pill to 0 (1.5x faster)
        coroutineScope {
            launch {
                scaleAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 145, easing = FastOutLinearInEasing)
                )
            }
            launch {
                alphaAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 120, easing = FastOutLinearInEasing)
                )
            }
        }
        // Swap to new state once completely collapsed
        displayedKey = targetKey
        displayedState = uiState
        // Phase 2: Expand new card/pill from 0 with refined subtle jelly bounce
        coroutineScope {
            launch {
                alphaAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 145)
                )
            }
            launch {
                scaleAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = 0.64f,
                        stiffness = 315f
                    )
                )
            }
        }
    }

    val renderState = displayedState
    val renderEvent = renderState.activeEvent

    Box(
        modifier = modifier
            .pointerInput(Unit) {
                detectVerticalDragGestures { _, dragAmount ->
                    onVerticalDrag(dragAmount)
                }
            }
            .graphicsLayer {
                scaleX = scaleAnim.value.coerceAtLeast(0.001f)
                scaleY = scaleAnim.value.coerceAtLeast(0.001f)
                alpha = alphaAnim.value
                transformOrigin = TransformOrigin(0.5f, 0f)
            },
        contentAlignment = Alignment.TopCenter
    ) {
        when (displayedKey.kind) {
            OverlayVisualKind.STANDBY -> {
                StandbyPill(
                    isListenerConnected = renderState.isListenerConnected,
                    onCloseOverlay = onCloseOverlay,
                    onVerticalDrag = onVerticalDrag
                )
            }

            OverlayVisualKind.COLLAPSED_PILL -> {
                if (renderEvent != null) {
                    CollapsedGuidancePill(
                        event = renderEvent,
                        urgencyColor = palette.urgencyColor(renderEvent.urgencyTier),
                        isStaleFallback = renderState.isStaleFallback,
                        onExpand = onToggleCollapse,
                        onCloseOverlay = onCloseOverlay
                    )
                }
            }

            OverlayVisualKind.EXPANDED_CARD -> {
                if (renderEvent != null) {
                    ExpandedGuidanceCard(
                        event = renderEvent,
                        urgencyColor = palette.urgencyColor(renderEvent.urgencyTier),
                        onCollapse = onToggleCollapse,
                        onCloseOverlay = onCloseOverlay,
                        cardWidthDp = expandedCardWidthDp,
                        onOpenHud = onOpenHud
                    )
                }
            }
        }
    }
}

@Composable
private fun StandbyPill(
    isListenerConnected: Boolean,
    onCloseOverlay: () -> Unit,
    onVerticalDrag: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalLiquidGlassPalette.current
    Row(
        modifier = modifier
            .pointerInput(Unit) {
                detectVerticalDragGestures { _, dragAmount -> onVerticalDrag(dragAmount) }
            }
            .liquidGlassSurface(
                palette = palette,
                shape = RoundedCornerShape(999.dp),
                cornerRadiusDp = 999.dp,
                isOverlay = true,
                elevation = 8.dp
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (isListenerConnected) palette.elevatedBadgeBg else palette.accentPrepare)
        )
        Text(
            text = if (isListenerConnected) "導航待命中" else "通知服務未連線",
            color = palette.textPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.2).sp
        )
        CompactActionButton(
            label = "關閉",
            onClick = onCloseOverlay
        )
    }
}

@Composable
private fun CollapsedGuidancePill(
    event: GuidanceEvent,
    urgencyColor: Color,
    isStaleFallback: Boolean,
    onExpand: () -> Unit,
    onCloseOverlay: () -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    val (distNum, distUnit) = event.formattedDistance()

    Row(
        modifier = Modifier
            .liquidGlassSurface(
                palette = palette,
                shape = RoundedCornerShape(999.dp),
                cornerRadiusDp = 999.dp,
                isOverlay = true,
                elevation = 10.dp
            )
            .glassClickable(onClick = onExpand)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(urgencyColor.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            ManeuverArrowIcon(
                maneuver = event.maneuver,
                tint = urgencyColor,
                modifier = Modifier.size(16.dp)
            )
        }

        if (event.distanceMeters > 0) {
            Text(
                text = "$distNum$distUnit",
                color = palette.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
        }

        if (event.currentSpeedKmh > 0) {
            Text(
                text = "${event.currentSpeedKmh} km/h",
                color = palette.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
        }

        if (isStaleFallback) {
            Text(
                text = "待更新",
                color = palette.textMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        } else if (event.elevationIntent != RoadElevationIntent.UNKNOWN) {
            ElevationBadge(intent = event.elevationIntent, compact = true)
        }

        CompactVisualChip(label = "展開")
        CompactActionButton(label = "×", onClick = onCloseOverlay)
    }
}

@Composable
private fun ExpandedGuidanceCard(
    event: GuidanceEvent,
    urgencyColor: Color,
    onCollapse: () -> Unit,
    onCloseOverlay: () -> Unit,
    cardWidthDp: androidx.compose.ui.unit.Dp = androidx.compose.ui.unit.Dp.Unspecified,
    onOpenHud: (() -> Unit)? = null
) {
    val palette = LocalLiquidGlassPalette.current
    val (distNum, distUnit) = event.formattedDistance()

    Column(
        modifier = Modifier
            .then(
                if (cardWidthDp != androidx.compose.ui.unit.Dp.Unspecified) {
                    Modifier.width(cardWidthDp)
                } else {
                    Modifier.fillMaxWidth()
                }
            )
            .liquidGlassSurface(
                palette = palette,
                shape = RoundedCornerShape(24.dp),
                cornerRadiusDp = 24.dp,
                isOverlay = true,
                elevation = 14.dp
            )
            .glassClickable(onClick = onCollapse)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        // Top strip: compact badges on left, speed limit + HUD + 收合 + × on right
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(20.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(palette.textMuted.copy(alpha = 0.35f))
                )
                if (event.elevationIntent != RoadElevationIntent.UNKNOWN) {
                    ElevationBadge(intent = event.elevationIntent, compact = true)
                }
                if (event.isHotfixMatched) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(palette.hotfixBadgeBg)
                            .padding(horizontal = 7.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "HOTFIX",
                            color = palette.hotfixBadgeContent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.4.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                // Pure OSM Speed Limit badge (Strictly hidden when null)
                event.osmSpeedLimitKmh?.let { limit ->
                    OsmSpeedLimitBadge(limitKmh = limit)
                }
                if (onOpenHud != null) {
                    CompactActionButton(label = "HUD", onClick = onOpenHud)
                }
                CompactVisualChip(label = "收合")
                CompactActionButton(label = "×", onClick = onCloseOverlay)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Main maneuver arrow + distance + road name + live speed
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(urgencyColor.copy(alpha = if (palette.isDark) 0.22f else 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                ManeuverArrowIcon(
                    maneuver = event.maneuver,
                    tint = urgencyColor,
                    modifier = Modifier.size(34.dp)
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (event.distanceMeters > 0) {
                        Text(
                            text = distNum,
                            color = if (event.urgencyTier == DistanceUrgencyTier.IMMINENT) {
                                urgencyColor
                            } else {
                                palette.textPrimary
                            },
                            fontSize = 32.sp,
                            fontWeight = FontWeight.ExtraBold,
                            lineHeight = 34.sp,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                        Text(
                            text = distUnit,
                            color = palette.textSecondary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                    }

                    event.chainedManeuver?.let { nextTurn ->
                        Row(
                            modifier = Modifier
                                .padding(start = 4.dp, bottom = 4.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(palette.innerChipSurface)
                                .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(999.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "接著",
                                color = palette.textSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            ManeuverArrowIcon(
                                maneuver = nextTurn,
                                tint = palette.accentPrimary,
                                modifier = Modifier.size(13.dp),
                                strokeRatio = 0.16f
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = buildAnnotatedString {
                        if (event.roadPrefix.isNotBlank()) {
                            withStyle(SpanStyle(color = palette.textMuted, fontWeight = FontWeight.Medium)) {
                                append(event.roadPrefix)
                                append(" ")
                            }
                        }
                        withStyle(SpanStyle(color = palette.textPrimary, fontWeight = FontWeight.Bold)) {
                            append(event.targetRoadName.ifBlank { "前方路口" })
                        }
                    },
                    fontSize = 18.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (event.currentSpeedKmh > 0) {
                Column(
                    horizontalAlignment = Alignment.End,
                    modifier = Modifier.padding(start = 8.dp)
                ) {
                    Text(
                        text = event.currentSpeedKmh.toString(),
                        color = palette.textPrimary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                    Text(
                        text = "km/h",
                        color = palette.textMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Hybrid Dual-Track Simulated Junction Preview (Track A: Elevated/Surface signboard + Track B: OSM branch Canvas)
        if (event.elevationIntent != RoadElevationIntent.UNKNOWN ||
            (event.junctionBranches?.size ?: 0) >= 2
        ) {
            Spacer(modifier = Modifier.height(10.dp))
            SimulatedJunctionPreview(
                event = event,
                urgencyColor = urgencyColor
            )
        }

        // Verified OSM / Hotfix / Option-B Lane Guidance Strip (Strictly hidden when event.lanes == null)
        event.lanes?.takeIf { it.isNotEmpty() }?.let { lanes ->
            Spacer(modifier = Modifier.height(10.dp))
            if (event.isLaneInferredFromCount) {
                Text(
                    text = "依 OSM 總車道數推估",
                    color = palette.textMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(bottom = 3.dp)
                )
            }
            LaneGuidanceStrip(lanes = lanes)
        }

        // Three-tier urgency progress track
        if (event.distanceMeters > 0) {
            Spacer(modifier = Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(palette.innerChipSurface)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(event.distanceProgressRatio())
                        .height(4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(urgencyColor)
                )
            }
        }
    }
}

@Composable
fun LaneGuidanceStrip(
    lanes: List<LaneSlot>,
    modifier: Modifier = Modifier
) {
    val palette = LocalLiquidGlassPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.innerChipSurface)
            .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        lanes.forEach { slot ->
            val primaryDir = slot.allowedDirections.firstOrNull { it != ManeuverType.UNKNOWN }
                ?: ManeuverType.STRAIGHT
            val activeBg = if (slot.isRecommended) {
                palette.accentPrimary.copy(alpha = if (palette.isDark) 0.30f else 0.16f)
            } else {
                Color.Transparent
            }
            val arrowTint = if (slot.isRecommended) {
                palette.accentPrimary
            } else {
                palette.textMuted.copy(alpha = 0.42f)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(activeBg)
                    .then(
                        if (slot.isRecommended) {
                            Modifier.border(
                                width = 1.dp,
                                color = palette.accentPrimary.copy(alpha = 0.7f),
                                shape = RoundedCornerShape(10.dp)
                            )
                        } else {
                            Modifier
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                ManeuverArrowIcon(
                    maneuver = primaryDir,
                    tint = arrowTint,
                    modifier = Modifier.size(22.dp),
                    strokeRatio = 0.14f
                )
            }
        }
    }
}

@Composable
private fun OsmSpeedLimitBadge(limitKmh: Int) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(Color.White)
            .border(2.5.dp, Color(0xFFDC2626), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = limitKmh.toString(),
            color = Color(0xFF0F172A),
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            style = TextStyle(fontFeatureSettings = "tnum")
        )
    }
}

@Composable
fun ElevationBadge(
    intent: RoadElevationIntent,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    val palette = LocalLiquidGlassPalette.current
    val (label, bg, content) = when (intent) {
        RoadElevationIntent.ELEVATED_RAMP -> Triple(
            if (compact) "上高架" else "上高架 / 匝道",
            palette.elevatedBadgeBg,
            palette.elevatedBadgeContent
        )
        RoadElevationIntent.SURFACE_ROAD -> Triple(
            if (compact) "走平面" else "走平面 / 橋下",
            palette.surfaceBadgeBg,
            palette.surfaceBadgeContent
        )
        RoadElevationIntent.STAY_ELEVATED -> Triple(
            if (compact) "續高架" else "維持高架主線",
            palette.stayElevatedBadgeBg,
            palette.stayElevatedBadgeContent
        )
        RoadElevationIntent.UNKNOWN -> return
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = if (compact) 8.dp else 10.dp, vertical = 4.dp)
    ) {
        Text(
            text = label,
            color = content,
            fontSize = if (compact) 11.sp else 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.2.sp
        )
    }
}

@Composable
private fun CompactVisualChip(label: String) {
    val palette = LocalLiquidGlassPalette.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(palette.innerChipSurface)
            .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(999.dp))
            .padding(horizontal = 9.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = palette.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun CompactActionButton(
    label: String,
    onClick: () -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    val isCloseIcon = label == "×"
    Box(
        modifier = Modifier
            .then(if (isCloseIcon) Modifier.size(26.dp) else Modifier)
            .clip(RoundedCornerShape(999.dp))
            .background(palette.innerChipSurface)
            .border(0.5.dp, palette.innerChipBorder, RoundedCornerShape(999.dp))
            .glassClickable(onClick = onClick)
            .then(
                if (isCloseIcon) Modifier else Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = palette.textSecondary,
            fontSize = if (isCloseIcon) 14.sp else 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false
        )
    }
}
