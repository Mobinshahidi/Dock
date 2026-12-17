package com.mobinshahidi.dock.ui

import android.Manifest
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.mobinshahidi.dock.ui.theme.Dock
import com.mobinshahidi.dock.ui.theme.DockType
import com.mobinshahidi.dock.ui.theme.SourceCodePro
import com.mobinshahidi.dock.ui.theme.WixMadefor
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val Card12 = RoundedCornerShape(12.dp)

internal data class StyleDef(val id: String, val label: String)

internal val STYLES = listOf(
    StyleDef("default", "Default"),
    StyleDef("bubble", "Bubble"),
    StyleDef("neon", "Neon"),
    StyleDef("gradient", "Gradient"),
    StyleDef("mono", "Mono"),
    StyleDef("outline", "Outline"),
)

/** Per-digit element model shared by the Colors and Shape editors. */
internal data class DigitEl(
    val id: String,
    val label: String,
    val title: String,
    val char: String,
)

internal val DIGIT_ELS = listOf(
    DigitEl("h1", "H1", "Hour tens (1)", "1"),
    DigitEl("h2", "H2", "Hour ones (2)", "2"),
    DigitEl("colon", ":", "Colon (:)", ":"),
    DigitEl("m1", "M1", "Minute tens (3)", "3"),
    DigitEl("m2", "M2", "Minute ones (4)", "4"),
)

internal val COLOR_PRESETS = listOf("#d57455", "#e08a6d", "#ece9e2", "#c3c2b7", "#b5b2a8")

internal fun parseHex(hex: String): Color? = try {
    Color(android.graphics.Color.parseColor(hex.trim()))
} catch (e: Exception) {
    null
}

internal fun isHex(value: String): Boolean =
    Regex("^#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})$").matches(value.trim())

/**
 * Normalises hex to the form the rest of the app stores and parses.
 *
 * 8-digit input is accepted (it used to be rejected outright, which silently
 * dropped saved colours such as `#ff64a9c2`); a leading `ff` alpha is stripped
 * so the value collapses back to `#rrggbb`, while real alpha is preserved for
 * `Color.parseColor`.
 */
internal fun normalizeHex(value: String): String {
    val v = value.trim().lowercase(Locale.getDefault())
    return if (Regex("^#ff[0-9a-f]{6}$").matches(v)) "#" + v.substring(3) else v
}

// ---------------------------------------------------------------------------

/**
 * Clock — sticky preview hero, style carousel, position, typography
 * (sliders, font chips, upload, digit-shape link), color rows with hex
 * drawers and behavior switches. Byte-for-byte from the Stitch "Clock" screen.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun ClockScreen(nav: NavController) {
    val ctx = LocalContext.current
    val prefs = remember { androidx.preference.PreferenceManager.getDefaultSharedPreferences(ctx) }
    val resumeTick = rememberResumeTick()
    val getString: (Int) -> String = ctx::getString

    var style by remember(resumeTick) {
        mutableStateOf(prefs.getString(getString(com.mobinshahidi.dock.R.string.pref_key_clock_style), "default") ?: "default")
    }
    var position by remember(resumeTick) {
        mutableStateOf(prefs.getString(getString(com.mobinshahidi.dock.R.string.pref_key_clock_position), "left") ?: "left")
    }
    var clockSize by remember(resumeTick) {
        mutableStateOf(prefs.getInt(getString(com.mobinshahidi.dock.R.string.pref_key_clock_font_size), 100))
    }
    var dateSize by remember(resumeTick) {
        mutableStateOf(prefs.getInt(getString(com.mobinshahidi.dock.R.string.pref_key_date_font_size), 100))
    }
    var font by remember(resumeTick) {
        mutableStateOf(prefs.getString(getString(com.mobinshahidi.dock.R.string.pref_key_clock_font), "default") ?: "default")
    }
    var digitSpacing by remember(resumeTick) {
        mutableStateOf(prefs.getInt("clock_digit_spacing", 0))
    }
    var digitWeight by remember(resumeTick) {
        mutableStateOf(prefs.getString("clock_digit_weight", "normal") ?: "normal")
    }
    var is24h by remember(resumeTick) {
        mutableStateOf(prefs.getBoolean(getString(com.mobinshahidi.dock.R.string.pref_key_clock_24h), true))
    }
    var transitionAnim by remember(resumeTick) {
        mutableStateOf(prefs.getBoolean(getString(com.mobinshahidi.dock.R.string.pref_key_transition_animation), true))
    }
    var showDate by remember(resumeTick) {
        mutableStateOf(prefs.getBoolean(getString(com.mobinshahidi.dock.R.string.pref_key_show_date), true))
    }
    var showBattery by remember(resumeTick) {
        mutableStateOf(prefs.getBoolean(getString(com.mobinshahidi.dock.R.string.pref_key_battery_enabled), true))
    }
    var shakeWobble by remember(resumeTick) { mutableStateOf(prefs.getBoolean("shake_wobble", false)) }
    var openColorRow by remember { mutableStateOf(-1) }
    var pickerRow by remember { mutableStateOf(-1) }
    // Selected style row + date + battery only (see visibleColorRows).
    val colorRows = remember(style) { visibleColorRows(style) }
    var snackbar by remember { mutableStateOf<String?>(null) }
    val customFontPath = prefs.getString(getString(com.mobinshahidi.dock.R.string.pref_key_clock_font_file), null)
    val customLoaded = remember(resumeTick, customFontPath) { !customFontPath.isNullOrBlank() }

    // Color rows: live values (universal fallback matches the dream's chain).
    val universalColor = prefs.getString(getString(com.mobinshahidi.dock.R.string.pref_key_clock_color), null) ?: "#c3c2b7"
    var colorValues by remember(resumeTick) {
        mutableStateOf(
            CLOCK_COLOR_ROWS.associate { row ->
                row.key to (prefs.getString(row.key, null) ?: universalColor)
            }
        )
    }

    LaunchedEffect(snackbar) {
        if (snackbar != null) {
            delay(2200)
            snackbar = null
        }
    }

    // Live clock for the preview hero.
    val now = remember { mutableStateOf(Calendar.getInstance().timeInMillis) }
    LaunchedEffect(Unit) {
        while (true) {
            now.value = System.currentTimeMillis()
            delay(1000)
        }
    }
    val batteryPct = remember(resumeTick) {
        val sticky = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        if (level >= 0 && scale > 0) level * 100 / scale else -1
    }
    val timeText = remember(now.value, is24h) {
        SimpleDateFormat(if (is24h) "HH:mm" else "hh:mm a", Locale.getDefault()).format(Date(now.value))
    }
    val dateText = remember(now.value) {
        SimpleDateFormat("EEE · MMM d", Locale.getDefault()).format(Date(now.value))
    }

    val fontPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) try {
            val fontFile = java.io.File(ctx.filesDir, "custom_font.ttf")
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                fontFile.outputStream().use { output -> input.copyTo(output) }
            }
            prefs.edit()
                .putString(getString(com.mobinshahidi.dock.R.string.pref_key_clock_font), "custom")
                .putString(getString(com.mobinshahidi.dock.R.string.pref_key_clock_font_file), fontFile.absolutePath)
                .apply()
            font = "custom"
            snackbar = "Custom font loaded: ${uri.lastPathSegment?.substringAfterLast('/') ?: "font"}"
        } catch (e: Exception) {
            snackbar = "Could not load that font"
        }
    }

    fun toast(msg: String) { snackbar = msg }

    Box(Modifier.fillMaxSize().background(Dock.Bg)) {
        LazyColumn(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxSize()
                .widthIn(max = 412.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // ---- Header ----
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircleIconButton("arrow_back", iconColor = Dock.Ink) { nav.popBackStack() }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Clock", style = DockType.headlineLg, color = Dock.Ink)
                        Text(
                            "${styleLabel(style)} · ${positionLabel(position)} · $clockSize% · " +
                                (if (is24h) "24h" else "12h"),
                            style = DockType.bodySm,
                            color = Dock.Mid,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // ---- Sticky preview hero ----
            stickyHeader {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Dock.Bg)
                        .padding(top = 4.dp, bottom = 8.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(Card12)
                            .background(Dock.Sunk)
                            .border(1.dp, Dock.Rule2, Card12)
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .heightIn(min = 124.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = when (position) {
                            "left" -> Alignment.Start
                            "right" -> Alignment.End
                            else -> Alignment.CenterHorizontally
                        },
                    ) {
                        // The preview mirrors every layer the screensaver will
                        // render: the digit color layer (per-digit overrides the
                        // style color; uniform uses one color for all glyphs),
                        // digit shape scales, date/battery colors, font family.
                        val styleColorKey = styleColorKey(style)
                        val timeColor = parseHex(colorValues[styleColorKey] ?: universalColor) ?: Dock.Accent
                        val dateColor = parseHex(colorValues["date_color"] ?: universalColor) ?: Dock.Mid
                        val batteryColor = parseHex(colorValues["battery_color"] ?: universalColor) ?: Dock.AccentInk
                        val previewFont = when (font) {
                            "monospace" -> SourceCodePro
                            "serif" -> FontFamily.Serif
                            "sans-serif-light", "sans-serif-thin" -> FontFamily.SansSerif
                            else -> WixMadefor
                        }
                        val digitMode = prefs.getString("clock_digit_color_mode", null) ?: "per_digit"
                        val uniformColor = prefs.getString("clock_color_uniform", null) ?: "#ece9e2"
                        val digitColors = parseDigitColors(prefs.getString("clock_digit_colors", null))
                        val shapeMode = prefs.getString("digit_size_mode", null) ?: "per_digit"
                        val uniformShape = prefs.getInt("digit_shape_uniform", 100)
                        val shapes = parseShapeMap(prefs)
                        // Spacing is a percent of the digit size (the dream
                        // converts it the same way), weight overrides the
                        // style's own default exactly like effectiveTypeface().
                        val spacingPct = prefs.getInt("clock_digit_spacing", 0)
                        val weightPref = prefs.getString("clock_digit_weight", "normal") ?: "normal"
                        val spacingSp = (spacingPct / 100f) * DockType.displayLg.fontSize.value
                        val glyphStyle = DockType.displayLg.copy(
                            fontFamily = previewFont,
                            fontWeight = when (weightPref) {
                                "light" -> FontWeight.Light
                                "bold" -> FontWeight.Bold
                                else -> when (font) {
                                    "sans-serif-light" -> FontWeight.Light
                                    "sans-serif-thin" -> FontWeight.Thin
                                    else -> when (style) {
                                        "bubble" -> FontWeight.Bold
                                        "neon" -> FontWeight.Medium
                                        else -> FontWeight.SemiBold
                                    }
                                }
                            },
                            letterSpacing = (
                                when (style) {
                                    "bubble" -> 1.5f
                                    "neon" -> 3f
                                    else -> DockType.displayLg.letterSpacing.value
                                } + spacingSp
                                ).sp,
                        )
                        val perGlyph = digitMode == "per_digit" && is24h && timeText.length == DIGIT_ELS.size
                        when {
                            digitMode == "uniform" -> Text(
                                timeText,
                                style = glyphStyle.copy(color = parseHex(uniformColor) ?: timeColor),
                            )

                            perGlyph -> Row {
                                DIGIT_ELS.forEachIndexed { i, el ->
                                    val shape = if (shapeMode == "per_digit") {
                                        shapes[el.id] ?: (100 to 100)
                                    } else {
                                        uniformShape to uniformShape
                                    }
                                    Text(
                                        timeText[i].toString(),
                                        style = glyphStyle.copy(
                                            color = parseHex(digitColors[el.id] ?: uniformColor) ?: timeColor,
                                        ),
                                        modifier = Modifier.graphicsLayer {
                                            scaleX = shape.first / 100f
                                            scaleY = shape.second / 100f
                                        },
                                    )
                                }
                            }

                            else -> Text(timeText, style = glyphStyle.copy(color = timeColor))
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            if (showDate) {
                                Text(dateText, style = DockType.bodySm, color = dateColor)
                            }
                            if (showBattery && batteryPct >= 0) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    SymbolsIcon("battery_charging_full", size = 15.dp, color = batteryColor)
                                    Text(
                                        "$batteryPct%",
                                        style = DockType.bodySm,
                                        color = batteryColor,
                                    )
                                }
                            }
                        }
                    }
                    // Hairline under the sticky strip (design: border-b).
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(Dock.Rule)
                    )
                }
            }

            // ---- Style carousel ----
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        LabelCaps("Style")
                        Text(styleLabel(style), style = DockType.bodySm, color = Dock.AccentInk)
                    }
                    STYLES.chunked(3).forEach { rowStyles ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowStyles.forEach { s ->
                                val active = s.id == style
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 82.dp)
                                        .clip(Card12)
                                        .background(if (active) Dock.AccentSoft else Dock.Panel)
                                        .border(
                                            1.dp,
                                            if (active) Dock.Accent else Dock.Rule,
                                            Card12,
                                        )
                                        .clickable {
                                            style = s.id
                                            prefs.edit()
                                                .putString(getString(com.mobinshahidi.dock.R.string.pref_key_clock_style), s.id)
                                                .apply()
                                            toast("Clock style: ${s.label}")
                                        }
                                        .padding(8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    StyleSample(s.id, "22:47", DockType.titleLg, Modifier.padding(top = 4.dp))
                                    Text(
                                        s.label,
                                        style = DockType.bodySm,
                                        color = if (active) Dock.AccentInk else Dock.Mid,
                                    )
                                }
                            }
                            repeat(3 - rowStyles.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            // ---- Position ----
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        LabelCaps("Position")
                        Text(positionLabel(position), style = DockType.bodySm, color = Dock.AccentInk)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(999.dp))
                            .background(Dock.Sunk)
                            .border(1.dp, Dock.Rule, RoundedCornerShape(999.dp))
                            .padding(4.dp),
                    ) {
                        listOf("left" to "Left", "center" to "Center", "right" to "Right").forEach { (value, label) ->
                            val active = value == position
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 40.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (active) Dock.Accent else Dock.Sunk)
                                    .clickable {
                                        position = value
                                        prefs.edit()
                                            .putString(getString(com.mobinshahidi.dock.R.string.pref_key_clock_position), value)
                                            .apply()
                                        toast("Position: $label")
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
            }

            // ---- Typography ----
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LabelCaps("Typography")
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(Card12)
                            .background(Dock.Panel)
                            .border(1.dp, Dock.Rule, Card12),
                    ) {
                        // Clock size
                        SliderRow(
                            title = "Clock size",
                            value = clockSize,
                            onChange = { clockSize = it },
                            onCommit = {
                                prefs.edit()
                                    .putInt(getString(com.mobinshahidi.dock.R.string.pref_key_clock_font_size), clockSize)
                                    .apply()
                            },
                        )
                        Divider()
                        // Date size
                        SliderRow(
                            title = "Date size",
                            value = dateSize,
                            onChange = { dateSize = it },
                            onCommit = {
                                prefs.edit()
                                    .putInt(getString(com.mobinshahidi.dock.R.string.pref_key_date_font_size), dateSize)
                                    .apply()
                            },
                        )
                        Divider()
                        // Digit spacing — gap between the clock digits (R4-4)
                        SliderRow(
                            title = "Digit spacing",
                            value = digitSpacing,
                            onChange = { digitSpacing = it },
                            onCommit = {
                                prefs.edit().putInt("clock_digit_spacing", digitSpacing).apply()
                            },
                            range = -10f..60f,
                        )
                        Divider()
                        // Digit weight — Light / Normal / Bold (R4-5)
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("Digit weight", style = DockType.titleMd, color = Dock.Ink)
                                Text(
                                    when (digitWeight) {
                                        "light" -> "Light"
                                        "bold" -> "Bold"
                                        else -> "Normal"
                                    },
                                    style = DockType.bodySm,
                                    color = Dock.Mid,
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                listOf(
                                    "light" to "Light", "normal" to "Normal", "bold" to "Bold",
                                ).forEach { (value, label) ->
                                    val active = value == digitWeight
                                    Box(
                                        modifier = Modifier
                                            .heightIn(min = 36.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(if (active) Dock.AccentSoft else Dock.Sunk)
                                            .border(
                                                1.dp,
                                                if (active) Dock.Accent else Dock.Rule,
                                                RoundedCornerShape(999.dp),
                                            )
                                            .clickable {
                                                digitWeight = value
                                                prefs.edit()
                                                    .putString("clock_digit_weight", value)
                                                    .apply()
                                                toast("Weight: $label")
                                            }
                                            .padding(horizontal = 12.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            label,
                                            style = DockType.labelMd,
                                            color = if (active) Dock.AccentInk else Dock.Mid,
                                        )
                                    }
                                }
                            }
                        }
                        Divider()
                        // Font family chips
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("Font family", style = DockType.titleMd, color = Dock.Ink)
                                Text(
                                    when (font) {
                                        "default" -> "Default"
                                        "serif" -> "Serif"
                                        "monospace" -> "Monospace"
                                        "sans-serif-light" -> "Light"
                                        "sans-serif-thin" -> "Thin"
                                        else -> "Custom"
                                    },
                                    style = DockType.bodySm,
                                    color = Dock.Mid,
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                listOf(
                                    "default" to "Default", "serif" to "Serif",
                                    "monospace" to "Monospace", "sans-serif-light" to "Light",
                                    "sans-serif-thin" to "Thin", "custom" to "Custom",
                                ).forEach { (value, label) ->
                                    val active = value == font
                                    Box(
                                        modifier = Modifier
                                            .heightIn(min = 36.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(if (active) Dock.AccentSoft else Dock.Sunk)
                                            .border(
                                                1.dp,
                                                if (active) Dock.Accent else Dock.Rule,
                                                RoundedCornerShape(999.dp),
                                            )
                                            .clickable {
                                                font = value
                                                prefs.edit()
                                                    .putString(getString(com.mobinshahidi.dock.R.string.pref_key_clock_font), value)
                                                    .apply()
                                                toast("Font: $label")
                                            }
                                            .padding(horizontal = 12.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            label,
                                            style = DockType.labelMd,
                                            color = if (active) Dock.AccentInk else Dock.Mid,
                                        )
                                    }
                                }
                            }
                        }
                        Divider()
                        // Upload font
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clickable {
                                    fontPicker.launch(
                                        arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-opentype")
                                    )
                                }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text("Upload font", style = DockType.titleMd, color = Dock.Ink)
                                Text(
                                    if (customLoaded) "Custom font loaded ✓" else "TTF / OTF",
                                    style = DockType.bodySm,
                                    color = if (customLoaded) Dock.AccentInk else Dock.Mid,
                                )
                            }
                            SymbolsIcon("upload_file", size = 20.dp, color = Dock.Mid)
                        }
                        Divider()
                        // Digit shape row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clickable { nav.navigate("clock_shape") }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text("Digit shape", style = DockType.titleMd, color = Dock.Ink)
                                Text(
                                    shapeSummary(prefs),
                                    style = DockType.bodySm,
                                    color = Dock.AccentInk,
                                )
                            }
                            SymbolsIcon("chevron_right", size = 20.dp, color = Dock.Mid)
                        }
                    }
                }
            }

            // ---- Colors ----
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LabelCaps("Colors")
                        Text(
                            "Per-digit editor →",
                            style = DockType.labelMd,
                            color = Dock.AccentInk,
                            modifier = Modifier.clickable { nav.navigate("clock_colors") },
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(Card12)
                            .background(Dock.Panel)
                            .border(1.dp, Dock.Rule, Card12),
                    ) {
                        colorRows.forEachIndexed { index, row ->
                            if (index > 0) Divider()
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                val value = colorValues[row.key] ?: universalColor
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 36.dp)
                                        .clickable { openColorRow = if (openColorRow == index) -1 else index },
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(row.label, style = DockType.titleMd, color = Dock.Ink)
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            value.uppercase(Locale.getDefault()),
                                            style = DockType.monoSm,
                                            color = Dock.Mid,
                                        )
                                        Box(
                                            Modifier
                                                .size(24.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(parseHex(value) ?: Dock.Mid)
                                                .border(1.dp, Dock.Rule2, RoundedCornerShape(4.dp)),
                                        )
                                    }
                                }
                                if (openColorRow == index) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf(Dock.Accent, Dock.Ink, Dock.Warm, Dock.Mid).forEach { preset ->
                                                Box(
                                                    Modifier
                                                        .size(28.dp)
                                                        .clip(RoundedCornerShape(4.dp))
                                                        .background(preset)
                                                        .border(1.dp, Dock.Rule2, RoundedCornerShape(4.dp))
                                                        .clickable {
                                                            colorValues = colorValues + (row.key to toHex(preset))
                                                            prefs.edit().putString(row.key, toHex(preset)).apply()
                                                        },
                                                )
                                            }
                                        }
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            HexField(
                                                initial = value,
                                                onCommit = { hex ->
                                                    val committed = normalizeHex(hex)
                                                    colorValues = colorValues + (row.key to committed)
                                                    prefs.edit().putString(row.key, committed).apply()
                                                },
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .background(Dock.Sunk)
                                                    .border(1.dp, Dock.Rule, RoundedCornerShape(999.dp))
                                                    .clickable { pickerRow = index },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                SymbolsIcon("palette", size = 18.dp, color = Dock.Mid)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ---- Behavior ----
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LabelCaps("Behavior")
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(Card12)
                            .background(Dock.Panel)
                            .border(1.dp, Dock.Rule, Card12)
                            .padding(horizontal = 16.dp),
                    ) {
                        SwitchRow(
                            title = "24-hour time",
                            sub = if (is24h) "22:47" else "10:47 PM",
                            checked = is24h,
                        ) { value ->
                            is24h = value
                            prefs.edit()
                                .putBoolean(getString(com.mobinshahidi.dock.R.string.pref_key_clock_24h), value)
                                .apply()
                            toast("24-hour time " + (if (value) "enabled" else "disabled"))
                        }
                        Divider()
                        SwitchRow(
                            title = "Minute transition animation",
                            sub = "180ms crossfade",
                            checked = transitionAnim,
                        ) { value ->
                            transitionAnim = value
                            prefs.edit()
                                .putBoolean(getString(com.mobinshahidi.dock.R.string.pref_key_transition_animation), value)
                                .apply()
                            toast("Minute transition " + (if (value) "enabled" else "disabled"))
                        }
                        Divider()
                        SwitchRow(
                            title = "Show date",
                            sub = dateText,
                            checked = showDate,
                        ) { value ->
                            showDate = value
                            prefs.edit()
                                .putBoolean(getString(com.mobinshahidi.dock.R.string.pref_key_show_date), value)
                                .apply()
                            toast("Show date " + (if (value) "enabled" else "disabled"))
                        }
                        Divider()
                        SwitchRow(
                            title = "Show battery %",
                            sub = "Displayed below clock",
                            checked = showBattery,
                        ) { value ->
                            showBattery = value
                            prefs.edit()
                                .putBoolean(getString(com.mobinshahidi.dock.R.string.pref_key_battery_enabled), value)
                                .apply()
                            toast("Show battery % " + (if (value) "enabled" else "disabled"))
                        }
                        Divider()
                        SwitchRow(
                            title = "Shake to wobble",
                            sub = (if (shakeWobble) "On" else "Off") + " · Uses accelerometer",
                            checked = shakeWobble,
                        ) { value ->
                            shakeWobble = value
                            prefs.edit().putBoolean("shake_wobble", value).apply()
                            toast("Shake to wobble " + (if (value) "enabled" else "disabled"))
                        }
                    }
                }
            }
        }

        DockSnackbar(
            message = snackbar,
            onDismiss = { snackbar = null },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 16.dp)
                .widthIn(max = 380.dp),
        )
    }

    // ---- Full color picker (row palette button) ----
    if (pickerRow in colorRows.indices) {
        val row = colorRows[pickerRow]
        ColorPickerDialog(
            initial = colorValues[row.key] ?: universalColor,
            onDismiss = { pickerRow = -1 },
            onConfirm = { hex ->
                colorValues = colorValues + (row.key to hex)
                prefs.edit().putString(row.key, hex).apply()
                pickerRow = -1
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Shared pieces for the Clock suite
// ---------------------------------------------------------------------------

internal data class ColorRowDef(val label: String, val key: String)

internal val CLOCK_COLOR_ROWS = listOf(
    ColorRowDef("Normal", "clock_color_normal"),
    ColorRowDef("Bubble", "clock_color_bubble"),
    ColorRowDef("Neon", "clock_color_neon"),
    ColorRowDef("Gradient", "clock_color_gradient"),
    ColorRowDef("Mono", "clock_color_mono"),
    ColorRowDef("Outline", "clock_color_outline"),
    ColorRowDef("Date color", "date_color"),
    ColorRowDef("Battery color", "battery_color"),
)

/** The colour key the dream reads for a given style (single source of truth). */
internal fun styleColorKey(style: String): String = when (style) {
    "bubble" -> "clock_color_bubble"
    "neon" -> "clock_color_neon"
    "gradient" -> "clock_color_gradient"
    "mono" -> "clock_color_mono"
    "outline" -> "clock_color_outline"
    else -> "clock_color_normal"
}

/**
 * What the Colors section actually lists: one row for the style that is
 * selected (its effective colour key) plus the independent date and battery
 * colours. Listing all six style rows at once buried the row the user came
 * for — Mobin: "just shows me the selected option and date and battery color".
 */
internal fun visibleColorRows(style: String): List<ColorRowDef> {
    val styleRow = CLOCK_COLOR_ROWS.firstOrNull { it.key == styleColorKey(style) }
        ?: CLOCK_COLOR_ROWS.first()
    return listOf(styleRow) + CLOCK_COLOR_ROWS.takeLast(2)
}

internal fun toHex(color: Color): String = String.format(
    Locale.US, "#%06x", (0xFFFFFF and color.toArgb())
)

private fun Color.toArgb(): Int = android.graphics.Color.argb(
    (alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt()
)

/** Header sub-line shared by Clock and the Digit-shape screen. */
internal fun shapeSummary(prefs: android.content.SharedPreferences): String {
    val mode = prefs.getString("digit_size_mode", "per_digit") ?: "per_digit"
    if (mode == "uniform") {
        val scale = prefs.getInt("digit_shape_uniform", 100)
        return "Uniform · $scale%"
    }
    val map = parseShapeMap(prefs)
    val h1 = map["h1"] ?: (100 to 100)
    val m2 = map["m2"] ?: (100 to 100)
    return "Each digit · H1 ${h1.first}×${h1.second}% · M2 ${m2.first}×${m2.second}%"
}

internal fun parseShapeMap(prefs: android.content.SharedPreferences): Map<String, Pair<Int, Int>> {
    val raw = prefs.getString("digit_shape_map", null) ?: return emptyMap()
    return raw.split(",").mapNotNull { part ->
        val pieces = part.split(":")
        if (pieces.size != 2) return@mapNotNull null
        val wh = pieces[1].split("x")
        if (wh.size != 2) return@mapNotNull null
        val w = wh[0].toIntOrNull() ?: return@mapNotNull null
        val h = wh[1].toIntOrNull() ?: return@mapNotNull null
        pieces[0] to (w to h)
    }.toMap()
}

internal fun saveShapeMap(prefs: android.content.SharedPreferences, map: Map<String, Pair<Int, Int>>) {
    val value = DIGIT_ELS.joinToString(",") { el ->
        val wh = map[el.id] ?: (100 to 100)
        "${el.id}:${wh.first}x${wh.second}"
    }
    prefs.edit().putString("digit_shape_map", value).apply()
}

/** Renders "22:47" in the look of the given style (cards + preview). */
@Composable
internal fun StyleSample(styleId: String, text: String, base: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier) {
    val outline = styleId == "outline"
    val styled = base.copy(
        fontFamily = if (styleId == "mono") SourceCodePro else WixMadefor,
        fontWeight = when (styleId) {
            "bubble" -> FontWeight.Bold
            "neon" -> FontWeight.Medium
            else -> FontWeight.SemiBold
        },
        color = when (styleId) {
            "default", "neon" -> Dock.AccentInk
            "bubble", "mono" -> Dock.Ink
            "gradient" -> Dock.Warm
            else -> Dock.Mid
        },
        letterSpacing = when (styleId) {
            "bubble" -> 1.sp
            "neon" -> 2.sp
            else -> base.letterSpacing
        },
    )
    if (outline) {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(4.dp))
                .border(1.dp, Dock.Accent, RoundedCornerShape(4.dp))
                .padding(horizontal = 4.dp),
        ) {
            Text(text, style = styled)
        }
    } else {
        Text(text, style = styled, modifier = modifier)
    }
}

@Composable
private fun Divider() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Dock.Rule)
    )
}

@Composable
private fun SliderRow(
    title: String,
    value: Int,
    onChange: (Int) -> Unit,
    onCommit: () -> Unit,
    range: ClosedFloatingPointRange<Float> = 50f..150f,
) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = Dock.Accent,
                activeTrackColor = Dock.Accent,
                inactiveTrackColor = Dock.Sunk,
            ),
        )
    }
}

@Composable
private fun SwitchRow(title: String, sub: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = DockType.titleMd, color = Dock.Ink)
            Text(sub, style = DockType.bodySm, color = Dock.Mid)
        }
        DockSwitch(on = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
internal fun HexField(initial: String, onCommit: (String) -> Unit) {
    var text by remember(initial) { mutableStateOf(initial) }
    Box(
        modifier = Modifier
            .width(104.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(Dock.Sunk)
            .border(1.dp, Dock.Rule2, RoundedCornerShape(4.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        androidx.compose.foundation.text.BasicTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            textStyle = DockType.monoSm.copy(color = Dock.Ink),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(Dock.Accent),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                if (text.isEmpty()) {
                    Text("#000000", style = DockType.monoSm, color = Dock.Faint)
                }
                inner()
            },
        )
    }
    // Commit the moment a full valid hex exists — a debounce used to eat the
    // edit when Done was tapped within the window.
    LaunchedEffect(text) {
        if (isHex(text) && !normalizeHex(text).equals(normalizeHex(initial), ignoreCase = true)) {
            onCommit(normalizeHex(text))
        }
    }
}
