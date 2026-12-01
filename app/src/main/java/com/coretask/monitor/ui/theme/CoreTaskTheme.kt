package com.coretask.monitor.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

enum class AppThemeMode(val label: String) {
    DARK("Dunkel"),
    LIGHT("Hell"),
    SYSTEM("System")
}

/**
 * Reaktive Windows-11-Mica-Farbpalette (Dark & Light) für CoreTask.
 */
@Immutable
data class Win11Palette(
    val isDark: Boolean,
    val MicaBg: Color,
    val Bg: Color,
    val Surface: Color,
    val SurfaceElevated: Color,
    val SurfaceSelected: Color,
    val Border: Color,
    val GridLine: Color,
    val Track: Color,
    val SearchBg: Color,
    val SearchBorder: Color,
    val ChartBg: Color,
    val HeaderRowBg: Color,
    val GroupHeaderBg: Color,
    val RowDivider: Color,
    val HeatmapEmpty: Color,
    val HeatmapBorder: Color,
    val ShellBg: Color,
    val ShellText: Color,
    val OnAccent: Color,

    val Accent: Color,
    val Cyan: Color,
    val RamBlue: Color,
    val DiskGreen: Color,
    val NetMagenta: Color,
    val Purple: Color,
    val Warn: Color,
    val Danger: Color,

    val TextPrimary: Color,
    val TextSecondary: Color,
    val TextMuted: Color
) {
    /**
     * Authentische Windows-11-Heatmap-Zellen für CPU-% und Arbeitsspeicher (Dark & Light).
     */
    fun heatmapBlue(intensity: Float): Color = if (isDark) {
        when {
            intensity >= 0.72f -> Color(0xFF1864B8)
            intensity >= 0.42f -> Color(0xFF144E8F)
            intensity >= 0.18f -> Color(0xFF113C6E)
            intensity >= 0.04f -> Color(0xFF0E2D52)
            else -> Color(0xFF0B223D)
        }
    } else {
        when {
            intensity >= 0.72f -> Color(0xFF6AB0F3)
            intensity >= 0.42f -> Color(0xFF9ACAF7)
            intensity >= 0.18f -> Color(0xFFC1DFFA)
            intensity >= 0.04f -> Color(0xFFDCECFD)
            else -> Color(0xFFEEF6FD)
        }
    }

    fun loadColor(percent: Float): Color = when {
        percent >= 85f -> Danger
        percent >= 60f -> Warn
        else -> Accent
    }

    fun tempColor(tempC: Float, limitC: Float?): Color {
        val ratio = if (limitC != null && limitC > 0f) tempC / limitC else tempC / 75f
        return when {
            ratio >= 0.85f || tempC >= 60f -> Danger
            ratio >= 0.65f || tempC >= 43f -> Warn
            else -> DiskGreen
        }
    }
}

val Win11DarkPalette = Win11Palette(
    isDark = true,
    MicaBg = Color(0xFF202020),
    Bg = Color(0xFF191919),
    Surface = Color(0xFF222222),
    SurfaceElevated = Color(0xFF2B2B2B),
    SurfaceSelected = Color(0xFF333333),
    Border = Color(0xFF303030),
    GridLine = Color(0xFF272727),
    Track = Color(0xFF2C2C2C),
    SearchBg = Color(0xFF2B2B2B),
    SearchBorder = Color(0xFF3A3A3A),
    ChartBg = Color(0xFF141414),
    HeaderRowBg = Color(0xFF1C1C1C),
    GroupHeaderBg = Color(0xFF1D1D1D),
    RowDivider = Color(0xFF232323),
    HeatmapEmpty = Color(0xFF141B24),
    HeatmapBorder = Color(0xFF191919),
    ShellBg = Color(0xFF121212),
    ShellText = Color(0xFF4CC2FF),
    OnAccent = Color(0xFF001E2E),

    Accent = Color(0xFF4CC2FF),
    Cyan = Color(0xFF60CDFF),
    RamBlue = Color(0xFF3B82F6),
    DiskGreen = Color(0xFF4EC978),
    NetMagenta = Color(0xFFE35298),
    Purple = Color(0xFFB37CFF),
    Warn = Color(0xFFF59E0B),
    Danger = Color(0xFFFF6B7A),

    TextPrimary = Color(0xFFF3F3F3),
    TextSecondary = Color(0xFFB3B3B3),
    TextMuted = Color(0xFF808080)
)

val Win11LightPalette = Win11Palette(
    isDark = false,
    MicaBg = Color(0xFFF3F3F3),
    Bg = Color(0xFFFFFFFF),
    Surface = Color(0xFFFBFBFB),
    SurfaceElevated = Color(0xFFEFEFEF),
    SurfaceSelected = Color(0xFFE5EEF8),
    Border = Color(0xFFE0E0E0),
    GridLine = Color(0xFFEAEAEA),
    Track = Color(0xFFE2E2E2),
    SearchBg = Color(0xFFFFFFFF),
    SearchBorder = Color(0xFFD6D6D6),
    ChartBg = Color(0xFFFFFFFF),
    HeaderRowBg = Color(0xFFF6F6F6),
    GroupHeaderBg = Color(0xFFF3F3F3),
    RowDivider = Color(0xFFECECEC),
    HeatmapEmpty = Color(0xFFF4F7FA),
    HeatmapBorder = Color(0xFFFFFFFF),
    ShellBg = Color(0xFFF4F6F9),
    ShellText = Color(0xFF004E8C),
    OnAccent = Color(0xFFFFFFFF),

    Accent = Color(0xFF0067C0),
    Cyan = Color(0xFF0078D4),
    RamBlue = Color(0xFF0067C0),
    DiskGreen = Color(0xFF107C10),
    NetMagenta = Color(0xFFC239B3),
    Purple = Color(0xFF744DA9),
    Warn = Color(0xFFB45309),
    Danger = Color(0xFFC42B1C),

    TextPrimary = Color(0xFF1A1A1A),
    TextSecondary = Color(0xFF5C5C5C),
    TextMuted = Color(0xFF767676)
)

val LocalWin11Colors = staticCompositionLocalOf { Win11DarkPalette }

val CoreColors: Win11Palette
    @Composable
    @ReadOnlyComposable
    get() = LocalWin11Colors.current

private val Win11DarkScheme = darkColorScheme(
    primary = Win11DarkPalette.Accent,
    onPrimary = Win11DarkPalette.OnAccent,
    primaryContainer = Color(0xFF0F3554),
    onPrimaryContainer = Win11DarkPalette.Accent,
    secondary = Win11DarkPalette.Cyan,
    onSecondary = Win11DarkPalette.OnAccent,
    tertiary = Win11DarkPalette.Purple,
    error = Win11DarkPalette.Danger,
    onError = Color.White,
    background = Win11DarkPalette.MicaBg,
    onBackground = Win11DarkPalette.TextPrimary,
    surface = Win11DarkPalette.Bg,
    onSurface = Win11DarkPalette.TextPrimary,
    surfaceVariant = Win11DarkPalette.Surface,
    onSurfaceVariant = Win11DarkPalette.TextSecondary,
    outline = Win11DarkPalette.Border,
    outlineVariant = Win11DarkPalette.GridLine
)

private val Win11LightScheme = lightColorScheme(
    primary = Win11LightPalette.Accent,
    onPrimary = Win11LightPalette.OnAccent,
    primaryContainer = Color(0xFFDCECFD),
    onPrimaryContainer = Win11LightPalette.Accent,
    secondary = Win11LightPalette.Cyan,
    onSecondary = Color.White,
    tertiary = Win11LightPalette.Purple,
    error = Win11LightPalette.Danger,
    onError = Color.White,
    background = Win11LightPalette.MicaBg,
    onBackground = Win11LightPalette.TextPrimary,
    surface = Win11LightPalette.Bg,
    onSurface = Win11LightPalette.TextPrimary,
    surfaceVariant = Win11LightPalette.Surface,
    onSurfaceVariant = Win11LightPalette.TextSecondary,
    outline = Win11LightPalette.Border,
    outlineVariant = Win11LightPalette.GridLine
)

private fun buildTypography(palette: Win11Palette) = Typography(
    titleMedium = TextStyle(
        fontSize = 18.sp,
        fontWeight = FontWeight.SemiBold,
        color = palette.TextPrimary
    ),
    titleSmall = TextStyle(
        fontSize = 13.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = palette.TextPrimary
    ),
    bodyMedium = TextStyle(
        fontSize = 13.sp,
        color = palette.TextPrimary
    ),
    bodySmall = TextStyle(
        fontSize = 11.5.sp,
        color = palette.TextSecondary
    ),
    labelMedium = TextStyle(
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        color = palette.TextSecondary
    ),
    labelSmall = TextStyle(
        fontSize = 10.5.sp,
        fontFamily = FontFamily.Monospace,
        color = palette.TextSecondary
    )
)

@Composable
fun CoreTaskTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) Win11DarkPalette else Win11LightPalette
    val scheme = if (darkTheme) Win11DarkScheme else Win11LightScheme
    CompositionLocalProvider(LocalWin11Colors provides palette) {
        MaterialTheme(
            colorScheme = scheme,
            typography = buildTypography(palette),
            content = content
        )
    }
}
