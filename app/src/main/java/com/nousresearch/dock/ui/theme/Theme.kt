package com.nousresearch.dock.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val DockShapes = Shapes(
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(12.dp),
)

/** Dark-first Dock theme: m062x tokens, flat depth, one accent hue. */
@Composable
fun DockTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DockColorScheme,
        shapes = DockShapes,
        typography = DockTypography,
        content = content,
    )
}
