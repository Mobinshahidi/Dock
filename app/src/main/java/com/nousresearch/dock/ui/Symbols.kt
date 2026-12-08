@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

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
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nousresearch.dock.R

/**
 * Material Symbols Outlined (subset font: only the icons used by the
 * redesign) rendered via ligature text. Two pre-built families carry the
 * FILL axis — the design uses FILL1 for e.g. an active check_circle.
 */
private val SymbolsNormal = FontFamily(
    Font(
        resId = R.font.material_symbols_outlined,
        weight = FontWeight.Normal,
        loadingStrategy = FontLoadingStrategy.Blocking,
        variationSettings = FontVariation.Settings(
            FontVariation.weight(400),
            FontVariation.Setting("GRAD", 0f),
            FontVariation.Setting("opsz", 24f),
        ),
    )
)

private val SymbolsFilled = FontFamily(
    Font(
        resId = R.font.material_symbols_outlined,
        weight = FontWeight.Normal,
        loadingStrategy = FontLoadingStrategy.Blocking,
        variationSettings = FontVariation.Settings(
            FontVariation.weight(400),
            FontVariation.Setting("FILL", 1f),
            FontVariation.Setting("GRAD", 0f),
            FontVariation.Setting("opsz", 24f),
        ),
    )
)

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
            fontFamily = if (fill >= 0.5f) SymbolsFilled else SymbolsNormal,
            fontWeight = FontWeight.Normal,
            fontSize = fontSize,
            lineHeight = fontSize,
            letterSpacing = 0.sp,
        ),
    )
}
