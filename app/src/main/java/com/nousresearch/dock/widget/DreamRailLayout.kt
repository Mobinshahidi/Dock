package com.nousresearch.dock.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.nousresearch.dock.ui.theme.Dock
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The dream's widget rail with built-in arrange mode.
 *
 * Long-press anywhere on the rail to enter arrange mode:
 *  - drag a widget's body to reorder it (bindings swap, rail reflows live)
 *  - drag the bottom-right corner handle to resize (scale persists and the
 *    widget re-renders at the new size via updateAppWidgetOptions)
 *  - tap anywhere to exit
 *
 * The gestures live on the rail itself, NOT on the slot containers — the
 * slot lock guard still blocks widget taps while the device is locked, but
 * rearranging your own layout is always allowed. No new dependencies.
 */
class DreamRailLayout(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {

    private val manager get() = WidgetHostManager.getInstance(context)
    private val density = resources.displayMetrics.density

    private var arrangeMode = false

    // Drag-to-reorder state
    private var dragIndex = -1
    private var dragChild: View? = null
    private var downX = 0f
    private var downY = 0f
    private var grabDX = 0f
    private var grabDY = 0f
    private var dragMoved = false

    // Resize state
    private var resizeIndex = -1
    private var resizeStartScale = 1f
    private var resizeStartX = 0f
    private var resizeStartY = 0f

    private val cornerPx = 30f * density

    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = argb(Dock.Mid)
        textSize = 13f * density
        textAlign = Paint.Align.CENTER
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
    }

    private fun argb(c: androidx.compose.ui.graphics.Color): Int =
        AndroidColor.argb(
            (c.alpha * 255).toInt(),
            (c.red * 255).toInt(),
            (c.green * 255).toInt(),
            (c.blue * 255).toInt(),
        )

    private val detector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onLongPress(e: MotionEvent) {
                if (!arrangeMode) enterArrangeMode(e)
            }
        }
    )

    private fun enterArrangeMode(e: MotionEvent) {
        arrangeMode = true
        try {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        } catch (_: Exception) {
        }
        downX = e.x
        downY = e.y
        // Long-press on a corner starts resizing; on the body, dragging.
        val idx = childUnder(e.x, e.y)
        if (idx >= 0 && isBound(idx)) {
            val child = getChildAt(idx)
            if (inCorner(child, e.x, e.y)) beginResize(idx, e.x, e.y)
            else beginDrag(idx, e.x, e.y)
        }
        invalidate()
    }

    private fun exitArrangeMode() {
        arrangeMode = false
        cancelGestures()
        invalidate()
    }

    private fun cancelGestures() {
        if (resizeIndex >= 0) {
            getChildAt(resizeIndex)?.let {
                it.scaleX = 1f
                it.scaleY = 1f
            }
        }
        dragChild?.translationX = 0f
        dragChild?.translationY = 0f
        dragChild?.elevation = 0f
        dragChild = null
        dragIndex = -1
        resizeIndex = -1
        dragMoved = false
    }

    private fun isBound(index: Int): Boolean = manager.isSlotBound(positionOf(index))

    /** Slot number = position among VISIBLE children is wrong — slots keep
     *  their linear index; hidden (unbound) children still occupy positions. */
    private fun positionOf(childIndex: Int): Int = childIndex

    private fun childUnder(x: Float, y: Float): Int {
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == View.GONE) continue
            if (x >= c.left && x <= c.right && y >= c.top && y <= c.bottom) return i
        }
        return -1
    }

    private fun inCorner(child: View, x: Float, y: Float): Boolean =
        x >= child.right - cornerPx && x <= child.right + cornerPx &&
            y >= child.bottom - cornerPx && y <= child.bottom + cornerPx

    private fun beginDrag(index: Int, x: Float, y: Float) {
        dragIndex = index
        dragChild = getChildAt(index)
        downX = x
        downY = y
        // Finger offset from the view's origin — kept constant so the widget
        // stays under the finger across reorders and layout passes.
        grabDX = x - (dragChild?.left ?: 0)
        grabDY = y - (dragChild?.top ?: 0)
        dragMoved = false
        dragChild?.elevation = 8f * density
    }

    // ------------------------------------------------------------------
    // Event routing
    // ------------------------------------------------------------------

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        detector.onTouchEvent(ev)
        // In arrange mode every touch belongs to us (widget taps stay out).
        return arrangeMode
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!arrangeMode) {
            detector.onTouchEvent(ev)
            return true // consume: while locked nothing should reach widgets via the rail
        }

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (dragChild == null && resizeIndex < 0) {
                    // Fresh tap inside arrange mode → candidate exit (decided on UP).
                    downX = ev.x
                    downY = ev.y
                    dragMoved = false
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val x = ev.x
                val y = ev.y
                if (resizeIndex >= 0) {
                    resizeTo(x, y)
                    dragMoved = true
                    return true
                }
                if (dragChild == null) {
                    // Fresh gesture inside arrange mode: corner = resize, body = move.
                    val idx = childUnder(downX, downY)
                    if (idx >= 0 && isBound(idx)) {
                        val child = getChildAt(idx)
                        if (inCorner(child, downX, downY)) beginResize(idx, downX, downY)
                        else beginDrag(idx, downX, downY)
                    }
                }
                if (dragChild != null) {
                    dragChild!!.translationX = x - grabDX - dragChild!!.left
                    dragChild!!.translationY = y - grabDY - dragChild!!.top
                    if (abs(x - downX) > 8 || abs(y - downY) > 8) dragMoved = true
                    if (dragMoved) reflowTarget(x, y)
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                val wasResize = resizeIndex >= 0
                val wasDrag = dragChild != null && dragMoved
                if (wasResize) {
                    manager.persistScaleFromVisual(
                        positionOf(resizeIndex),
                        (getChildAt(resizeIndex)?.scaleX ?: 1f),
                    )
                }
                cancelGestures()
                if (!wasDrag && !wasResize) {
                    // Plain tap → leave arrange mode.
                    exitArrangeMode()
                } else {
                    requestLayout()
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                cancelGestures()
                return true
            }
        }
        return true
    }

    /** Swap the dragged widget with whichever bound neighbour the finger crossed. */
    private fun reflowTarget(x: Float, y: Float) {
        val from = dragIndex
        if (from < 0) return
        val over = childUnder(x, y)
        if (over < 0 || over == from) return
        val target = getChildAt(over) ?: return
        if (target.visibility == View.GONE) return

        // Move the view in the LinearLayout.
        val dragged = dragChild ?: return
        removeViewAt(from)
        addView(dragged, over)

        // Keep slotViews + prefs consistent with the new child order.
        manager.applyChildOrder(from, over)

        dragIndex = indexOfChild(dragged)
        // grabDX/grabDY stay constant, so the next MOVE re-anchors the
        // translation against the new layout position automatically.
        requestLayout()
    }

    private fun resizeTo(x: Float, y: Float) {
        val child = getChildAt(resizeIndex) ?: return
        val dx = (x - resizeStartX) / density
        val dy = (y - resizeStartY) / density
        val factor = 1f + (dx + dy) / 260f
        val scale = (resizeStartScale * factor).coerceIn(0.4f, 2.6f)
        child.scaleX = scale
        child.scaleY = scale
        child.translationX = 0f
        child.translationY = 0f
    }

    // ------------------------------------------------------------------
    // Drawing: corner handles + hint bar while in arrange mode
    // ------------------------------------------------------------------

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!arrangeMode) return

        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == View.GONE || !isBound(i)) continue
            val scale = c.scaleX
            val halfW = (c.width * scale) / 2f - c.width / 2f
            val halfH = (c.height * scale) / 2f - c.height / 2f
            val right = c.left + c.translationX + c.width + halfW
            val bottom = c.top + c.translationY + c.height + halfH
            handlePaint.color = argb(Dock.Accent)
            canvas.drawCircle(right - 6f * density, bottom - 6f * density, 7f * density, handlePaint)
            handlePaint.color = argb(Dock.OnAccent)
            canvas.drawCircle(right - 6f * density, bottom - 6f * density, 3.5f * density, handlePaint)
        }

        val hint = "Long-press to arrange · drag to move · corner to resize · tap to exit"
        val y = 28f * density
        canvas.drawText(hint, width / 2f, y, hintPaint)
    }

    // Called by the manager after a bind/unbind so sizes follow content.
    fun onSlotsChanged() {
        requestLayout()
        invalidate()
    }

    /** Begin a resize gesture (called from onTouchEvent when the corner is hit). */
    fun beginResize(index: Int, x: Float, y: Float) {
        resizeIndex = index
        resizeStartX = x
        resizeStartY = y
        resizeStartScale = getChildAt(index)?.scaleX ?: 1f
        dragMoved = true
    }
}
