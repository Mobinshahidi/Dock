package com.nousresearch.dock.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nousresearch.dock.R

private val Symbols = FontFamily(Font(R.font.material_symbols_outlined, FontWeight.Normal))

/**
 * Material Symbols Outlined glyph via ligature text (subset font: only the
 * icons used by the redesign). [fill] maps to the FILL axis — the design
 * uses FILL1 for e.g. an active check_circle.
 */
@Composable
fun SymbolsIcon(
    name: String,
    size: Dp = 24.dp,
    fill: Float = 0f,
    color: Color = LocalContentColor.current,
    modifier: Modifier = Modifier,
) {
    val fontSize = with(LocalDensity.current) { size.toSp() }
    Text(
        text = name,
        modifier = modifier,
        color = color,
        style = TextStyle(
            fontFamily = Symbols,
            fontWeight = FontWeight.Normal,
            fontSize = fontSize,
            lineHeight = fontSize,
            letterSpacing = 0.sp,
            fontVariationSettings = FontVariation.Settings(
                FontVariation.weight(400),
                FontVariation.of("FILL", fill),
                FontVariation.of("GRAD", 0f),
                FontVariation.of("opsz", 24f),
            ),
        ),
    )
}
