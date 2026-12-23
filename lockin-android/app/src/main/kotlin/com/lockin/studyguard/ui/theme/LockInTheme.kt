package com.lockin.studyguard.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class LockInPalette(
    val isDark: Boolean,
    val canvas: Color,
    val shell: Color,
    val card: Color,
    val ink: Color,
    val inkInv: Color,
    val muted: Color,
    val border: Color,
    val mint: Color,
    val blush: Color,
    val butter: Color,
    val lavender: Color,
    val circleBtn: Color,
    val barMuted: Color,
    val barEmpty: Color,
    val accentOrange: Color = Color(0xFFFF5212),
    val emerald: Color = Color(0xFF10B981),
    val amber: Color = Color(0xFFF59E0B),
    val rose: Color = Color(0xFFE11D48),
)

val LightLockInPalette = LockInPalette(
    isDark = false,
    canvas = Color(0xFFDCE5E3),
    shell = Color(0xFFF6F6F7),
    card = Color(0xFFFFFFFF),
    ink = Color(0xFF15171C),
    inkInv = Color(0xFFFFFFFF),
    muted = Color(0xFF6B7280),
    border = Color(0x1215171C),
    mint = Color(0xFFD6E6E2),
    blush = Color(0xFFFBD4EB),
    butter = Color(0xFFFEE7A0),
    lavender = Color(0xFFDCD4F6),
    circleBtn = Color(0xFFFFFFFF),
    barMuted = Color(0xFFA6CEC4),
    barEmpty = Color(0xFFECEEF0),
)

val DarkLockInPalette = LockInPalette(
    isDark = true,
    canvas = Color(0xFF0B0D12),
    shell = Color(0xFF12151E),
    card = Color(0xFF1A1E2A),
    ink = Color(0xFFF3F4F6),
    inkInv = Color(0xFF11141C),
    muted = Color(0xFF98A2B3),
    border = Color(0x16FFFFFF),
    mint = Color(0xFF192D2A),
    blush = Color(0xFF301C2A),
    butter = Color(0xFF312716),
    lavender = Color(0xFF241F36),
    circleBtn = Color(0x1FFFFFFF),
    barMuted = Color(0xFF4B8F82),
    barEmpty = Color(0xFF242938),
)

val LocalLockInPalette = staticCompositionLocalOf { LightLockInPalette }

private val LockInTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 28.sp,
        letterSpacing = (-0.6).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        letterSpacing = (-0.3).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 15.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 11.sp,
    ),
)

@Composable
fun LockInTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkLockInPalette else LightLockInPalette
    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = palette.ink,
            onPrimary = palette.inkInv,
            background = palette.canvas,
            surface = palette.card,
            onSurface = palette.ink,
            surfaceVariant = palette.shell,
            onSurfaceVariant = palette.muted,
            outline = palette.border,
        )
    } else {
        lightColorScheme(
            primary = palette.ink,
            onPrimary = palette.inkInv,
            background = palette.canvas,
            surface = palette.card,
            onSurface = palette.ink,
            surfaceVariant = palette.shell,
            onSurfaceVariant = palette.muted,
            outline = palette.border,
        )
    }

    CompositionLocalProvider(LocalLockInPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = LockInTypography,
            content = content,
        )
    }
}

/**
 * Exact LockIn brand mark matching docs/icon.svg:
 * Matte dark squircle, 4 white viewfinder brackets, and glowing sunset-orange diamond core.
 */
@Composable
fun LockInBrandLogo(size: Dp = 42.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val r = w * 0.24f

        // Matte dark squircle background
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF1A1D28), Color(0xFF11131B), Color(0xFF0A0C12)),
                start = Offset.Zero,
                end = Offset(w, h),
            ),
            cornerRadius = CornerRadius(r, r),
        )

        // Core warm glow
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x55FF621C), Color(0x16FF8A2B), Color.Transparent),
                center = Offset(w * 0.5f, h * 0.5f),
                radius = w * 0.42f,
            ),
            radius = w * 0.42f,
            center = Offset(w * 0.5f, h * 0.5f),
        )

        // Subtle rim
        drawRoundRect(
            color = Color(0x28FFFFFF),
            cornerRadius = CornerRadius(r, r),
            style = Stroke(width = w * 0.02f),
        )

        // 4 White Viewfinder Brackets
        val strokeW = w * 0.072f
        val inset = w * 0.23f
        val arm = w * 0.17f
        val cr = w * 0.06f
        val stroke = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)

        fun drawCorner(x: Float, y: Float, dx: Float, dy: Float) {
            val path = Path().apply {
                moveTo(x, y + dy * arm)
                lineTo(x, y + dy * cr)
                quadraticTo(x, y, x + dx * cr, y)
                lineTo(x + dx * arm, y)
            }
            drawPath(path, color = Color.White, style = stroke)
        }
        drawCorner(inset, inset, 1f, 1f)
        drawCorner(w - inset, inset, -1f, 1f)
        drawCorner(w - inset, h - inset, -1f, -1f)
        drawCorner(inset, h - inset, 1f, -1f)

        // Sunset-orange diamond focus core
        val coreSize = w * 0.25f
        rotate(degrees = 45f, pivot = Offset(w * 0.5f, h * 0.5f)) {
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFFFF3D12), Color(0xFFFF7A22), Color(0xFFFFC247)),
                    start = Offset(w * 0.37f, h * 0.37f),
                    end = Offset(w * 0.63f, h * 0.63f),
                ),
                topLeft = Offset((w - coreSize) / 2f, (h - coreSize) / 2f),
                size = Size(coreSize, coreSize),
                cornerRadius = CornerRadius(w * 0.055f, w * 0.055f),
            )
        }

        // Center aperture dot
        drawCircle(
            color = Color(0xFF10121A),
            radius = w * 0.048f,
            center = Offset(w * 0.5f, h * 0.5f),
        )
    }
}
