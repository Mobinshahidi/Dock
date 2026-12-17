package com.mobinshahidi.dock.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color

/**
 * m062x tokens — exactly the values in the Stitch design system.
 * One accent hue (terracotta); depth via background step + hairline border,
 * never shadow.
 *
 * Two skins: warm charcoal (the original values) and a light paper skin that
 * mirrors the DayNight XML palette (`settings_bg`, `settings_text_primary`, …).
 * The active skin follows the system: [isLight] is set by `DockTheme` from
 * `isSystemInDarkTheme()`, and every `Dock.*` getter reads it through snapshot
 * state, so a composable using them recomposes when the phone flips mode
 * (R5-5).
 */
object Dock {
    private val lightState = mutableStateOf(false)

    /** True while the system is in light mode. Set by DockTheme. */
    var isLight: Boolean
        get() = lightState.value
        set(value) {
            if (lightState.value != value) lightState.value = value
        }

    // ------------------------------------------------------------------
    // Dark skin — warm charcoal, the original m062x values.
    // ------------------------------------------------------------------
    private object Dark {
        val Bg = Color(0xFF1E1E1D)
        val Panel = Color(0xFF262624)
        val Sunk = Color(0xFF191918)
        val Ink = Color(0xFFECE9E2)
        val Mid = Color(0xFFB5B2A8)
        val Faint = Color(0xFF85827A)
        val Rule = Color(0xFF35342F)
        val Rule2 = Color(0xFF4A4841)
        val Accent = Color(0xFFD57455)
        val AccentInk = Color(0xFFE08A6D)
        val AccentSoft = Color(0xFF39271F)
        val Warm = Color(0xFFC3C2B7)
        val OnAccent = Color(0xFF191918)
        val Oled = Color(0xFF000000)
    }

    // ------------------------------------------------------------------
    // Light skin — warm paper. Same roles with inverted steps: the panel is
    // the raised surface (white), sunk sits a step below the page, and the
    // accent TEXT darkens so it stays contrast-safe on paper while the
    // accent FILL keeps the m062x terracotta (dark text on accent fills,
    // per the contrast law).
    // ------------------------------------------------------------------
    private object Light {
        val Bg = Color(0xFFF7F4EF)
        val Panel = Color(0xFFFFFFFF)
        val Sunk = Color(0xFFF0EDE6)
        val Ink = Color(0xFF2B2A28)
        val Mid = Color(0xFF5B5952)
        val Faint = Color(0xFF9C9A94)
        val Rule = Color(0xFFE4E0D8)
        val Rule2 = Color(0xFFCFC9BF)
        val Accent = Color(0xFFD57455)
        val AccentInk = Color(0xFFA8452B)
        val AccentSoft = Color(0xFFF7E6DF)
        val Warm = Color(0xFF6B6A63)
        val OnAccent = Color(0xFF1E1E1D)
        val Oled = Color(0xFFFFFFFF)
    }

    val Bg get() = if (isLight) Light.Bg else Dark.Bg
    val Panel get() = if (isLight) Light.Panel else Dark.Panel
    val Sunk get() = if (isLight) Light.Sunk else Dark.Sunk
    val Ink get() = if (isLight) Light.Ink else Dark.Ink
    val Mid get() = if (isLight) Light.Mid else Dark.Mid
    val Faint get() = if (isLight) Light.Faint else Dark.Faint
    val Rule get() = if (isLight) Light.Rule else Dark.Rule
    val Rule2 get() = if (isLight) Light.Rule2 else Dark.Rule2
    val Accent get() = if (isLight) Light.Accent else Dark.Accent
    val AccentInk get() = if (isLight) Light.AccentInk else Dark.AccentInk
    val AccentSoft get() = if (isLight) Light.AccentSoft else Dark.AccentSoft
    val Warm get() = if (isLight) Light.Warm else Dark.Warm
    val OnAccent get() = if (isLight) Light.OnAccent else Dark.OnAccent
    val Oled get() = if (isLight) Light.Oled else Dark.Oled
}

/** Material3 scheme re-skinned with the tokens (M3 default palette forbidden). */
fun dockColorScheme(light: Boolean): ColorScheme = if (light) {
    lightColorScheme(
        primary = Dock.Accent,
        onPrimary = Dock.OnAccent,
        primaryContainer = Dock.AccentSoft,
        onPrimaryContainer = Dock.AccentInk,
        secondary = Dock.AccentInk,
        onSecondary = Dock.OnAccent,
        secondaryContainer = Dock.Sunk,
        onSecondaryContainer = Dock.Mid,
        tertiary = Dock.Warm,
        background = Dock.Bg,
        onBackground = Dock.Ink,
        surface = Dock.Panel,
        onSurface = Dock.Ink,
        surfaceVariant = Dock.Sunk,
        onSurfaceVariant = Dock.Mid,
        outline = Dock.Rule,
        outlineVariant = Dock.Rule2,
        error = Dock.Warm,
        onError = Dock.OnAccent,
    )
} else {
    darkColorScheme(
        primary = Dock.Accent,
        onPrimary = Dock.OnAccent,
        primaryContainer = Dock.AccentSoft,
        onPrimaryContainer = Dock.AccentInk,
        secondary = Dock.AccentInk,
        onSecondary = Dock.OnAccent,
        secondaryContainer = Dock.Sunk,
        onSecondaryContainer = Dock.Mid,
        tertiary = Dock.Warm,
        background = Dock.Bg,
        onBackground = Dock.Ink,
        surface = Dock.Panel,
        onSurface = Dock.Ink,
        surfaceVariant = Dock.Sunk,
        onSurfaceVariant = Dock.Mid,
        outline = Dock.Rule,
        outlineVariant = Dock.Rule2,
        error = Dock.Warm,
        onError = Dock.OnAccent,
    )
}
