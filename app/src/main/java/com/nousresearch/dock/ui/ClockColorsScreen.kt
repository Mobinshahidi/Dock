package com.nousresearch.dock.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import androidx.preference.PreferenceManager
import com.nousresearch.dock.ui.theme.Dock
import com.nousresearch.dock.ui.theme.DockType
import java.util.Locale

private val Card12 = RoundedCornerShape(12.dp)

private val DEFAULT_DIGIT_COLORS = mapOf(
    "h1" to "#d57455",
    "h2" to "#ece9e2",
    "colon" to "#e08a6d",
    "m1" to "#c3c2b7",
    "m2" to "#b5b2a8",
)

internal fun parseDigitColors(raw: String?): Map<String, String> {
    if (raw.isNullOrBlank()) return DEFAULT_DIGIT_COLORS
    val parsed = raw.split(",").mapNotNull { part ->
        val pieces = part.split(":")
        if (pieces.size == 2 && isHex(pieces[1])) pieces[0] to pieces[1].lowercase(Locale.getDefault())
        else null
    }.toMap()
    return DEFAULT_DIGIT_COLORS + parsed
}

private fun serializeDigitColors(map: Map<String, String>): String =
    DIGIT_ELS.joinToString(",") { "${it.id}:${map[it.id] ?: DEFAULT_DIGIT_COLORS[it.id]}" }

/**
 * Clock · Colors — uniform vs per-digit color mode, live 12:34 sample,
 * preset/hex pickers, reset + apply-one-to-all. Byte-for-byte from the
 * Stitch screen "Clock — Per-Digit Colors".
 */
@Composable
fun ClockColorsScreen(nav: NavController) {
    val ctx = LocalContext.current
    val prefs = remember { PreferenceManager.getDefaultSharedPreferences(ctx) }
    val resumeTick = rememberResumeTick()

    var mode by remember(resumeTick) {
        mutableStateOf(prefs.getString("clock_digit_color_mode", "per_digit") ?: "per_digit")
    }
    var uniformColor by remember(resumeTick) {
        mutableStateOf(prefs.getString("clock_color_uniform", null) ?: "#ece9e2")
    }
    var colors by remember(resumeTick) {
        mutableStateOf(parseDigitColors(prefs.getString("clock_digit_colors", null)))
    }
    var selectedId by remember { mutableStateOf("h1") }
    var pickerTarget by remember { mutableStateOf<String?>(null) }

    val selected = DIGIT_ELS.first { it.id == selectedId }
    val selectedColor = colors[selectedId] ?: "#ece9e2"

    fun persist() {
        prefs.edit()
            .putString("clock_digit_color_mode", mode)
            .putString("clock_color_uniform", uniformColor)
            .putString("clock_digit_colors", serializeDigitColors(colors))
            .apply()
    }

    Box(Modifier.fillMaxSize().background(Dock.Bg)) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxSize()
                .widthIn(max = 412.dp)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // ---- Header ----
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircleIconButton("arrow_back", iconColor = Dock.Ink) { nav.popBackStack() }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Clock · Colors", style = DockType.headlineLg, color = Dock.Ink)
                        Text(
                            if (mode == "per_digit") {
                                "5 custom colors · ${selected.label} $selectedColor"
                            } else {
                                "All digits: $uniformColor"
                            },
                            style = DockType.bodySm,
                            color = Dock.Mid,
                            maxLines = 1,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Dock.Panel)
                        .border(1.dp, Dock.Rule2, RoundedCornerShape(999.dp))
                        .clickable { nav.popBackStack() }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Done", style = DockType.labelMd, color = Dock.Ink)
                }
            }

            // ---- Color mode ----
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LabelCaps("Color mode")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(999.dp))
                        .background(Dock.Sunk)
                        .border(1.dp, Dock.Rule, RoundedCornerShape(999.dp))
                        .padding(4.dp),
                ) {
                    listOf("uniform" to "All same", "per_digit" to "Each digit").forEach { (value, label) ->
                        val active = value == mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 40.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (active) Dock.Accent else Dock.Sunk)
                                .clickable {
                                    mode = value
                                    persist()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                label,
                                style = DockType.labelMd,
                                color = if (active) Dock.OnAccent else Dock.Mid,
                            )
                        }
                    }
                }
            }

            // ---- Live sample ----
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LabelCaps("Live sample (by position)")
                    Text(
                        if (mode == "per_digit") "Selected: ${selected.label}" else "All digits uniform",
                        style = DockType.bodySm,
                        color = Dock.AccentInk,
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Card12)
                        .background(Dock.Sunk)
                        .border(1.dp, Dock.Rule2, Card12)
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DIGIT_ELS.forEach { el ->
                        val isSel = mode == "per_digit" && el.id == selectedId
                        val color = if (mode == "per_digit") colors[el.id] ?: "#ece9e2" else uniformColor
                        Column(
                            modifier = Modifier
                                .widthIn(min = 48.dp)
                                .heightIn(min = 72.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (isSel) Dock.AccentSoft else androidx.compose.ui.graphics.Color.Transparent)
                                .border(
                                    1.dp,
                                    if (isSel) Dock.Accent else androidx.compose.ui.graphics.Color.Transparent,
                                    RoundedCornerShape(4.dp),
                                )
                                .clickable {
                                    if (mode == "per_digit") selectedId = el.id
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                el.char,
                                style = DockType.displayLg.copy(color = parseHex(color) ?: Dock.Ink),
                            )
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(parseHex(color) ?: Dock.Mid)
                                    .border(1.dp, Dock.Rule2, RoundedCornerShape(999.dp)),
                            )
                        }
                    }
                }
            }

            if (mode == "uniform") {
                // ---- Uniform panel ----
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LabelCaps("Uniform clock color")
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(Card12)
                            .background(Dock.Panel)
                            .border(1.dp, Dock.Rule, Card12)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("All digits & colon", style = DockType.titleMd, color = Dock.Ink)
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    uniformColor.uppercase(Locale.getDefault()),
                                    style = DockType.monoSm,
                                    color = Dock.Mid,
                                )
                                Box(
                                    Modifier
                                        .size(24.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(parseHex(uniformColor) ?: Dock.Mid)
                                        .border(1.dp, Dock.Rule2, RoundedCornerShape(4.dp)),
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                COLOR_PRESETS.forEach { hex ->
                                    PresetSwatch(
                                        hex = hex,
                                        size = 28,
                                        active = hex == uniformColor,
                                    ) {
                                        uniformColor = hex
                                        persist()
                                    }
                                }
                            }
                            HexField(initial = uniformColor) { hex ->
                                uniformColor = hex.lowercase(Locale.getDefault())
                                persist()
                            }
                            PaletteButton { pickerTarget = "uniform" }
                        }
                    }
                }
            } else {
                // ---- Per-digit picker ----
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(Card12)
                            .background(Dock.Panel)
                            .border(1.dp, Dock.Rule, Card12)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(selected.title, style = DockType.titleMd, color = Dock.Ink)
                                Text("Tap a swatch or enter hex", style = DockType.bodySm, color = Dock.Mid)
                            }
                            Text(
                                selectedColor.uppercase(Locale.getDefault()),
                                style = DockType.monoSm,
                                color = Dock.AccentInk,
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Presets", style = DockType.bodySm, color = Dock.Mid)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                COLOR_PRESETS.forEach { hex ->
                                    PresetSwatch(hex = hex, size = 36, active = hex == selectedColor) {
                                        colors = colors + (selectedId to hex)
                                        persist()
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Recent", style = DockType.bodySm, color = Dock.Mid)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    listOf("#d57455", "#e08a6d", "#ece9e2").forEach { hex ->
                                        PresetSwatch(hex = hex, size = 24, active = false) {
                                            colors = colors + (selectedId to hex)
                                            persist()
                                        }
                                    }
                                }
                            }
                            HexField(initial = selectedColor) { hex ->
                                colors = colors + (selectedId to hex.lowercase(Locale.getDefault()))
                                persist()
                            }
                            PaletteButton { pickerTarget = selectedId }
                        }
                    }

                    // Actions
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Dock.Panel)
                                .border(1.dp, Dock.Rule2, RoundedCornerShape(999.dp))
                                .clickable {
                                    colors = DIGIT_ELS.associate { it.id to randomHex() }
                                    persist()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("Random", style = DockType.labelMd, color = Dock.Ink)
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Dock.Panel)
                                .border(1.dp, Dock.Rule2, RoundedCornerShape(999.dp))
                                .clickable {
                                    colors = colors + (selectedId to (DEFAULT_DIGIT_COLORS[selectedId] ?: "#ece9e2"))
                                    persist()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("Reset element", style = DockType.labelMd, color = Dock.Ink)
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Dock.Accent)
                                .clickable {
                                    uniformColor = selectedColor
                                    mode = "uniform"
                                    persist()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("Apply one to all", style = DockType.labelMd, color = Dock.OnAccent)
                        }
                    }

                    Text(
                        "Date and battery keep their own independent colors in Clock settings.",
                        style = DockType.bodySm,
                        color = Dock.Mid,
                    )
                }
            }
        }
    }

    // ---- Full color picker ----
    pickerTarget?.let { target ->
        val initialHex = if (target == "uniform") uniformColor else (colors[target] ?: "#ece9e2")
        ColorPickerDialog(
            initial = initialHex,
            onDismiss = { pickerTarget = null },
            onConfirm = { hex ->
                val value = hex.lowercase(Locale.getDefault())
                if (target == "uniform") {
                    uniformColor = value
                } else {
                    colors = colors + (target to value)
                }
                persist()
                pickerTarget = null
            },
        )
    }
}

private fun randomHex(): String = String.format(Locale.US, "#%06x", (0..0xFFFFFF).random())

@Composable
private fun PaletteButton(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(Dock.Sunk)
            .border(1.dp, Dock.Rule, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        SymbolsIcon("palette", size = 18.dp, color = Dock.Mid)
    }
}

@Composable
private fun PresetSwatch(hex: String, size: Int, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(parseHex(hex) ?: Dock.Mid)
            .border(
                1.dp,
                if (active) Dock.Accent else Dock.Rule2,
                RoundedCornerShape(4.dp),
            )
            .clickable(onClick = onClick),
    )
}
