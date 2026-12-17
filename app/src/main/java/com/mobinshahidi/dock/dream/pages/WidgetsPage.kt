package com.mobinshahidi.dock.dream.pages

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import com.mobinshahidi.dock.R
import com.mobinshahidi.dock.widget.WidgetHostManager

/** The hosted Android widgets, laid out across the whole screen. */
class WidgetsPage(
    context: Context,
    private val isLandscape: Boolean,
    private val pageNum: Int = 1,
) : DreamPage {

    override val view: View = LayoutInflater.from(context).inflate(R.layout.page_widgets, null)

    private val rail: com.mobinshahidi.dock.widget.WidgetCanvasLayout = view.findViewById(R.id.widget_rail)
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

    // Widgets update themselves through the host; there is nothing to pause.
    override fun resume() {}
    override fun pause() {}
}
