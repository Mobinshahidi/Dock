package com.dock.ui

import java.util.Locale

/** Shared label formatting for state summaries (design: state-first rows). */

internal fun styleLabel(style: String): String = when (style) {
    "default" -> "Default"
    "bubble" -> "Bubble"
    "neon" -> "Neon"
    "mono" -> "Mono"
    "gradient" -> "Gradient"
    "outline" -> "Outline"
    "bubblefonts" -> "Bubble Fonts"
    else -> style.replaceFirstChar { it.uppercase(Locale.getDefault()) }
}

internal fun positionLabel(position: String): String = when (position) {
    "left" -> "Left"
    "center" -> "Center"
    "right" -> "Right"
    else -> position.replaceFirstChar { it.uppercase(Locale.getDefault()) }
}

internal fun intervalLabel(intervalMillis: Long): String = when (intervalMillis) {
    30_000L -> "30 seconds"
    60_000L -> "1 minute"
    300_000L -> "5 minutes"
    600_000L -> "10 minutes"
    1_800_000L -> "30 minutes"
    else -> "${intervalMillis / 1000} seconds"
}
