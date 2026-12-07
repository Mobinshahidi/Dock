package com.nousresearch.dock.dream.pages

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextClock
import com.nousresearch.dock.R
import com.nousresearch.dock.dream.AnimatedClockView

/** The clock & date page. */
class ClockPage(context: Context) : DreamPage {

    override val view: View = LayoutInflater.from(context).inflate(R.layout.page_clock, null)

    val clockContainer: LinearLayout = view.findViewById(R.id.clock_container)
    val clockDisplay: AnimatedClockView = view.findViewById(R.id.clock_display)
    val dateDisplay: TextClock = view.findViewById(R.id.date_display)

    override fun attach() {}
    override fun detach() {}

    /** Only the visible page keeps the clock animating. */
    override fun resume() {
        clockDisplay.start()
    }

    override fun pause() {
        clockDisplay.stop()
    }
}
