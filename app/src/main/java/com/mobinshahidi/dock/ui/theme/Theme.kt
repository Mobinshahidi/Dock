package com.mobinshahidi.dock.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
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

/**
 * Dock theme: m062x tokens, flat depth, one accent hue, in whichever skin the
 * system is in. Assigning [Dock.isLight] here — before the scheme is handed to
 * MaterialTheme — is what makes every `Dock.*` read in the screens below follow
 * a system day/night flip. The value is not read back inside this composition,
 * so the write cannot loop.
 */
@Composable
fun DockTheme(content: @Composable () -> Unit) {
    val light = !isSystemInDarkTheme()
    if (Dock.isLight != light) Dock.isLight = light
    MaterialTheme(
        colorScheme = dockColorScheme(light),
        shapes = DockShapes,
        typography = DockTypography,
        content = content,
    )
}
