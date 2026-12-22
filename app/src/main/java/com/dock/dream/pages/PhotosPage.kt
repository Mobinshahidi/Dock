package com.dock.dream.pages

import android.content.Context
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import androidx.preference.PreferenceManager
import com.dock.R
import com.dock.dream.AnimatedClockView
import com.dock.slideshow.PhotoSlideshowManager
import com.dock.ui.ClockFaceConfig

/** The photo slideshow page, with an optional clock in one of six corners. */
class PhotosPage(context: Context) : DreamPage {

    private val appContext = context
    override val view: View = LayoutInflater.from(context).inflate(R.layout.page_photos, null)

    private val manager = PhotoSlideshowManager.getInstance(context)
    private val clock: AnimatedClockView = view.findViewById(R.id.photos_clock)
    private val prefs = PreferenceManager.getDefaultSharedPreferences(context)

    override fun attach() {
        manager.init(
            view.findViewById(R.id.slideshow_front),
            view.findViewById(R.id.slideshow_back),
            view.findViewById(R.id.scrim_overlay)
        )
        applyClockConfig()
    }

    override fun detach() {
        manager.stop()
        clock.stop()
    }

    /** Only the visible page keeps the slideshow cycling and the clock ticking. */
    override fun resume() {
        applyClockConfig()
        if (manager.isEnabled()) manager.start()
        if (clock.visibility == View.VISIBLE) clock.start()
    }

    override fun pause() {
        manager.stop()
        clock.stop()
    }

    /**
     * Reads the slideshow clock prefs: `photos_clock_enabled` (default on),
     * `photos_clock_pos` = off | top-left | top-center | top-right |
     * bottom-left | bottom-center | bottom-right (default bottom-center).
     */
    private fun applyClockConfig() {
        val pos = prefs.getString("photos_clock_pos", "bottom-center") ?: "bottom-center"
        val enabled = prefs.getBoolean("photos_clock_enabled", true) && pos != "off"
        if (!enabled) {
            clock.visibility = View.GONE
            clock.stop()
            return
        }
        clock.visibility = View.VISIBLE
        val (vertical, horizontal) = pos.split("-").let { parts ->
            (parts.getOrNull(0) ?: "bottom") to (parts.getOrNull(1) ?: "center")
        }
        var g = 0
        g = g or when (vertical) {
            "top" -> Gravity.TOP
            else -> Gravity.BOTTOM
        }
        g = g or when (horizontal) {
            "left" -> Gravity.START
            "right" -> Gravity.END
            else -> Gravity.CENTER_HORIZONTAL
        }
        val lp = clock.layoutParams as? FrameLayout.LayoutParams
        if (lp != null && lp.gravity != g) {
            lp.gravity = g
            clock.layoutParams = lp
        }
        val base = appContext.resources.getDimension(R.dimen.photos_clock_text_size)
        ClockFaceConfig.apply(
            view = clock,
            prefs = prefs,
            baseSizePx = base,
            dimmed = prefs.getBoolean("oled_mode", false),
        )
    }
}
