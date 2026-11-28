package tw.carguide.feature.overlay.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tw.carguide.core.model.DistanceUrgencyTier
import tw.carguide.core.model.ThemeMode

/**
 * Liquid Glass Design Tokens supporting switchable Light & Dark modes.
 * - Light: Low-saturation luminous mist + soft ambient Morandi light orbs + translucent glass cards
 *   with bright top specular refraction rim and crisp slate hairline border.
 * - Dark: Deep obsidian backdrop + subtle cyan/indigo ambient glow + dark frosted glass with
 *   specular rim and high-contrast driving accents.
 */
@Immutable
data class LiquidGlassPalette(
    val isDark: Boolean,
    val pageBackgroundTop: Color,
    val pageBackgroundBottom: Color,
    val ambientOrbOne: Color,
    val ambientOrbTwo: Color,
    val ambientOrbThree: Color,
    val glassSurfaceTop: Color,
    val glassSurfaceBottom: Color,
    val overlayCardTop: Color,
    val overlayCardBottom: Color,
    val specularTopSheen: Color,
    val specularBottomSheen: Color,
    val glassBorder: Color,
    val glassHighlightBorder: Color,
    val innerChipSurface: Color,
    val innerChipBorder: Color,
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
    val hotfixBadgeBg: Color,
    val hotfixBadgeContent: Color,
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
    pageBackgroundTop = Color(0xFFE7EFFA),
    pageBackgroundBottom = Color(0xFFDCE6F4),
    ambientOrbOne = Color(0x8C7CB9F7),
    ambientOrbTwo = Color(0x7AA5B4FC),
    ambientOrbThree = Color(0x6B6EE7D8),
    glassSurfaceTop = Color(0x9EFFFFFF),
    glassSurfaceBottom = Color(0x66F1F6FD),
    overlayCardTop = Color(0xC9FFFFFF),
    overlayCardBottom = Color(0xADEEF4FC),
    specularTopSheen = Color(0xB8FFFFFF),
    specularBottomSheen = Color(0x2EFFFFFF),
    glassBorder = Color(0x2E0F172A),
    glassHighlightBorder = Color(0xEBFFFFFF),
    innerChipSurface = Color(0x66FFFFFF),
    innerChipBorder = Color(0x240F172A),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF334155),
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
    hotfixBadgeBg = Color(0xFF4F46E5),
    hotfixBadgeContent = Color(0xFFFFFFFF),
    statusReadyBg = Color(0x290D9488),
    statusReadyContent = Color(0xFF0F766E),
    statusWarnBg = Color(0x29D97706),
    statusWarnContent = Color(0xFFB45309)
)

val DarkLiquidGlassPalette = LiquidGlassPalette(
    isDark = true,
    pageBackgroundTop = Color(0xFF080E1A),
    pageBackgroundBottom = Color(0xFF10192D),
    ambientOrbOne = Color(0x6B0284C7),
    ambientOrbTwo = Color(0x5E4F46E5),
    ambientOrbThree = Color(0x4D0D9488),
    glassSurfaceTop = Color(0x8C1E293B),
    glassSurfaceBottom = Color(0x5E0F172A),
    overlayCardTop = Color(0xC9131C2E),
    overlayCardBottom = Color(0xB30B1220),
    specularTopSheen = Color(0x3DFFFFFF),
    specularBottomSheen = Color(0x14FFFFFF),
    glassBorder = Color(0x2EFFFFFF),
    glassHighlightBorder = Color(0x70FFFFFF),
    innerChipSurface = Color(0x29FFFFFF),
    innerChipBorder = Color(0x2EFFFFFF),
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
    hotfixBadgeBg = Color(0xFF6366F1),
    hotfixBadgeContent = Color(0xFFFFFFFF),
    statusReadyBg = Color(0x3310B981),
    statusReadyContent = Color(0xFF34D399),
    statusWarnBg = Color(0x33F59E0B),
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
 * Ambient luminous Morandi orbs painted behind Liquid Glass panels so translucent glass cards
 * exhibit visible optical depth and color frosting in both Light and Dark themes.
 */
@Composable
fun LiquidGlassAmbientBackdrop(
    modifier: Modifier = Modifier
) {
    val palette = LocalLiquidGlassPalette.current
    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(palette.pageBackgroundTop, palette.pageBackgroundBottom)
            )
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(palette.ambientOrbOne, Color.Transparent),
                center = Offset(size.width * 0.14f, size.height * 0.14f),
                radius = size.width * 0.72f
            ),
            radius = size.width * 0.72f,
            center = Offset(size.width * 0.14f, size.height * 0.14f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(palette.ambientOrbTwo, Color.Transparent),
                center = Offset(size.width * 0.90f, size.height * 0.42f),
                radius = size.width * 0.68f
            ),
            radius = size.width * 0.68f,
            center = Offset(size.width * 0.90f, size.height * 0.42f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(palette.ambientOrbThree, Color.Transparent),
                center = Offset(size.width * 0.25f, size.height * 0.84f),
                radius = size.width * 0.64f
            ),
            radius = size.width * 0.64f,
            center = Offset(size.width * 0.25f, size.height * 0.84f)
        )
    }
}

/**
 * Single-layer translucent Liquid Glass surface with:
 * - Semi-transparent vertical glass tint
 * - Luminous inner top-bevel specular sheen (optical refraction feel)
 * - Crisp outer hairline rim
 */
fun Modifier.liquidGlassSurface(
    palette: LiquidGlassPalette,
    shape: Shape = RoundedCornerShape(24.dp),
    cornerRadiusDp: Dp = 24.dp,
    isOverlay: Boolean = false,
    elevation: Dp = 10.dp
): Modifier = this
    .shadow(
        elevation = elevation,
        shape = shape,
        ambientColor = Color.Black.copy(alpha = if (palette.isDark) 0.42f else 0.10f),
        spotColor = Color.Black.copy(alpha = if (palette.isDark) 0.50f else 0.12f)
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
    .drawWithContent {
        // Subtle top luminous caustic sheen simulating curved glass refraction
        val radiusPx = minOf(cornerRadiusDp.toPx(), minOf(size.width, size.height) / 2f)
        drawRoundRect(
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to palette.specularTopSheen,
                    0.28f to Color.Transparent,
                    0.82f to Color.Transparent,
                    1.0f to palette.specularBottomSheen
                )
            ),
            cornerRadius = CornerRadius(radiusPx, radiusPx)
        )
        // Inner luminous bevel rim
        drawRoundRect(
            brush = Brush.verticalGradient(
                colors = listOf(palette.glassHighlightBorder, Color.Transparent, palette.specularBottomSheen)
            ),
            topLeft = Offset(1.dp.toPx(), 1.dp.toPx()),
            size = Size(
                (size.width - 2.dp.toPx()).coerceAtLeast(0f),
                (size.height - 2.dp.toPx()).coerceAtLeast(0f)
            ),
            cornerRadius = CornerRadius((radiusPx - 1.dp.toPx()).coerceAtLeast(0f)),
            style = Stroke(width = 1.dp.toPx())
        )
        drawContent()
    }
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
