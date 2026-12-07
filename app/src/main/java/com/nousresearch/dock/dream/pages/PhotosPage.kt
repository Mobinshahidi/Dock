package com.nousresearch.dock.dream.pages

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import com.nousresearch.dock.R
import com.nousresearch.dock.slideshow.PhotoSlideshowManager

/** The photo slideshow page. */
class PhotosPage(context: Context) : DreamPage {

    override val view: View = LayoutInflater.from(context).inflate(R.layout.page_photos, null)

    private val manager = PhotoSlideshowManager.getInstance(context)

    override fun attach() {
        manager.init(
            view.findViewById(R.id.slideshow_front),
            view.findViewById(R.id.slideshow_back),
            view.findViewById(R.id.scrim_overlay)
        )
    }

    override fun detach() {
        manager.stop()
    }

    /** Only the visible page keeps the slideshow cycling. */
    override fun resume() {
        if (manager.isEnabled()) manager.start()
    }

    override fun pause() {
        manager.stop()
    }
}
