package com.nousresearch.dock.widget

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.RectF
import android.service.dreams.DreamService
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import com.nousresearch.dock.ui.theme.Dock
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The dream's widget rail with launcher-grade arrange mode.
 *
 * Long-press enters arrange mode (haptic + hint):
 *  - drag a widget's body to reorder (bindings rotate, rail reflows live)
 *  - tap a widget to SELECT it: outline + four corner handles appear
 *  - drag any corner handle to resize — width and height move
 *    independently, anchored at the opposite corner (like the launcher)
 *  - tap "+" (top-left) to jump straight to the widget picker
 *  - tap empty rail space to exit
 *
 * Gestures live on the rail, not the slots: the slot lock guard still
 * blocks widget taps while locked, but rearranging your own layout works
 * either way. No new dependencies.
 */
class DreamRailLayout(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {

    private val manager get() = WidgetHostManager.getInstance(context)
    private val density = resources.displayMetrics.density

    private var arrangeMode = false
    private var selectedIndex = -1

    // Drag-to-reorder state
    private var dragIndex = -1
    private var dragChild: View? = null
    private var downX = 0f
    private var downY = 0f
    private var grabDX = 0f
    private var grabDY = 0f
    private var dragMoved = false
    private var pendingChildIndex = -1

    // Resize state (corner0=TL,1=TR,2=BR,3=BL)
    private var resizeIndex = -1
    private var resizeSX = 1f
    private var resizeSY = 1f
    private var resizeStartX = 0f
    private var resizeStartY = 0f
    private var resizeStartScaleX = 1f
    private var resizeStartScaleY = 1f

    // Tap classification (decided on ACTION_UP)
    private var pendingPlus = false
    private var pendingEmpty = false

    private val cornerHitPx = 30f * density
    private val plusCx = 34f * density
    private val plusCy = 34f * density
    private val plusR = 22f * density

    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = argb(Dock.Mid)
        textSize = 12f * density
        textAlign = Paint.Align.CENTER
    }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        color = argb(Dock.Accent)
    }
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = argb(Dock.Accent)
    }
    private val handleCore = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = argb(Dock.OnAccent)
    }
    private val plusBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = argb(Dock.AccentSoft)
    }
    private val plusBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = argb(Dock.Accent)
    }
    private val plusGlyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        strokeCap = Paint.Cap.ROUND
        color = argb(Dock.Accent)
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

    // ------------------------------------------------------------------
    // Mode entry / exit
    // ------------------------------------------------------------------

    private fun enterArrangeMode(e: MotionEvent) {
        arrangeMode = true
        try {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        } catch (_: Exception) {
        }
        downX = e.x
        downY = e.y
        val idx = childUnder(e.x, e.y)
        if (idx >= 0 && isBound(idx)) {
            selectedIndex = idx
            // Long-press straight onto a corner jumps into resizing.
            if (cornerIndexOf(idx, e.x, e.y) >= 0) beginResize(idx, e.x, e.y)
            else beginDrag(idx, e.x, e.y)
        }
        invalidate()
    }

    private fun exitArrangeMode() {
        arrangeMode = false
        cancelGestures()
        selectedIndex = -1
        invalidate()
    }

    private fun cancelGestures() {
        if (resizeIndex >= 0) {
            getChildAt(resizeIndex)?.let {
                it.scaleX = 1f
                it.scaleY = 1f
                it.pivotX = it.width / 2f
                it.pivotY = it.height / 2f
            }
        }
        dragChild?.translationX = 0f
        dragChild?.translationY = 0f
        dragChild?.elevation = 0f
        dragChild = null
        dragIndex = -1
        resizeIndex = -1
        dragMoved = false
        pendingChildIndex = -1
        pendingPlus = false
        pendingEmpty = false
    }

    // ------------------------------------------------------------------
    // Hit testing
    // ------------------------------------------------------------------

    private fun isBound(index: Int): Boolean = manager.isSlotBound(index)

    private fun childUnder(x: Float, y: Float): Int {
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == View.GONE) continue
            if (x >= c.left && x <= c.right && y >= c.top && y <= c.bottom) return i
        }
        return -1
    }

    private fun inPlus(x: Float, y: Float): Boolean =
        hypot(x - plusCx, y - plusCy) <= plusR

    /** Visual bounds of a child, accounting for the temporary resize scale. */
    private fun visualBounds(c: View): RectF {
        val halfW = (c.width * c.scaleX - c.width) / 2f
        val halfH = (c.height * c.scaleY - c.height) / 2f
        return RectF(
            c.left + c.translationX - halfW,
            c.top + c.translationY - halfH,
            c.left + c.translationX + c.width + halfW,
            c.top + c.translationY + c.height + halfH,
        )
    }

    /** Corner hit on a child:0=TL,1=TR,2=BR,3=BL, or -1. */
    private fun cornerIndexOf(childIndex: Int, x: Float, y: Float): Int {
        val c = if (childIndex in 0 until childCount) getChildAt(childIndex) else null ?: return -1
        if (c.visibility == View.GONE) return -1
        val b = visualBounds(c)
        val r = cornerHitPx
        val corners = floatArrayOf(
            b.left, b.top,
            b.right, b.top,
            b.right, b.bottom,
            b.left, b.bottom,
        )
        for (i in 0..3) {
            val dx = x - corners[i * 2]
            val dy = y - corners[i * 2 + 1]
            if (hypot(dx, dy) <= r) return i
        }
        return -1
    }

    // ------------------------------------------------------------------
    // Gestures
    // ------------------------------------------------------------------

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
        selectedIndex = index
    }

    /** Corner0=TL,1=TR,2=BR,3=BL — signs and pivot follow the opposite corner. */
    private fun beginResize(index: Int, x: Float, y: Float) {
        val c = if (index in 0 until childCount) getChildAt(index) else null ?: return
        val corner = cornerIndexOf(index, x, y)
        resizeIndex = index
        selectedIndex = index
        resizeStartX = x
        resizeStartY = y
        resizeStartScaleX = c.scaleX
        resizeStartScaleY = c.scaleY
        resizeSX = if (corner == 1 || corner == 2) 1f else -1f
        resizeSY = if (corner == 2 || corner == 3) 1f else -1f
        // Anchor at the opposite corner so the dragged corner tracks the finger.
        when (corner) {
            0 -> { c.pivotX = c.width.toFloat(); c.pivotY = c.height.toFloat() }
            1 -> { c.pivotX = 0f; c.pivotY = c.height.toFloat() }
            2 -> { c.pivotX = 0f; c.pivotY = 0f }
            3 -> { c.pivotX = c.width.toFloat(); c.pivotY = 0f }
        }
        dragMoved = true
    }

    private fun resizeTo(x: Float, y: Float) {
        val c = if (resizeIndex in 0 until childCount) getChildAt(resizeIndex) else null ?: return
        val dx = (x - resizeStartX) / density
        val dy = (y - resizeStartY) / density
        c.scaleX = (resizeStartScaleX * (1f + dx * resizeSX / 260f)).coerceIn(0.4f, 2.6f)
        c.scaleY = (resizeStartScaleY * (1f + dy * resizeSY / 260f)).coerceIn(0.4f, 2.6f)
        c.translationX = 0f
        c.translationY = 0f
    }

    /** Swap the dragged widget with whichever bound neighbour the finger crossed. */
    private fun reflowTarget(x: Float, y: Float) {
        val from = dragIndex
        if (from < 0) return
        val over = childUnder(x, y)
        if (over < 0 || over == from) return
        val target = getChildAt(over) ?: return
        if (target.visibility == View.GONE) return

        val dragged = dragChild ?: return
        removeViewAt(from)
        addView(dragged, over)

        // Keep slotViews + prefs consistent with the new child order.
        manager.applyChildOrder(from, over)

        dragIndex = indexOfChild(dragged)
        selectedIndex = dragIndex
        // grabDX/grabDY stay constant, so the next MOVE re-anchors the
        // translation against the new layout position automatically.
        requestLayout()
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
                downX = ev.x
                downY = ev.y
                dragMoved = false
                pendingChildIndex = -1
                pendingPlus = false
                pendingEmpty = false
                if (inPlus(ev.x, ev.y)) {
                    pendingPlus = true
                } else if (selectedIndex >= 0 && cornerIndexOf(selectedIndex, ev.x, ev.y) >= 0) {
                    beginResize(selectedIndex, ev.x, ev.y)
                } else {
                    val idx = childUnder(ev.x, ev.y)
                    if (idx >= 0 && isBound(idx)) pendingChildIndex = idx
                    else pendingEmpty = true
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val x = ev.x
                val y = ev.y
                if (resizeIndex >= 0) {
                    resizeTo(x, y)
                    return true
                }
                if (dragChild == null && pendingChildIndex >= 0) {
                    if (abs(x - downX) > 8 || abs(y - downY) > 8) {
                        beginDrag(pendingChildIndex, downX, downY)
                        pendingChildIndex = -1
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
                    val c = getChildAt(resizeIndex)
                    manager.persistScaleFromVisual(
                        resizeIndex,
                        c?.scaleX ?: 1f,
                        c?.scaleY ?: 1f,
                    )
                }
                val tappedChild = pendingChildIndex
                val tappedPlus = pendingPlus
                val tappedEmpty = pendingEmpty && !dragMoved
                cancelGestures()

                when {
                    wasResize || wasDrag -> {
                        requestLayout()
                        invalidate()
                    }
                    tappedPlus -> openWidgetPicker()
                    tappedChild >= 0 -> {
                        selectedIndex = tappedChild
                        invalidate()
                    }
                    tappedEmpty -> exitArrangeMode()
                    else -> invalidate()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                cancelGestures()
                invalidate()
                return true
            }
        }
        return true
    }

    /** wakeUp + jump to the settings widget picker (full consent flow). */
    private fun openWidgetPicker() {
        var c: Context? = context
        while (c is ContextWrapper && c !is DreamService) {
            c = c.baseContext
        }
        (c as? DreamService)?.wakeUp()
        val intent = Intent(context, com.nousresearch.dock.settings.RedesignActivity::class.java)
            .putExtra("open_widget_picker", true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------------
    // Drawing: selection outline, corner handles, "+" button, hint
    // ------------------------------------------------------------------

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!arrangeMode) return

        // "+" add button (top-left)
        val plusRect = RectF(plusCx - plusR, plusCy - plusR, plusCx + plusR, plusCy + plusR)
        canvas.drawRoundRect(plusRect, plusR, plusR, plusBg)
        canvas.drawRoundRect(plusRect, plusR, plusR, plusBorder)
        canvas.drawLine(plusCx - 8f * density, plusCy, plusCx + 8f * density, plusCy, plusGlyph)
        canvas.drawLine(plusCx, plusCy - 8f * density, plusCx, plusCy + 8f * density, plusGlyph)

        // Selection outline + four corner handles
        val sel = if (selectedIndex in 0 until childCount) getChildAt(selectedIndex) else null
        if (sel != null && sel.visibility != View.GONE && isBound(selectedIndex)) {
            val b = visualBounds(sel)
            canvas.drawRoundRect(b, 10f * density, 10f * density, outlinePaint)
            val corners = floatArrayOf(
                b.left, b.top,
                b.right, b.top,
                b.right, b.bottom,
                b.left, b.bottom,
            )
            for (i in 0..3) {
                canvas.drawCircle(corners[i * 2], corners[i * 2 + 1], 8f * density, handleFill)
                canvas.drawCircle(corners[i * 2], corners[i * 2 + 1], 4f * density, handleCore)
            }
        }

        // Two-line hint at the bottom of the rail
        canvas.drawText(
            "Drag to move · corner handles to resize",
            width / 2f,
            height - 30f * density,
            hintPaint,
        )
        canvas.drawText(
            "Tap + to add a widget · tap empty to exit",
            width / 2f,
            height - 10f * density,
            hintPaint,
        )
    }

    // Called by the manager after a bind/unbind so sizes follow content.
    fun onSlotsChanged() {
        requestLayout()
        invalidate()
    }
}
