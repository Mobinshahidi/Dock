package com.nousresearch.dock.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color

/**
 * m062x tokens — exactly the values in the Stitch design system.
 * One accent hue (terracotta); depth via background step + hairline border,
 * never shadow.
 */
object Dock {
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

/** Material3 scheme re-skinned with the tokens (M3 default palette forbidden). */
val DockColorScheme = darkColorScheme(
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
