package info.dspin.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Палитра приложения. Есть две палитры — тёмная и светлая; какая используется,
 * определяется темой телефона (системный «тёмный режим»), а [DsPinTheme] подставляет
 * её в [LocalPalette]. Поэтому все экраны работают с одними именами цветов
 * (`surface`, `textMain`, …), а значения берутся из активной темы.
 */
data class Palette(
    val bg: Color,
    val surface: Color,
    val surface2: Color,
    val surface3: Color,
    val accent: Color,
    val accentSoft: Color,
    val rec: Color,
    val recSoft: Color,
    val ok: Color,
    val warn: Color,
    val textMain: Color,
    val textDim: Color,
    val line: Color,
    /** Плашка «используется» и подобные подсветки. */
    val highlight: Color,
)

/** Тёмная тема (как было). */
val DarkPalette = Palette(
    bg = Color(0xFF0B0D12),
    surface = Color(0xFF141821),
    surface2 = Color(0xFF1C2130),
    surface3 = Color(0xFF252C3B),
    accent = Color(0xFF4C8DFF),
    accentSoft = Color(0xFF7CC4FF),
    rec = Color(0xFFFF4D5E),
    recSoft = Color(0xFF3A1620),
    ok = Color(0xFF3DDC97),
    warn = Color(0xFFFFC857),
    textMain = Color(0xFFEDEFF5),
    textDim = Color(0xFF9AA3B5),
    line = Color(0xFF3A4256),
    highlight = Color(0xFF1D2633),
)

/** Светлая тема: белые карточки на светло-сером фоне, тёмный текст. */
val LightPalette = Palette(
    bg = Color(0xFFF3F5F9),
    surface = Color(0xFFFFFFFF),
    surface2 = Color(0xFFE9EDF4),
    surface3 = Color(0xFFDDE3EE),
    accent = Color(0xFF2A6CE0),
    accentSoft = Color(0xFF1B66C9),
    rec = Color(0xFFD8324A),
    recSoft = Color(0xFFFBE4E8),
    ok = Color(0xFF1F8A5B),
    warn = Color(0xFFA86B00),
    textMain = Color(0xFF151821),
    textDim = Color(0xFF5B6478),
    line = Color(0xFFC6CEDC),
    highlight = Color(0xFFDCE8FF),
)

val LocalPalette = staticCompositionLocalOf { DarkPalette }

// ---- Цвета-свойства: используются в разметке как обычно (surface, textMain, …) ----

val bg: Color
    @Composable @ReadOnlyComposable get() = LocalPalette.current.bg

val surface: Color
    @Composable @ReadOnlyComposable get() = LocalPalette.current.surface

val surface2: Color
    @Composable @ReadOnlyComposable get() = LocalPalette.current.surface2

val surface3: Color
    @Composable @ReadOnlyComposable get() = LocalPalette.current.surface3

val accent: Color
    @Composable @ReadOnlyComposable get() = LocalPalette.current.accent

val accentSoft: Color
    @Composable @ReadOnlyComposable get() = LocalPalette.current.accentSoft

val rec: Color
    @Composable @ReadOnlyComposable get() = LocalPalette.current.rec

val recSoft: Color
    @Composable @ReadOnlyComposable get() = LocalPalette.current.recSoft

val ok: Color
    @Composable @ReadOnlyComposable get() = LocalPalette.current.ok

val warn: Color
    @Composable @ReadOnlyComposable get() = LocalPalette.current.warn

val textMain: Color
    @Composable @ReadOnlyComposable get() = LocalPalette.current.textMain

val textDim: Color
    @Composable @ReadOnlyComposable get() = LocalPalette.current.textDim

val line: Color
    @Composable @ReadOnlyComposable get() = LocalPalette.current.line

/** Мягкая подсветка выбранного варианта (работает и в светлой, и в тёмной теме). */
val highlight: Color
    @Composable @ReadOnlyComposable get() = LocalPalette.current.highlight

private fun scheme(dark: Boolean) = if (dark) {
    val p = DarkPalette
    darkColorScheme(
        primary = p.accent,
        onPrimary = Color.White,
        primaryContainer = Color(0xFF1B2C4F),
        onPrimaryContainer = Color(0xFFD6E6FF),
        secondary = p.accentSoft,
        onSecondary = Color(0xFF06172B),
        secondaryContainer = p.surface2,
        onSecondaryContainer = Color(0xFFE3EEFF),
        tertiary = p.ok,
        onTertiary = Color(0xFF04240F),
        tertiaryContainer = Color(0xFF12351F),
        onTertiaryContainer = Color(0xFFC8F7DC),
        background = p.bg,
        onBackground = p.textMain,
        surface = p.surface,
        onSurface = p.textMain,
        surfaceVariant = p.surface2,
        onSurfaceVariant = p.textDim,
        surfaceContainerLowest = Color(0xFF0F1219),
        surfaceContainerLow = p.surface,
        surfaceContainer = p.surface2,
        surfaceContainerHigh = p.surface3,
        surfaceContainerHighest = Color(0xFF2B3345),
        surfaceTint = Color.Transparent,
        surfaceBright = p.surface3,
        surfaceDim = p.bg,
        inverseSurface = Color(0xFFE7EAF2),
        inverseOnSurface = Color(0xFF14161C),
        inversePrimary = Color(0xFF2557C9),
        outline = p.line,
        outlineVariant = Color(0xFF2A3142),
        error = p.rec,
        onError = Color.White,
        errorContainer = p.recSoft,
        onErrorContainer = Color(0xFFFFC2C8),
        scrim = Color.Black,
    )
} else {
    val p = LightPalette
    lightColorScheme(
        primary = p.accent,
        onPrimary = Color.White,
        primaryContainer = Color(0xFFDCE8FF),
        onPrimaryContainer = Color(0xFF0B2A5B),
        secondary = p.accentSoft,
        onSecondary = Color.White,
        secondaryContainer = p.surface2,
        onSecondaryContainer = p.textMain,
        tertiary = p.ok,
        onTertiary = Color.White,
        tertiaryContainer = Color(0xFFD7F3E5),
        onTertiaryContainer = Color(0xFF08402A),
        background = p.bg,
        onBackground = p.textMain,
        surface = p.surface,
        onSurface = p.textMain,
        surfaceVariant = p.surface2,
        onSurfaceVariant = p.textDim,
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(0xFFF8FAFD),
        surfaceContainer = p.surface2,
        surfaceContainerHigh = p.surface3,
        surfaceContainerHighest = Color(0xFFD2D9E6),
        surfaceTint = Color.Transparent,
        surfaceBright = Color.White,
        surfaceDim = p.bg,
        inverseSurface = Color(0xFF1B1F27),
        inverseOnSurface = Color(0xFFF0F2F7),
        inversePrimary = p.accentSoft,
        outline = p.line,
        outlineVariant = Color(0xFFDDE2EC),
        error = p.rec,
        onError = Color.White,
        errorContainer = p.recSoft,
        onErrorContainer = Color(0xFF5C0C18),
        scrim = Color.Black,
    )
}

private val Typo = Typography(
    headlineSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 30.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 15.sp),
)

/**
 * Тема приложения следует системной: тёмная тема телефона → тёмная палитра,
 * светлая → светлая. Все экраны берут цвета из [LocalPalette].
 */
@Composable
fun DsPinTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkPalette else LightPalette
    CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme(colorScheme = scheme(darkTheme), typography = Typo, content = content)
    }
}
