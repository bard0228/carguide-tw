package tw.carguide.feature.overlay.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tw.carguide.core.model.DistanceUrgencyTier
import tw.carguide.core.model.ThemeMode

/**
 * Liquid Glass Design Tokens supporting switchable Light & Dark modes.
 * - Light: Low-saturation cool mist (#F0F3F8) + luminous optical glass + hairline slate edge.
 * - Dark: Deep obsidian frosted glass + Morandi muted neutrals + high-contrast driving accents.
 */
@Immutable
data class LiquidGlassPalette(
    val isDark: Boolean,
    val pageBackgroundTop: Color,
    val pageBackgroundBottom: Color,
    val ambientGlowPrimary: Color,
    val ambientGlowSecondary: Color,
    val glassSurfaceTop: Color,
    val glassSurfaceBottom: Color,
    val overlayCardTop: Color,
    val overlayCardBottom: Color,
    val glassBorder: Color,
    val glassHighlightBorder: Color,
    val innerChipSurface: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accentPrimary: Color,
    val accentCalm: Color,
    val accentPrepare: Color,
    val accentImminent: Color,
    val elevatedBadgeBg: Color,
    val elevatedBadgeContent: Color,
    val surfaceBadgeBg: Color,
    val surfaceBadgeContent: Color,
    val stayElevatedBadgeBg: Color,
    val stayElevatedBadgeContent: Color,
    val statusReadyBg: Color,
    val statusReadyContent: Color,
    val statusWarnBg: Color,
    val statusWarnContent: Color
) {
    fun urgencyColor(tier: DistanceUrgencyTier): Color = when (tier) {
        DistanceUrgencyTier.CALM -> accentCalm
        DistanceUrgencyTier.PREPARE -> accentPrepare
        DistanceUrgencyTier.IMMINENT -> accentImminent
    }
}

val LightLiquidGlassPalette = LiquidGlassPalette(
    isDark = false,
    pageBackgroundTop = Color(0xFFF0F3F8),
    pageBackgroundBottom = Color(0xFFE7ECF4),
    ambientGlowPrimary = Color(0x336482AD),
    ambientGlowSecondary = Color(0x267FA1C3),
    glassSurfaceTop = Color(0xD9FFFFFF),
    glassSurfaceBottom = Color(0xBFF4F7FC),
    overlayCardTop = Color(0xF0FFFFFF),
    overlayCardBottom = Color(0xE8EEF3FA),
    glassBorder = Color(0x1F0F172A),
    glassHighlightBorder = Color(0xCCFFFFFF),
    innerChipSurface = Color(0x140F172A),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF475569),
    textMuted = Color(0xFF64748B),
    accentPrimary = Color(0xFF2563EB),
    accentCalm = Color(0xFF0284C7),
    accentPrepare = Color(0xFFD97706),
    accentImminent = Color(0xFFDC2626),
    elevatedBadgeBg = Color(0xFF0F766E),
    elevatedBadgeContent = Color(0xFFFFFFFF),
    surfaceBadgeBg = Color(0xFFB45309),
    surfaceBadgeContent = Color(0xFFFFFFFF),
    stayElevatedBadgeBg = Color(0xFF1D4ED8),
    stayElevatedBadgeContent = Color(0xFFFFFFFF),
    statusReadyBg = Color(0x1F0D9488),
    statusReadyContent = Color(0xFF0F766E),
    statusWarnBg = Color(0x1FD97706),
    statusWarnContent = Color(0xFFB45309)
)

val DarkLiquidGlassPalette = LiquidGlassPalette(
    isDark = true,
    pageBackgroundTop = Color(0xFF0B1120),
    pageBackgroundBottom = Color(0xFF111827),
    ambientGlowPrimary = Color(0x2E38BDF8),
    ambientGlowSecondary = Color(0x246366F1),
    glassSurfaceTop = Color(0xD91E293B),
    glassSurfaceBottom = Color(0xCC0F172A),
    overlayCardTop = Color(0xF0151E31),
    overlayCardBottom = Color(0xEA0B1220),
    glassBorder = Color(0x33FFFFFF),
    glassHighlightBorder = Color(0x4DFFFFFF),
    innerChipSurface = Color(0x1FFFFFFF),
    textPrimary = Color(0xFFF8FAFC),
    textSecondary = Color(0xFFCBD5E1),
    textMuted = Color(0xFF94A3B8),
    accentPrimary = Color(0xFF38BDF8),
    accentCalm = Color(0xFF38BDF8),
    accentPrepare = Color(0xFFFBBF24),
    accentImminent = Color(0xFFF87171),
    elevatedBadgeBg = Color(0xFF059669),
    elevatedBadgeContent = Color(0xFFFFFFFF),
    surfaceBadgeBg = Color(0xFFD97706),
    surfaceBadgeContent = Color(0xFFFFFFFF),
    stayElevatedBadgeBg = Color(0xFF2563EB),
    stayElevatedBadgeContent = Color(0xFFFFFFFF),
    statusReadyBg = Color(0x2E10B981),
    statusReadyContent = Color(0xFF34D399),
    statusWarnBg = Color(0x2EF59E0B),
    statusWarnContent = Color(0xFFFBBF24)
)

val LocalLiquidGlassPalette = staticCompositionLocalOf { LightLiquidGlassPalette }

@Composable
fun CarGuideTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit
) {
    val palette = if (themeMode == ThemeMode.DARK) DarkLiquidGlassPalette else LightLiquidGlassPalette
    val colorScheme = if (palette.isDark) {
        darkColorScheme(
            primary = palette.accentPrimary,
            background = palette.pageBackgroundTop,
            surface = palette.glassSurfaceTop,
            onPrimary = Color.White,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary
        )
    } else {
        lightColorScheme(
            primary = palette.accentPrimary,
            background = palette.pageBackgroundTop,
            surface = palette.glassSurfaceTop,
            onPrimary = Color.White,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary
        )
    }

    CompositionLocalProvider(LocalLiquidGlassPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}

/**
 * Single-layer frosted Liquid Glass surface with specular vertical gradient and crisp hairline edge.
 */
fun Modifier.liquidGlassSurface(
    palette: LiquidGlassPalette,
    shape: Shape = RoundedCornerShape(24.dp),
    isOverlay: Boolean = false,
    elevation: Dp = 10.dp
): Modifier = this
    .shadow(
        elevation = elevation,
        shape = shape,
        ambientColor = Color.Black.copy(alpha = if (palette.isDark) 0.45f else 0.14f),
        spotColor = Color.Black.copy(alpha = if (palette.isDark) 0.55f else 0.16f)
    )
    .clip(shape)
    .background(
        brush = Brush.verticalGradient(
            colors = if (isOverlay) {
                listOf(palette.overlayCardTop, palette.overlayCardBottom)
            } else {
                listOf(palette.glassSurfaceTop, palette.glassSurfaceBottom)
            }
        )
    )
    .border(
        width = 0.75.dp,
        brush = Brush.verticalGradient(
            colors = listOf(palette.glassHighlightBorder, palette.glassBorder)
        ),
        shape = shape
    )

/**
 * Liquid Glass physical press micro-scale (0.08s -> scale 0.96).
 */
fun Modifier.glassClickable(
    enabled: Boolean = true,
    onClick: () -> Unit
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = tween(durationMillis = 80),
        label = "glassPressScale"
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onClick = onClick
        )
}
