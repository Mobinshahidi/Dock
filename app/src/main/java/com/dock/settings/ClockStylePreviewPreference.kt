package com.dock.settings

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.util.AttributeSet
import android.widget.FrameLayout
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceViewHolder
import com.dock.R
import com.dock.dream.AnimatedClockView
import java.util.Calendar

/**
 * A non-interactive Settings row that renders a small live [AnimatedClockView]
 * in the currently-selected clock style, so the user sees the effect (including
 * idle animation) without leaving Settings.
 *
 * The hosted clock owns ticking + animators; [stopPreview] (called from the
 * fragment's onPause) cancels them so nothing leaks while Settings is
 * backgrounded. [refresh] re-reads prefs when a relevant preference changes.
 */
class ClockStylePreviewPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : Preference(context, attrs) {

    private var clockView: AnimatedClockView? = null
    private var running = false

    init {
        layoutResource = R.layout.preference_clock_preview
        isSelectable = false
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        // Release any previously-bound instance (view recycling) before adopting
        // the new one, so we never leave an orphaned ticking clock behind.
        clockView?.stop()
        clockView = holder.itemView.findViewById(R.id.preview_clock)
        applyStyle()
        if (running) clockView?.start()
    }

    fun startPreview() {
        running = true
        applyStyle()
        clockView?.start()
    }

    fun stopPreview() {
        running = false
        clockView?.stop()
    }

    fun refresh() {
        applyStyle()
        if (running) clockView?.start()
    }

    private fun applyStyle() {
        val v = clockView ?: return
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)

        // Detect current night mode to adapt preview background and default colors.
        val nightModeFlags = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val isNight = nightModeFlags == Configuration.UI_MODE_NIGHT_YES

        // Update preview container background to match the current theme.
        val container = v.parent as? FrameLayout
        if (container != null) {
            container.setBackgroundResource(
                if (isNight) R.color.bg_dark else R.color.settings_surface
            )
        }

        val defaultClockColor = if (isNight) "#c3c2b7" else "#2B2A28"

        val style = prefs.getString(context.getString(R.string.pref_key_clock_style), "default") ?: "default"

        // Resolve the color using the same per-style key + fallback logic as the
        // real dream clock (DockDreamService), so the preview never shows a
        // stale/wrong style's color.
        val styleColorKey = when (style) {
            "bubble" -> R.string.pref_key_clock_color_bubble
            "neon" -> R.string.pref_key_clock_color_neon
            "gradient" -> R.string.pref_key_clock_color_gradient
            "mono" -> R.string.pref_key_clock_color_mono
            "outline" -> R.string.pref_key_clock_color_outline
            else -> R.string.pref_key_clock_color_normal
        }
        val colorHex = prefs.getString(context.getString(styleColorKey), null)
            ?: prefs.getString(context.getString(R.string.pref_key_clock_color), defaultClockColor)
            ?: defaultClockColor
        try { v.clockColor = Color.parseColor(colorHex) } catch (_: Exception) {}

        // Per-digit bubble colors.
        val digitColorsStr = prefs.getString(context.getString(R.string.pref_key_clock_color_bubble), null)
        v.bubbleDigitColors = if (digitColorsStr != null) {
            try { digitColorsStr.split(",").map { Color.parseColor(it.trim()) }.toIntArray() } catch (_: Exception) { null }
        } else null

        // Multi-stop gradient colors.
        val gradStr = prefs.getString(context.getString(R.string.pref_key_clock_color_gradient), null)
        v.gradientColors = if (gradStr != null) {
            try {
                val parts = gradStr.split(",").map { Color.parseColor(it.trim()) }
                if (parts.size >= 2) parts.toIntArray() else null
            } catch (_: Exception) { null }
        } else null

        val fontOption = prefs.getString(context.getString(R.string.pref_key_clock_font), "default") ?: "default"
        v.clockTypeface = when (fontOption) {
            "serif" -> Typeface.SERIF
            "monospace" -> Typeface.MONOSPACE
            "sans-serif-light" -> Typeface.create("sans-serif-light", Typeface.NORMAL)
            "sans-serif-thin" -> Typeface.create("sans-serif-thin", Typeface.NORMAL)
            "custom" -> {
                val f = prefs.getString(context.getString(R.string.pref_key_clock_font_file), null)
                if (f != null) try { Typeface.createFromFile(f) } catch (_: Exception) { Typeface.DEFAULT }
                else Typeface.DEFAULT
            }
            else -> Typeface.DEFAULT
        }

        // Fixed compact size for the preview row (the global font-size % is for
        // the real dream clock, out of scope here).
        v.clockSize = 56f * context.resources.displayMetrics.density

        val oled = prefs.getBoolean(context.getString(R.string.pref_key_oled_mode), false)
        v.dimmed = oled || isNightDimActive(prefs)

        v.is24Hour = prefs.getBoolean(context.getString(R.string.pref_key_clock_24h), true)

        v.clockStyle = when (style) {
            "bubble" -> AnimatedClockView.ClockStyle.BUBBLE
            "bubblefonts" -> AnimatedClockView.ClockStyle.BUBBLE_FONTS
            "neon" -> AnimatedClockView.ClockStyle.NEON
            "mono" -> AnimatedClockView.ClockStyle.MONO
            "gradient" -> AnimatedClockView.ClockStyle.GRADIENT
            "outline" -> AnimatedClockView.ClockStyle.OUTLINE
            else -> AnimatedClockView.ClockStyle.DEFAULT
        }
    }

    private fun isNightDimActive(prefs: SharedPreferences): Boolean {
        if (!prefs.getBoolean(context.getString(R.string.pref_key_night_dim), true)) return false
        val start = prefs.getString(context.getString(R.string.pref_key_night_dim_start), "22")?.toIntOrNull() ?: 22
        val end = prefs.getString(context.getString(R.string.pref_key_night_dim_end), "7")?.toIntOrNull() ?: 7
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return if (start <= end) hour in start until end else (hour >= start || hour < end)
    }
}
