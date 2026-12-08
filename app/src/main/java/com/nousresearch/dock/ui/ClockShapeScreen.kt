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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import androidx.preference.PreferenceManager
import com.nousresearch.dock.ui.theme.Dock
import com.nousresearch.dock.ui.theme.DockType

private val Card12 = RoundedCornerShape(12.dp)

private val DEFAULT_SHAPES = mapOf(
    "h1" to (75 to 100),
    "h2" to (100 to 100),
    "colon" to (100 to 90),
    "m1" to (95 to 105),
    "m2" to (105 to 130),
)

/**
 * Clock · Digit shape — uniform scale vs per-digit width/height, live sample
 * with real scaling, legibility guard hint and reset/copy actions.
 * Byte-for-byte from the Stitch screen "Clock — Digit Shape".
 */
@Composable
fun ClockShapeScreen(nav: NavController) {
    val ctx = LocalContext.current
    val prefs = remember { PreferenceManager.getDefaultSharedPreferences(ctx) }
    val resumeTick = rememberResumeTick()

    var sizeMode by remember(resumeTick) {
        mutableStateOf(prefs.getString("digit_size_mode", "per_digit") ?: "per_digit")
    }
    var uniformScale by remember(resumeTick) {
        mutableStateOf(prefs.getInt("digit_shape_uniform", 100))
    }
    var shapes by remember(resumeTick) {
        mutableStateOf(DEFAULT_SHAPES + parseShapeMap(prefs))
    }
    var selectedId by remember { mutableStateOf("h1") }

    val selected = DIGIT_ELS.first { it.id == selectedId }
    val (selW, selH) = shapes[selectedId] ?: (100 to 100)

    fun persist() {
        prefs.edit()
            .putString("digit_size_mode", sizeMode)
            .putInt("digit_shape_uniform", uniformScale)
            .apply()
        saveShapeMap(prefs, shapes)
    }

    val extreme = selW < 70 || selW > 130 || selH < 70 || selH > 130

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
                        Text("Digit shape", style = DockType.headlineLg, color = Dock.Ink)
                        Text(
                            if (sizeMode == "per_digit") {
                                "Each digit · ${selected.label} ${selW}×${selH}%"
                            } else {
                                "Uniform · $uniformScale%"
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

            // ---- Size mode ----
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LabelCaps("Size mode")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(999.dp))
                        .background(Dock.Sunk)
                        .border(1.dp, Dock.Rule, RoundedCornerShape(999.dp))
                        .padding(4.dp),
                ) {
                    listOf("uniform" to "Uniform", "per_digit" to "Each digit").forEach { (value, label) ->
                        val active = value == sizeMode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 40.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (active) Dock.Accent else Dock.Sunk)
                                .clickable {
                                    sizeMode = value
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
                    LabelCaps("Live sample")
                    Text(
                        if (sizeMode == "per_digit") "Selected: ${selected.label}" else "Uniform: $uniformScale%",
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
                        .padding(horizontal = 12.dp, vertical = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DIGIT_ELS.forEach { el ->
                        val isSel = sizeMode == "per_digit" && el.id == selectedId
                        val (w, h) = if (sizeMode == "per_digit") {
                            shapes[el.id] ?: (100 to 100)
                        } else {
                            uniformScale to uniformScale
                        }
                        Box(
                            modifier = Modifier
                                .widthIn(min = 48.dp)
                                .heightIn(min = 84.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (isSel) Dock.AccentSoft else androidx.compose.ui.graphics.Color.Transparent)
                                .border(
                                    1.dp,
                                    if (isSel) Dock.Accent else androidx.compose.ui.graphics.Color.Transparent,
                                    RoundedCornerShape(4.dp),
                                )
                                .clickable {
                                    if (sizeMode == "per_digit") selectedId = el.id
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                el.char,
                                style = DockType.displayLg.copy(color = Dock.Accent),
                                modifier = Modifier.graphicsLayer {
                                    scaleX = w / 100f
                                    scaleY = h / 100f
                                },
                            )
                        }
                    }
                }
            }

            if (sizeMode == "uniform") {
                // ---- Uniform scale ----
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LabelCaps("Global clock size")
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(Card12)
                            .background(Dock.Panel)
                            .border(1.dp, Dock.Rule, Card12)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Clock scale", style = DockType.titleMd, color = Dock.Ink)
                            Text("$uniformScale%", style = DockType.bodyMd, color = Dock.AccentInk)
                        }
                        Slider(
                            value = uniformScale.toFloat(),
                            onValueChange = { uniformScale = it.toInt() },
                            onValueChangeFinished = ::persist,
                            valueRange = 50f..150f,
                            colors = SliderDefaults.colors(
                                thumbColor = Dock.Accent,
                                activeTrackColor = Dock.Accent,
                                inactiveTrackColor = Dock.Sunk,
                            ),
                        )
                    }
                }
            } else {
                // ---- Per-digit width/height ----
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(selected.title, style = DockType.titleMd, color = Dock.Ink)
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Dock.Sunk)
                                    .border(1.dp, Dock.Rule, RoundedCornerShape(999.dp))
                                    .clickable {
                                        shapes = shapes + (selectedId to (100 to 100))
                                        persist()
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                SymbolsIcon("restart_alt", size = 18.dp, color = Dock.Mid)
                            }
                        }
                        Box(Modifier.fillMaxWidth().heightIn(min = 1.dp).background(Dock.Rule))

                        ShapeSlider(
                            title = "Width",
                            value = selW,
                            onChange = { shapes = shapes + (selectedId to (it to selH)) },
                            onCommit = ::persist,
                        )
                        ShapeSlider(
                            title = "Height",
                            value = selH,
                            onChange = { shapes = shapes + (selectedId to (selW to it)) },
                            onCommit = ::persist,
                        )

                        if (extreme) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Dock.Sunk)
                                    .border(1.dp, Dock.Warm, RoundedCornerShape(4.dp))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SymbolsIcon("visibility", size = 16.dp, color = Dock.Warm)
                                Text(
                                    "Hard to read at low brightness?",
                                    style = DockType.bodySm,
                                    color = Dock.Warm,
                                )
                            }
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
                                    shapes = shapes + (selectedId to (100 to 100))
                                    persist()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("Reset", style = DockType.labelMd, color = Dock.Ink)
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Dock.Panel)
                                .border(1.dp, Dock.Rule2, RoundedCornerShape(999.dp))
                                .clickable {
                                    shapes = DIGIT_ELS.associate { it.id to (100 to 100) }
                                    persist()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("Reset all", style = DockType.labelMd, color = Dock.Mid)
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Dock.Accent)
                                .clickable {
                                    shapes = DIGIT_ELS.associate { it.id to (selW to selH) }
                                    persist()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("Copy to all", style = DockType.labelMd, color = Dock.OnAccent)
                        }
                    }

                    Text(
                        "Digits can be condensed or stretched individually — personality, not precision.",
                        style = DockType.bodySm,
                        color = Dock.Mid,
                    )
                }
            }
        }
    }
}

@Composable
private fun ShapeSlider(title: String, value: Int, onChange: (Int) -> Unit, onCommit: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(title, style = DockType.titleMd, color = Dock.Ink)
            Text("$value%", style = DockType.bodyMd, color = Dock.AccentInk)
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.toInt()) },
            onValueChangeFinished = onCommit,
            valueRange = 60f..140f,
            colors = SliderDefaults.colors(
                thumbColor = Dock.Accent,
                activeTrackColor = Dock.Accent,
                inactiveTrackColor = Dock.Sunk,
            ),
        )
    }
}
