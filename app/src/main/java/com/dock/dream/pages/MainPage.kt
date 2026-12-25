package com.dock.dream.pages

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.TextClock
import com.dock.R
import com.dock.dream.AnimatedClockView
import com.dock.dream.BatteryIconView
import com.dock.slideshow.PhotoSlideshowManager
import com.dock.ui.MainItems
import com.dock.widget.WidgetCanvasLayout
import com.dock.widget.WidgetHostManager

/**
 * The Main page: clock, date and battery, up to 4 widget slots and the
 * optional photo-slideshow background, all on one screen.
 *
 * The clock items and the widget slots are children of the SAME
 * [WidgetCanvasLayout], registered before the widget manager binds, so the
 * page's own content and the widgets resolve into one non-overlapping
 * layout — and what Edit dock arranges IS what the screensaver renders.
 */
class MainPage(context: Context, private val isLandscape: Boolean) : DreamPage {

    override val view: View = LayoutInflater.from(context).inflate(R.layout.page_main, null)

    val canvas: WidgetCanvasLayout = view.findViewById(R.id.widget_rail)
    val clockDisplay: AnimatedClockView = view.findViewById(R.id.clock_display)
    val dateDisplay: TextClock = view.findViewById(R.id.date_display)
    val batteryRow: LinearLayout = view.findViewById(R.id.battery_row)
    val batteryIcon: BatteryIconView = view.findViewById(R.id.battery_icon)
    val batteryStatus: TextView = view.findViewById(R.id.battery_status)

    private val widgetManager = WidgetHostManager.getInstance(context)
    private val slideshow = PhotoSlideshowManager.getInstance(context)
    private val prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)

    init {
        // Registration order matters: the items become this canvas's first
        // children, the widget manager appends the slot containers after.
        canvas.registerItem(clockDisplay, MainItems.CLOCK, MainItems.rects(MainItems.CLOCK))
        canvas.registerItem(dateDisplay, MainItems.DATE, MainItems.rects(MainItems.DATE))
        canvas.registerItem(batteryRow, MainItems.BATTERY, MainItems.rects(MainItems.BATTERY))
        canvas.onItemsLaidOut = {
            MainItems.applySizes(prefs, canvas, clockDisplay, dateDisplay, batteryStatus, batteryIcon)
        }
    }

    override fun attach() {
        slideshow.init(
            view.findViewById<ImageView>(R.id.slideshow_front),
            view.findViewById<ImageView>(R.id.slideshow_back),
            view.findViewById(R.id.scrim_overlay),
        )
        // Visibility before the first resolve: a hidden date or battery row
        // must not reserve a rect (and a shown one must take part in the
        // overlap check from the very first frame).
        MainItems.applyVisibility(prefs, dateDisplay, batteryStatus, batteryIcon)
        widgetManager.bindPage(canvas, isLandscape, 1)
    }

    override fun detach() {
        slideshow.stop()
        widgetManager.stop()
    }

    /** Only the visible page keeps the clock ticking and the photos cycling. */
    override fun resume() {
        clockDisplay.start()
        widgetManager.showPage(canvas)
        if (slideshow.isEnabled()) slideshow.start()
    }

    override fun pause() {
        clockDisplay.stop()
        slideshow.stop()
    }
}
