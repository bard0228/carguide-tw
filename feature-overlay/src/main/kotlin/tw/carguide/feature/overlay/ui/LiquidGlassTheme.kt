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
    pageBackgroundTop = Color(0xFFF0F3F8),
    pageBackgroundBottom = Color(0xFFEAE8E3),
    ambientOrbOne = Color(0x38D5DEE8),
    ambientOrbTwo = Color(0x30DEDBD2),
    ambientOrbThree = Color(0x2CD6E0DE),
    glassSurfaceTop = Color(0x8FFFFFFF),
    glassSurfaceBottom = Color(0x8FFFFFFF),
    overlayCardTop = Color(0xD9F7F9FC),
    overlayCardBottom = Color(0xD9F7F9FC),
    specularTopSheen = Color(0xB3FFFFFF),
    specularBottomSheen = Color(0x140F172A),
    glassBorder = Color(0x1A0F172A),
    glassHighlightBorder = Color(0xB3FFFFFF),
    innerChipSurface = Color(0x52FFFFFF),
    innerChipBorder = Color(0x1A0F172A),
    textPrimary = Color(0xFF1E293B),
    textSecondary = Color(0xFF475569),
    textMuted = Color(0xFF788596),
    accentPrimary = Color(0xFF4A6B82),
    accentCalm = Color(0xFF4A6B82),
    accentPrepare = Color(0xFFB87A3D),
    accentImminent = Color(0xFFB84A4A),
    elevatedBadgeBg = Color(0xFF4D726D),
    elevatedBadgeContent = Color(0xFFFFFFFF),
    surfaceBadgeBg = Color(0xFF9C6D41),
    surfaceBadgeContent = Color(0xFFFFFFFF),
    stayElevatedBadgeBg = Color(0xFF4A6B82),
    stayElevatedBadgeContent = Color(0xFFFFFFFF),
    hotfixBadgeBg = Color(0xFF5C6784),
    hotfixBadgeContent = Color(0xFFFFFFFF),
    statusReadyBg = Color(0x1F4D726D),
    statusReadyContent = Color(0xFF3F615C),
    statusWarnBg = Color(0x1FB87A3D),
    statusWarnContent = Color(0xFF9C6D41)
)

val DarkLiquidGlassPalette = LiquidGlassPalette(
    isDark = true,
    pageBackgroundTop = Color(0xFF12161F),
    pageBackgroundBottom = Color(0xFF171B24),
    ambientOrbOne = Color(0x283B4859),
    ambientOrbTwo = Color(0x243F4654),
    ambientOrbThree = Color(0x20354745),
    glassSurfaceTop = Color(0x7A212733),
    glassSurfaceBottom = Color(0x7A212733),
    overlayCardTop = Color(0xCC1B202B),
    overlayCardBottom = Color(0xCC1B202B),
    specularTopSheen = Color(0x2EFFFFFF),
    specularBottomSheen = Color(0x1A000000),
    glassBorder = Color(0x24FFFFFF),
    glassHighlightBorder = Color(0x52FFFFFF),
    innerChipSurface = Color(0x1FFFFFFF),
    innerChipBorder = Color(0x24FFFFFF),
    textPrimary = Color(0xFFF1F5F9),
    textSecondary = Color(0xFFCBD5E1),
    textMuted = Color(0xFF8B97A8),
    accentPrimary = Color(0xFF6B8EA8),
    accentCalm = Color(0xFF6B8EA8),
    accentPrepare = Color(0xFFD19A5A),
    accentImminent = Color(0xFFD66A6A),
    elevatedBadgeBg = Color(0xFF567D77),
    elevatedBadgeContent = Color(0xFFFFFFFF),
    surfaceBadgeBg = Color(0xFFA87B4F),
    surfaceBadgeContent = Color(0xFFFFFFFF),
    stayElevatedBadgeBg = Color(0xFF5E7E96),
    stayElevatedBadgeContent = Color(0xFFFFFFFF),
    hotfixBadgeBg = Color(0xFF6B7694),
    hotfixBadgeContent = Color(0xFFFFFFFF),
    statusReadyBg = Color(0x29567D77),
    statusReadyContent = Color(0xFF8FB5AE),
    statusWarnBg = Color(0x29D19A5A),
    statusWarnContent = Color(0xFFD19A5A)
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
 * Low-saturation Morandi mist backdrop (`#F0F3F8` / `#EAE8E3` in Light mode)
 * with whisper-soft neutral depth so clear optical glass cards remain the visual focus.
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
                center = Offset(size.width * 0.16f, size.height * 0.18f),
                radius = size.width * 0.68f
            ),
            radius = size.width * 0.68f,
            center = Offset(size.width * 0.16f, size.height * 0.18f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(palette.ambientOrbTwo, Color.Transparent),
                center = Offset(size.width * 0.88f, size.height * 0.62f),
                radius = size.width * 0.64f
            ),
            radius = size.width * 0.64f,
            center = Offset(size.width * 0.88f, size.height * 0.62f)
        )
    }
}

/**
 * Single-layer crisp optical refraction Liquid Glass surface (matching `liquid-glass-ui`):
 * - Clean single-tint translucent fill (no multi-stop color gradients)
 * - Optical lens bevel: crisp `0.7` top specular edge + subtle inner refraction rim
 * - Crisp `0.5.dp` outer slate hairline (`rgba(15,23,42,0.10)`)
 */
fun Modifier.liquidGlassSurface(
    palette: LiquidGlassPalette,
    shape: Shape = RoundedCornerShape(24.dp),
    cornerRadiusDp: Dp = 24.dp,
    isOverlay: Boolean = false,
    elevation: Dp = 10.dp,
    surfaceAlphaOverride: Float? = null
): Modifier {
    val baseColor = if (isOverlay) palette.overlayCardTop else palette.glassSurfaceTop
    val resolvedBg = if (surfaceAlphaOverride != null) {
        baseColor.copy(alpha = surfaceAlphaOverride.coerceIn(0.25f, 1.0f))
    } else {
        baseColor
    }
    return this
        .shadow(
            elevation = elevation,
            shape = shape,
            ambientColor = Color.Black.copy(alpha = if (palette.isDark) 0.34f else 0.06f),
            spotColor = Color.Black.copy(alpha = if (palette.isDark) 0.40f else 0.08f)
        )
        .clip(shape)
        .background(resolvedBg)
    .drawWithContent {
        val radiusPx = minOf(cornerRadiusDp.toPx(), minOf(size.width, size.height) / 2f)
        val inset1 = 1.dp.toPx()
        val inset2 = 2.2.dp.toPx()
        // Outer optical refraction bevel (top-bright specular rim, bottom-subtle depth)
        drawRoundRect(
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to palette.glassHighlightBorder,
                    0.22f to Color.Transparent,
                    0.78f to Color.Transparent,
                    1.0f to palette.specularBottomSheen
                )
            ),
            topLeft = Offset(inset1, inset1),
            size = Size(
                (size.width - inset1 * 2f).coerceAtLeast(0f),
                (size.height - inset1 * 2f).coerceAtLeast(0f)
            ),
            cornerRadius = CornerRadius((radiusPx - inset1).coerceAtLeast(0f)),
            style = Stroke(width = 1.25.dp.toPx())
        )
        // Secondary inner lens refraction line simulating curved 36px optical displacement
        drawRoundRect(
            color = palette.specularTopSheen.copy(alpha = if (palette.isDark) 0.14f else 0.42f),
            topLeft = Offset(inset2, inset2),
            size = Size(
                (size.width - inset2 * 2f).coerceAtLeast(0f),
                (size.height - inset2 * 2f).coerceAtLeast(0f)
            ),
            cornerRadius = CornerRadius((radiusPx - inset2).coerceAtLeast(0f)),
            style = Stroke(width = 0.75.dp.toPx())
        )
        drawContent()
    }
    .border(
        width = 0.5.dp,
        color = palette.glassBorder,
        shape = shape
    )
}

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
