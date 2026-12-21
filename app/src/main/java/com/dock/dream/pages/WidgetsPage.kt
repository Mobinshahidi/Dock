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
        // stop → init → start: always rebind from prefs, even when the
        // editor left the host running (real-time sync of add/remove).
        // pageNum decides which page's widgets this rail binds — the manager
        // is a singleton, so only the visible page is attached at a time.
        manager.stop()
        manager.init(rail, isLandscape, pageNum = pageNum)
        manager.start()
    }

    override fun detach() {
        manager.stop()
    }

    /**
     * The host manager is a singleton and binds one rail at a time, so with
     * more than one widget page only the last attach() won and the other page
     * stayed empty. Swiping to a widget page rebinds here when the manager is
     * not already on this rail (and leaves it alone when it is, so returning
     * to a page does not rebuild its widgets).
     */
    override fun resume() {
        if (!manager.isBoundTo(rail, pageNum)) attach()
    }

    // Keep the binding while the page is off screen: all pages stay alive in
    // the pager, and pausing would only make the next resume rebuild them.
    override fun pause() {}
}
