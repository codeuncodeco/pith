package com.codeuncode.pith.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.codeuncode.pith.R
import com.codeuncode.pith.editor.EditorTheme
import com.codeuncode.pith.settings.Settings

/**
 * Pith's look: the bars sit on the same paper as the text, so the screen reads
 * as one sheet, with the Mac version's blue as the only accent. Colours are
 * checked for contrast (4.5:1 or better for text).
 */
@Immutable
data class PithColors(
    val paper: Color,        // the editor and bars
    val raised: Color,       // keys, fields, sheets
    val ink: Color,          // text
    val muted: Color,        // secondary text, 4.5:1 on paper
    val hairline: Color,     // separators
    val accent: Color,
    val onAccent: Color,
    val accentSoft: Color,   // selected chips, toggles
    val danger: Color,
    val dark: Boolean,
) {
    val editor: EditorTheme get() = if (dark) EditorTheme.dark else EditorTheme.light
}

val LightPith = PithColors(
    paper = Color(0xFFFFFFFF), raised = Color(0xFFF3F4F6), ink = Color(0xFF1B1C1F), muted = Color(0xFF5F636B),
    hairline = Color(0xFFE4E6EA), accent = Color(0xFF2F6FEB), onAccent = Color.White, accentSoft = Color(0xFFE3ECFD),
    danger = Color(0xFFB42318), dark = false,
)

val DarkPith = PithColors(
    paper = Color(0xFF1C1D20), raised = Color(0xFF28292D), ink = Color(0xFFE6E7EA), muted = Color(0xFFA3A8B0),
    hairline = Color(0xFF303237), accent = Color(0xFF86AEF0), onAccent = Color(0xFF0E1A33), accentSoft = Color(0xFF26324A),
    danger = Color(0xFFF59E94), dark = true,
)

val LocalPith = staticCompositionLocalOf { LightPith }

val Mono = FontFamily(Font(R.font.jetbrains_mono))

private fun scheme(c: PithColors): ColorScheme {
    val base = if (c.dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = c.accent, onPrimary = c.onAccent, primaryContainer = c.accentSoft, onPrimaryContainer = c.ink,
        secondary = c.accent, onSecondary = c.onAccent, secondaryContainer = c.accentSoft, onSecondaryContainer = c.ink,
        background = c.paper, onBackground = c.ink, surface = c.paper, onSurface = c.ink,
        surfaceVariant = c.raised, onSurfaceVariant = c.muted,
        surfaceContainerLowest = c.paper, surfaceContainerLow = c.paper, surfaceContainer = c.raised,
        surfaceContainerHigh = c.raised, surfaceContainerHighest = c.raised, surfaceBright = c.paper, surfaceDim = c.raised,
        outline = c.muted, outlineVariant = c.hairline, error = c.danger, inverseSurface = c.ink, inverseOnSurface = c.paper,
        inversePrimary = c.accent,
    )
}

private val type = Typography().let { t ->
    t.copy(
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 17.sp, letterSpacing = (-0.1).sp),
        labelMedium = t.labelMedium.copy(fontSize = 12.sp, letterSpacing = 0.1.sp),
    )
}

val CodeStyle = TextStyle(fontFamily = Mono, fontSize = 15.sp)

@Composable
fun PithTheme(settings: Settings, content: @Composable () -> Unit) {
    val dark = when (settings.appearance) {
        Settings.Appearance.LIGHT -> false
        Settings.Appearance.DARK -> true
        Settings.Appearance.SYSTEM -> isSystemInDarkTheme()
    }
    val colors = if (dark) DarkPith else LightPith
    androidx.compose.runtime.CompositionLocalProvider(LocalPith provides colors) {
        MaterialTheme(colorScheme = scheme(colors), typography = type, content = content)
    }
}
