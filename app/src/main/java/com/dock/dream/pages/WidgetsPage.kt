package com.dock.dream.pages

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import com.dock.R
import com.dock.widget.WidgetHostManager

/** The hosted Android widgets, laid out across the whole screen. */
class WidgetsPage(
    context: Context,
    private val isLandscape: Boolean,
    val pageNum: Int = 1,
) : DreamPage {

    override val view: View = LayoutInflater.from(context).inflate(R.layout.page_widgets, null)

    private val rail: com.dock.widget.WidgetCanvasLayout = view.findViewById(R.id.widget_rail)
    private val manager = WidgetHostManager.getInstance(context)

    override fun attach() {
        // Each widget page keeps its own binding (slot containers + host
        // views) for the whole dream. bindPage() creates it once and leaves
        // every other page's views alone, so a page swap never detaches a
        // widget view (the Users widget re-queries its list adapter on
        // detach/attach and flashed on every page change).
        manager.bindPage(rail, isLandscape, pageNum)
    }

    override fun detach() {
        manager.stop()
    }

    override fun resume() {
        // Just make this page the one the manager talks about; the views are
        // already in place and stay attached.
        manager.showPage(rail)
    }

    override fun pause() {}
}
