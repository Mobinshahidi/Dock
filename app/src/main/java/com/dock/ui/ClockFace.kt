package com.dock.ui

import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.dock.dream.AnimatedClockView
import com.dock.dream.BatteryIconView
import com.dock.widget.WidgetCanvasLayout
import kotlin.math.roundToInt

/**
 * Bumped whenever a clock preference changes, so every live [ClockFace]
 * re-applies its config.
 *
 * SharedPreferences is not Compose state: a slider that only wrote the pref on
 * release left the preview rendering the previous value, because nothing
 * recomposed and `AndroidView.update` never ran (R9-3). The listener below
 * turns any pref write into a state change every clock face reads.
 */
object ClockFaceRevision {
    val value = mutableStateOf(0)

    /** Call after writing a clock pref so every live face re-applies. */
    fun bump() {
        value.value++
    }
}

/**
 * One clock renderer for every surface (R6-7).
 *
 * The dream, the Clock screen's sticky preview, the Home hero and the style
 * samples all run the very same [AnimatedClockView] configured by the very
 * same [ClockFaceConfig.apply] from the very same prefs, so they cannot drift
 * apart any more — which is also what makes a style tap update the preview
 * immediately (R6-5): the preview is the real renderer, reconfigured on every
 * recomposition.
 */
object ClockFaceConfig {

    /** Parses `#rrggbb` / `#aarrggbb`, or null when unusable. */
    fun colorOrNull(hex: String?): Int? {
        if (hex.isNullOrBlank()) return null
        return try {
            Color.parseColor(hex.trim())
        } catch (e: Exception) {
            null
        }
    }

    /** The hex the selected style falls back to (`clock_color_*` → `clock_color`). */
    fun styleColorHex(prefs: SharedPreferences, styleOverride: String? = null): String {
        val style = styleOverride ?: (prefs.getString("clock_style", "default") ?: "default")
        val styleColorKey = when (style) {
            "bubble" -> "clock_color_bubble"
            "neon" -> "clock_color_neon"
            "gradient" -> "clock_color_gradient"
            "mono" -> "clock_color_mono"
            "outline" -> "clock_color_outline"
            else -> "clock_color_normal"
        }
        return prefs.getString(styleColorKey, null)
            ?: prefs.getString("clock_color", "#c3c2b7")
            ?: "#c3c2b7"
    }

    /**
     * Applies every clock-rendering pref to [view].
     *
     * @param baseSizePx the surface's own 100% size (the dream uses the
     *   `clock_text_size` dimen, the previews a smaller one) — everything
     *   else is identical across surfaces on purpose.
     * @param styleOverride forces a style instead of reading `clock_style`,
     *   for the style samples that have to show every style at once.
     */
    fun apply(
        view: AnimatedClockView,
        prefs: SharedPreferences,
        baseSizePx: Float,
        dimmed: Boolean = false,
        styleOverride: String? = null,
    ) {
        // Fixed base size: the rendered size comes from the element's canvas
        // rect (MainItems.applySizes), so the retired clock_font_size slider
        // no longer scales anything — a removed control must not keep a stored
        // value alive behind the scenes.
        view.clockSize = baseSizePx

        // Digit spacing (percent of the clock size) and weight.
        val spacingPct = prefs.getInt("clock_digit_spacing", 0)
        view.digitSpacingPercent = spacingPct
        view.digitWeight = prefs.getString("clock_digit_weight", "normal") ?: "normal"

        view.clockTypeface = when (prefs.getString("clock_font", "default")) {
            "serif" -> Typeface.SERIF
            "monospace" -> Typeface.MONOSPACE
            "sans-serif-light" -> Typeface.create("sans-serif-light", Typeface.NORMAL)
            "sans-serif-thin" -> Typeface.create("sans-serif-thin", Typeface.NORMAL)
            "custom" -> prefs.getString("clock_font_file", null)?.let { path ->
                try {
                    Typeface.createFromFile(path)
                } catch (e: Exception) {
                    Typeface.DEFAULT
                }
            } ?: Typeface.DEFAULT
            else -> Typeface.DEFAULT
        }

        view.animEnabled = prefs.getBoolean("transition_animation", true) &&
            !prefs.getBoolean("battery_saver_preset", true)
        view.is24Hour = prefs.getBoolean("clock_24h", true)
        view.dimmed = dimmed || prefs.getBoolean("oled_mode", false)

        val style = styleOverride ?: (prefs.getString("clock_style", "default") ?: "default")
        view.clockStyle = when (style) {
            "bubble" -> AnimatedClockView.ClockStyle.BUBBLE
            "neon" -> AnimatedClockView.ClockStyle.NEON
            "mono" -> AnimatedClockView.ClockStyle.MONO
            "gradient" -> AnimatedClockView.ClockStyle.GRADIENT
            "outline" -> AnimatedClockView.ClockStyle.OUTLINE
            else -> AnimatedClockView.ClockStyle.DEFAULT
        }

        // Per-style colour, falling back to the universal one.
        colorOrNull(styleColorHex(prefs, style))?.let { view.clockColor = it }

        // Per-digit colour layer (the same keys the settings preview writes).
        val digitMode = prefs.getString("clock_digit_color_mode", "per_digit") ?: "per_digit"
        val digitMap = parseDigitColors(prefs.getString("clock_digit_colors", null))
        val perDigit = if (digitMode == "per_digit") {
            DIGIT_ELS.mapNotNull { el -> colorOrNull(digitMap[el.id]) }
                .takeIf { it.size == DIGIT_ELS.size }
        } else {
            null
        }
        view.digitColors = perDigit?.toIntArray()
        // The bubble style draws its own per-glyph path; feed it the same values.
        view.bubbleDigitColors = perDigit?.toIntArray()

        if (digitMode == "uniform") {
            colorOrNull(prefs.getString("clock_color_uniform", null))?.let { view.clockColor = it }
        }

        // Per-digit shape (width x height %).
        val shapeMode = prefs.getString("digit_size_mode", "per_digit") ?: "per_digit"
        val uniformShape = prefs.getInt("digit_shape_uniform", 100)
        val shapeMap = parseShapeMap(prefs)
        view.digitShapes = FloatArray(DIGIT_ELS.size * 2).also { arr ->
            DIGIT_ELS.forEachIndexed { i, el ->
                val (w, h) = if (shapeMode == "per_digit") {
                    shapeMap[el.id] ?: (100 to 100)
                } else {
                    uniformShape to uniformShape
                }
                arr[i * 2] = w / 100f
                arr[i * 2 + 1] = h / 100f
            }
        }

        // Gradient style colours — comma-separated hex list of 2+ colours.
        prefs.getString("clock_color_gradient", null)?.let { raw ->
            try {
                val parts = raw.split(",").map { Color.parseColor(it.trim()) }
                view.gradientColors = if (parts.size >= 2) parts.toIntArray() else null
            } catch (e: Exception) {
                view.gradientColors = null
            }
        }
    }
}

/**
 * The clock face as a Compose element: a real [AnimatedClockView] running the
 * shared [ClockFaceConfig]. Used by the Clock preview, the Home hero and the
 * style samples so all of them match the screensaver.
 */
@Composable
fun ClockFace(
    prefs: SharedPreferences,
    modifier: Modifier = Modifier,
    sizeSp: Float = 44f,
    dimmed: Boolean = false,
    styleOverride: String? = null,
) {
    val context = LocalContext.current
    val baseSizePx = with(LocalDensity.current) { sizeSp.sp.toPx() }
    var clockView: AnimatedClockView? = null

    // Read the revision so this composable recomposes on any clock pref write,
    // and re-apply below — that is what makes every control real time (R9-3).
    val revision = ClockFaceRevision.value
    val prefListener = remember(prefs) {
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            ClockFaceRevision.bump()
        }
    }
    DisposableEffect(prefs) {
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(prefListener) }
    }

    AndroidView(
        factory = { ctx ->
            AnimatedClockView(ctx, null).also {
                clockView = it
                it.start()
            }
        },
        update = { view ->
            // `revision` is read here on purpose: it makes this lambda a new
            // instance whenever a pref changed, so the node is not skipped.
            @Suppress("UNUSED_VARIABLE")
            val applied = revision
            ClockFaceConfig.apply(view, prefs, baseSizePx, dimmed, styleOverride)
            view.invalidate()
        },
        modifier = modifier,
    )

    DisposableEffect(Unit) {
        onDispose { clockView?.stop() }
    }
}

/**
 * The Main page's three non-widget canvas items: their rect key bases
 * (default prefs, orientation-suffixed exactly like `slot_rect_*`), their
 * first-run rects, and the rect-derived sizing the dream and Edit dock both
 * apply — so the two surfaces cannot drift apart, and the old clock/date
 * size sliders have one owner instead of two.
 */
object MainItems {
    const val CLOCK = "main_item_clock"
    const val DATE = "main_item_date"
    const val BATTERY = "main_item_battery"

    val ALL = listOf(CLOCK, DATE, BATTERY)

    /** First-run rects as (portrait, landscape), seeded once per orientation. */
    fun rects(key: String): Pair<FloatArray, FloatArray> = when (key) {
        CLOCK -> floatArrayOf(0.08f, 0.30f, 0.84f, 0.22f) to
            floatArrayOf(0.04f, 0.22f, 0.52f, 0.40f)
        DATE -> floatArrayOf(0.08f, 0.55f, 0.42f, 0.07f) to
            floatArrayOf(0.04f, 0.66f, 0.30f, 0.16f)
        else -> floatArrayOf(0.54f, 0.55f, 0.38f, 0.07f) to
            floatArrayOf(0.36f, 0.66f, 0.20f, 0.16f)
    }

    /**
     * Mirror the dream's visibility rules onto an editing surface: the date
     * and the battery row are canvas items whose own visibility lives in
     * prefs, and nothing outside the dream ever applies it — without this the
     * battery row stayed GONE in Edit dock, so it never took part in the
     * overlap resolve and a widget could be dropped straight onto its rect.
     */
    fun applyVisibility(
        prefs: SharedPreferences,
        date: TextClock?,
        batteryStatus: TextView?,
        batteryIcon: BatteryIconView?,
    ) {
        date?.visibility =
            if (prefs.getBoolean("show_date", true)) View.VISIBLE else View.GONE
        val batteryOn = prefs.getBoolean("battery_enabled", true)
        val vis = if (batteryOn) View.VISIBLE else View.GONE
        batteryStatus?.visibility = vis
        batteryIcon?.visibility = vis
        // The dream fills the readout from its battery receiver; the editor
        // has no receiver, so seed it once from the sticky broadcast.
        if (batteryOn && batteryStatus != null && batteryStatus.text.isNullOrBlank()) {
            val sticky = batteryStatus.context.registerReceiver(
                null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED),
            )
            val level = sticky?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = sticky?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (level >= 0 && scale > 0) batteryStatus.text = "${level * 100 / scale}%"
        }
    }

    /**
     * Date and battery colours, the same fallback chain the dream applies
     * (own key, else the selected style's colour). Without this the editor
     * rendered both with the XML default while the screensaver used his.
     */
    fun applyColors(
        prefs: SharedPreferences,
        date: TextClock?,
        batteryStatus: TextView?,
        batteryIcon: BatteryIconView?,
    ) {
        val fallback = ClockFaceConfig.styleColorHex(prefs)
        val dateHex = prefs.getString("date_color", null) ?: fallback
        try {
            date?.setTextColor(Color.parseColor(dateHex))
        } catch (_: Exception) {
        }
        val batteryHex = prefs.getString("battery_color", null) ?: fallback
        try {
            val c = Color.parseColor(batteryHex)
            batteryStatus?.setTextColor(c)
            batteryIcon?.iconColor = c
        } catch (_: Exception) {
        }
    }

    /** First-run box height of an item in one orientation. */
    private fun baseHeight(key: String, landscape: Boolean): Float =
        if (landscape) rects(key).second[3] else rects(key).first[3]

    /**
     * The item's current box height as a percentage of its first-run box, for
     * the Clock settings size sliders. Reads the rect for the phone's current
     * orientation (the same `_p` / `_l` keys Edit dock and the dream use).
     */
    fun sizePercent(prefs: SharedPreferences, key: String, landscape: Boolean): Int {
        val suffix = if (landscape) "_l" else "_p"
        val raw = prefs.getString(key + suffix, null) ?: return 100
        val h = raw.split(",").getOrNull(3)?.trim()?.toFloatOrNull() ?: return 100
        val base = baseHeight(key, landscape)
        if (base <= 0f) return 100
        return (h / base * 100f).roundToInt().coerceIn(SIZE_MIN_PCT, SIZE_MAX_PCT)
    }

    /**
     * Size slider: scale [key]'s box about its centre so its height becomes
     * [pct]% of the first-run box (width keeps its aspect). Writes the rect
     * for the given orientation only — the layout is per orientation.
     */
    fun setSizePercent(
        prefs: SharedPreferences,
        key: String,
        landscape: Boolean,
        pct: Int,
    ) {
        val suffix = if (landscape) "_l" else "_p"
        val raw = prefs.getString(key + suffix, null) ?: return
        val parts = raw.split(",").mapNotNull { it.trim().toFloatOrNull() }
        if (parts.size != 4) return
        val (x, y, w, h) = parts
        if (h <= 0f || w <= 0f) return
        val nh = (baseHeight(key, landscape) * pct / 100f).coerceIn(MIN_FRAC, 1f)
        val f = nh / h
        val nw = (w * f).coerceIn(MIN_FRAC, 1f)
        val cx = x + w / 2f
        val cy = y + h / 2f
        val nx = (cx - nw / 2f).coerceIn(0f, 1f - nw)
        val ny = (cy - nh / 2f).coerceIn(0f, 1f - nh)
        prefs.edit().putString(
            key + suffix,
            "%.4f,%.4f,%.4f,%.4f".format(java.util.Locale.ROOT, nx, ny, nw, nh),
        ).apply()
    }

    const val SIZE_MIN_PCT = 40
    const val SIZE_MAX_PCT = 200
    private const val MIN_FRAC = 0.02f

    /**
     * Derive every item's rendered size from its canvas rect. Items whose
     * rect is missing (hidden date, switched-off battery) are simply skipped.
     */
    fun applySizes(
        canvas: WidgetCanvasLayout,
        clock: AnimatedClockView?,
        date: TextClock?,
        batteryStatus: TextView?,
        batteryIcon: BatteryIconView?,
    ) {
        canvas.itemRectPx(CLOCK)?.let { r ->
            val c = clock ?: return@let
            if (r.width() > 0f && r.height() > 0f) {
                c.clockSize = c.fitToBox(r.width().toInt(), r.height().toInt())
            }
        }

        // DATE: one line of text fitted to BOTH box dimensions and centred in
        // the box. Measuring at a unit text size gives the exact ratio, so a
        // wide box no longer gets text that only fits the height (clipped or
        // top-left) and a narrow box shrinks cleanly instead of hanging out.
        canvas.itemRectPx(DATE)?.let { r ->
            val d = date ?: return@let
            if (r.width() <= 0f || r.height() <= 0f) return@let
            val text = d.text?.toString()?.takeIf { it.isNotBlank() } ?: "EEE · MMM d"
            d.setTextSize(TypedValue.COMPLEX_UNIT_PX, 1f)
            val p = d.paint
            val fm = p.fontMetrics
            val relH = (fm.descent - fm.ascent + fm.leading).takeIf { it > 0f } ?: 1.2f
            val relW = p.measureText(text).takeIf { it > 0f } ?: 1f
            val size = minOf(r.height() / relH, r.width() / relW).coerceAtLeast(1f)
            d.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
            if (d.gravity != Gravity.CENTER) d.gravity = Gravity.CENTER
        }

        // BATTERY: icon + gap + "100%" as ONE row that scales uniformly to fit
        // the box in BOTH directions, centred. The old code sized text and
        // icon from the box height alone with fixed dp margins, so a narrow
        // box clipped the text and the icon swamped it; icon height now
        // equals the text size (the old page had a 12dp icon beside 12sp
        // text) and the gap scales with it.
        canvas.itemRectPx(BATTERY)?.let { r ->
            if (r.width() <= 0f || r.height() <= 0f) return@let
            val txt = batteryStatus
            val label = txt?.text?.toString()?.takeIf { it.isNotBlank() } ?: "100%"
            var relTextW = 0f
            var relLineH = 1.2f
            txt?.let { t ->
                t.setTextSize(TypedValue.COMPLEX_UNIT_PX, 1f)
                val fm = t.paint.fontMetrics
                relLineH = (fm.descent - fm.ascent + fm.leading).takeIf { it > 0f } ?: 1.2f
                relTextW = t.paint.measureText(label).coerceAtLeast(1f)
            }
            // Battery icon aspect (20 x 12) and the gap, both in text-size units.
            val iconRelW = 20f / 12f
            val gapRel = 0.4f
            val relRowW = iconRelW + gapRel + relTextW
            val size = minOf(r.height() / relLineH, r.width() / relRowW).coerceAtLeast(1f)
            txt?.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
            val iconH = size.roundToInt().coerceAtLeast(1)
            val iconW = (iconH * iconRelW).roundToInt().coerceAtLeast(1)
            batteryIcon?.let { icon ->
                (icon.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                    if (lp.width != iconW || lp.height != iconH || lp.marginStart != 0 ||
                        lp.gravity != Gravity.CENTER_VERTICAL
                    ) {
                        lp.width = iconW
                        lp.height = iconH
                        lp.marginStart = 0
                        lp.gravity = Gravity.CENTER_VERTICAL
                        icon.layoutParams = lp
                    }
                }
            }
            txt?.let { t ->
                (t.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                    val gap = (size * gapRel).roundToInt().coerceAtLeast(0)
                    if (lp.marginStart != gap || lp.gravity != Gravity.CENTER_VERTICAL) {
                        lp.marginStart = gap
                        lp.gravity = Gravity.CENTER_VERTICAL
                        t.layoutParams = lp
                    }
                }
                // Centre the whole row in its box.
                (t.parent as? LinearLayout)?.let { row ->
                    val g = Gravity.CENTER
                    if (row.gravity != g) row.gravity = g
                }
            }
        }
    }
}
