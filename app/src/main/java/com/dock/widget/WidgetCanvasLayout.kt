package com.dock.widget

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.RectF
import android.service.dreams.DreamService
import android.util.AttributeSet
import android.util.Log
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import com.dock.ui.theme.Dock
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Free-form widget canvas — shared by the screensaver's widgets page and
 * the in-app "Edit dock" screen.
 *
 * Every bound slot lives at a normalized rect (x, y, w, h as fractions of
 * the canvas), persisted as `slot_rect_{i}`, so ONE layout adapts to
 * portrait, landscape and any resolution.
 *
 * Gestures (on the canvas, so the slot lock guard keeps blocking widget
 * taps while locked):
 *  - tap a widget → select: outline + 8 handles (4 corners, 4 edge midpoints)
 *  - tap the widget that is ALREADY selected → the tap goes to the widget
 *    itself, so its own controls (play, check, open) work; a finger that
 *    moves instead of tapping is taken back as a drag
 *  - drag the body → move freely anywhere, snapping to screen
 *    center/margins and sibling edges with guide lines + haptic tick; a drop
 *    on top of a sibling pushes the widget clear instead of leaving one
 *    widget behind another
 *  - drag any handle → free resize: width and height independently,
 *    anchored on the opposite edges, min 60dp, clamped inside the canvas and
 *    stopped by a sibling it would otherwise grow over
 *  - the selected/dragged widget is drawn above the others (elevation; child
 *    order is the slot order, so it cannot be reordered)
 *  - "+" (top-left) → add widget (editor: picker flow; dream: wake the
 *    screensaver and land in the editor)
 *  - tap empty space → deselect (editor) / exit arrange mode (dream)
 *
 * The dream starts idle and enters arrange mode on long-press; the editor
 * ([editAlways]) is always live.
 */
class WidgetCanvasLayout(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {

    private companion object {
        const val TAG = "WidgetCanvas"
    }

    private val manager get() = WidgetHostManager.getInstance(context)
    private val density = resources.displayMetrics.density

    /** Editor screens are always editable; the dream needs a long-press. */
    var editAlways = false

    /** Editor's "+" callback; unset in the dream (it opens the app instead). */
    var onAddRequest: (() -> Unit)? = null

    private var editMode = false
    private var selectedSlot = -1

    /** Fires whenever the selection changes so the editor can show its controls (R6-2). */
    var onSelectionChanged: ((Int) -> Unit)? = null

    private fun select(slot: Int) {
        val changed = selectedSlot != slot
        selectedSlot = slot
        // Selection is also z-order: whatever you picked is drawn on top.
        raise(slot)
        if (changed) onSelectionChanged?.invoke(slot)
    }

    // Move state
    private var moveSlot = -1
    private var downX = 0f
    private var downY = 0f
    private var startL = 0
    private var startT = 0
    private var pendingSlot = -1
    private var pendingPlus = false
    private var pendingEmpty = false
    private var pendingRemove = false
    private var snapVGuide = Float.NaN
    private var snapHGuide = Float.NaN

    /**
     * True while the current gesture started on the already-selected widget
     * and is therefore the widget's, not the canvas's. Without this the editor
     * intercepted every event on ACTION_DOWN, so a widget never saw a single
     * tap and controls like a play button could not be reached at all.
     */
    private var passThroughGesture = false

    // Resize state (which edges are live + the working rect)
    private var resizeSlot = -1
    private var edgeL = false
    private var edgeR = false
    private var edgeT = false
    private var edgeB = false
    private var rectL = 0
    private var rectT = 0
    private var rectR = 0
    private var rectB = 0

    private val minPx = (60 * density).toInt()
    private val snapPx = 6 * density
    private val cornerHitPx = 30f * density
    private val edgeHitPx = 26f * density
    private val marginPx = 16 * density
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
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb(Dock.Accent) }
    private val handleCore = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb(Dock.OnAccent) }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = argb(Dock.Accent)
        alpha = 160
    }
    private val plusBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb(Dock.AccentSoft) }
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
                if (!editAlways && !editMode) {
                    editMode = true
                    haptic()
                    val idx = slotAt(e.x, e.y)
                    if (idx >= 0 && manager.isSlotBound(idx)) {
                        select(idx)
                        handleAt(idx, e.x, e.y)?.let { beginResize(idx, it) }
                    }
                    invalidate()
                }
            }
        },
    )

    private fun haptic() {
        try {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        } catch (_: Exception) {
        }
    }

    private fun editActive(): Boolean = editAlways || editMode

    init {
        // R10-1: the first frame used to draw the widgets at whatever position
        // they were added with, until applyPositions + the separation pass ran
        // on the next loop — a visible "overflowed" flash that fixed itself.
        // Start invisible and show once the first real layout has been applied
        // (with a timed fallback so a view that never gets a size still shows).
        alpha = 0f
        postDelayed({ alpha = 1f }, 500L)
    }

    // ------------------------------------------------------------------
    // Geometry
    // ------------------------------------------------------------------

    private fun canvasW(): Int = (width - paddingLeft - paddingRight).coerceAtLeast(1)
    private fun canvasH(): Int = (height - paddingTop - paddingBottom).coerceAtLeast(1)
    private fun canvasWf(): Float = canvasW().toFloat()
    private fun canvasHf(): Float = canvasH().toFloat()

    private fun slotChild(i: Int): View? = if (i in 0 until childCount) getChildAt(i) else null

    private fun slotAt(x: Float, y: Float): Int {
        var best = -1
        var bestZ = Float.NEGATIVE_INFINITY
        for (i in 0 until childCount) {
            val c = getChildAt(i) ?: continue
            if (c.visibility == View.GONE) continue
            if (x >= c.left && x <= c.right && y >= c.top && y <= c.bottom) {
                // Children are drawn in Z order, so hit-test the same way:
                // whatever is on top wins, not the lowest slot index.
                if (c.elevation > bestZ || (c.elevation == bestZ && i > best)) {
                    best = i
                    bestZ = c.elevation
                }
            }
        }
        return best
    }

    private data class Handle(val l: Boolean, val r: Boolean, val t: Boolean, val b: Boolean)

    /**8 handles on a slot:4 corners +4 edge midpoints (corners win ties). */
    private fun handleAt(slot: Int, x: Float, y: Float): Handle? {
        val c = slotChild(slot) ?: return null
        if (c.visibility == View.GONE) return null
        val l = c.left.toFloat()
        val t = c.top.toFloat()
        val r = c.right.toFloat()
        val b = c.bottom.toFloat()
        // Corners
        if (hypot(x - l, y - t) <= cornerHitPx) return Handle(l = true, r = false, t = true, b = false)
        if (hypot(x - r, y - t) <= cornerHitPx) return Handle(l = false, r = true, t = true, b = false)
        if (hypot(x - r, y - b) <= cornerHitPx) return Handle(l = false, r = true, t = false, b = true)
        if (hypot(x - l, y - b) <= cornerHitPx) return Handle(l = true, r = false, t = false, b = true)
        // Edge midpoints (away from the corners)
        if (abs(y - t) <= edgeHitPx && x in (l + 40f * density)..(r - 40f * density)) {
            return Handle(l = false, r = false, t = true, b = false)
        }
        if (abs(y - b) <= edgeHitPx && x in (l + 40f * density)..(r - 40f * density)) {
            return Handle(l = false, r = false, t = false, b = true)
        }
        if (abs(x - l) <= edgeHitPx && y in (t + 40f * density)..(b - 40f * density)) {
            return Handle(l = true, r = false, t = false, b = false)
        }
        if (abs(x - r) <= edgeHitPx && y in (t + 40f * density)..(b - 40f * density)) {
            return Handle(l = false, r = true, t = false, b = false)
        }
        return null
    }

    private fun inPlus(x: Float, y: Float): Boolean = hypot(x - plusCx, y - plusCy) <= plusR

    /** Delete badge sits just outside the selection's top-right corner. */
    private val deleteR = 14f * density

    private fun deleteBadgeCenter(): Pair<Float, Float>? {
        val sel = selectedSlot.takeIf { it in 0 until childCount }?.let { slotChild(it) } ?: return null
        if (sel.visibility == View.GONE) return null
        val cx = (sel.right + 6f * density)
            .coerceAtMost(width - deleteR - 4f * density)
            .coerceAtLeast(deleteR + 4f * density)
        val cy = (sel.top - 6f * density)
            .coerceAtMost(height - deleteR - 4f * density)
            .coerceAtLeast(deleteR + 4f * density)
        return cx to cy
    }

    private fun inDeleteBadge(x: Float, y: Float): Boolean {
        val c = deleteBadgeCenter() ?: return false
        return hypot(x - c.first, y - c.second) <= deleteR + 8f * density
    }

    // ------------------------------------------------------------------
    // Layout: normalized rects → pixel layout params
    // ------------------------------------------------------------------

    private var waitingLogged = 0
    private var layoutRetries = 0

    /** Apply persisted (or auto-placed) rects to the children. */
    fun applyPositions() {
        if (width == 0 || height == 0) {
            if (waitingLogged < 5) {
                waitingLogged++
                Log.d(
                    TAG,
                    "applyPositions: waiting for layout (${width}x${height}) " +
                        "shown=$isShown visibility=$visibility attached=$isAttachedToWindow",
                )
            }
            // A rail that is GONE (the per-orientation widget toggle is off in
            // this orientation) never gets a layout pass, so an unbounded
            // re-post here spins the main thread at 100% for as long as the
            // screensaver runs — measured as the cause of slow charging while
            // dreaming. Retry only while the view can actually be laid out,
            // at frame cadence, and stop after ~1.4s; when the view really
            // gets a size, onSizeChanged applies the real layout.
            if (isAttachedToWindow && isShown && layoutRetries < 90) {
                layoutRetries++
                postDelayed({ applyPositions() }, 16L)
            }
            return
        }
        waitingLogged = 0
        layoutRetries = 0
        val cw = canvasWf()
        val ch = canvasHf()
        // Normalized minimums for this canvas: 60dp as a fraction of it.
        val minW = minPx / cw
        val minH = minPx / ch

        // R11-1: read every bound rect, sanitize it and resolve the WHOLE
        // layout in normalized space before a single child is positioned. The
        // invariant therefore holds on the first frame instead of being
        // repaired after it, and the same resolved numbers are written back so
        // prefs satisfy it too.
        val slots = ArrayList<Int>()
        val rects = ArrayList<NRect?>()
        for (i in 0 until manager.slotCount) {
            val child = slotChild(i) ?: continue
            // Hidden when unbound, or when the widget is scoped to the other
            // orientation only: it must not show here, take room here or
            // block a resize of the widgets that do show here.
            if (!manager.isSlotBound(i) || !manager.slotAllowedHere(i)) {
                child.visibility = GONE
                continue
            }
            child.visibility = VISIBLE
            slots += i
            val bound = (0 until manager.slotCount).filter { manager.isSlotBound(it) }
            val raw = manager.readSlotRect(i)
                ?: autoRect(i, bound.indexOf(i).coerceAtLeast(0), bound.size.coerceAtLeast(1))
            rects += NRect(
                raw[0],
                raw[1],
                raw[2] * manager.slotScale(i),
                raw[3] * manager.slotScaleY(i),
            )
        }
        val resolved = Placement.resolve(rects, minW, minH)

        // Write back anything the resolver had to correct (persistSlotRect
        // sanitizes again, so this can never introduce a bad value).
        for (k in slots.indices) {
            val before = rects[k] ?: continue
            val after = resolved[k] ?: continue
            if (kotlin.math.abs(before.x - after.x) > 0.001f ||
                kotlin.math.abs(before.y - after.y) > 0.001f ||
                kotlin.math.abs(before.w - after.w) > 0.001f ||
                kotlin.math.abs(before.h - after.h) > 0.001f
            ) {
                Log.d(TAG, "placement corrected slot ${slots[k]}: $before -> $after")
                manager.persistSlotRect(slots[k], after.x, after.y, after.w, after.h)
            }
        }

        var lpChanged = false
        for (k in slots.indices) {
            val i = slots[k]
            val child = slotChild(i) ?: continue
            val r = resolved[k] ?: continue
            var w = (r.w * cw).roundToInt().coerceAtLeast(minPx)
            var h = (r.h * ch).roundToInt().coerceAtLeast(minPx)
            var l = (r.x * cw).roundToInt()
            var t = (r.y * ch).roundToInt()
            w = w.coerceAtMost(canvasW())
            h = h.coerceAtMost(canvasH())
            l = l.coerceIn(0, (canvasW() - w).coerceAtLeast(0))
            t = t.coerceIn(0, (canvasH() - h).coerceAtLeast(0))
            val lp = FrameLayout.LayoutParams(w, h, Gravity.TOP or Gravity.START)
            lp.leftMargin = l
            lp.topMargin = t
            val old = child.layoutParams as? FrameLayout.LayoutParams
            if (old == null || old.leftMargin != l || old.topMargin != t ||
                old.width != w || old.height != h
            ) {
                child.layoutParams = lp
                lpChanged = true
            }
        }
        // applyPositions runs from onSizeChanged, i.e. INSIDE the layout pass.
        // Setting LayoutParams there gives the child its new margins for this
        // pass but keeps the size it was measured with from the OLD params
        // (the default MATCH_PARENT -> the whole rail), and Android does not
        // run a second pass by itself: the widgets stayed full-page sized,
        // overflowing the screen and each other. Schedule the pass.
        if (lpChanged) post { requestLayout() }
        // The first valid layout is in place: show the canvas (R10-1).
        if (alpha != 1f) alpha = 1f
        invalidate()
    }

    /**
     * A widget host view can be added after the first layout (the AppWidget
     * host and ViewPager are both asynchronous), which is what made the first
     * frame show an unpositioned, overflowing widget. Position it here, before
     * it can ever be drawn (R10-1 / R11-1).
     */
    override fun onViewAdded(child: View?) {
        super.onViewAdded(child)
        if (width > 0 && height > 0) applyPositions()
    }

    /** First-run placement: a centered row in the lower third; persisted at once. */
    private fun autoRect(slot: Int, pos: Int, n: Int): FloatArray {
        val w = 0.28f
        val h = 0.20f
        val y = 0.68f
        val totalW = n * w + (n - 1) * 0.04f
        val x = ((1f - totalW) / 2f + pos * (w + 0.04f)).coerceIn(0f, 1f - w)
        manager.persistSlotRect(slot, x, y, w, h)
        return floatArrayOf(x, y, w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyPositions()
    }

    // ---------------------------------------------------------------
    // Widget size options: pushed from onLayout, with the slot's REAL size
    // ---------------------------------------------------------------

    private val pushedW = IntArray(3)
    private val pushedH = IntArray(3)

    /** A slot was (re)bound: force the next layout pass to push its options. */
    fun onSlotBindingChanged(slot: Int) {
        if (slot in pushedW.indices) {
            pushedW[slot] = -1
            pushedH[slot] = -1
        }
        requestLayout()
    }

    /**
     * Providers pick their RemoteViews layout (and scale their content) from
     * the OPTION_APPWIDGET_MIN/MAX_* sizing options. Those had been pushed
     * from setHostView's post{} while the slot containers still carried their
     * default MATCH_PARENT params, so every widget was told it was the whole
     * page (914x411dp) and rendered its content at that size — which is why a
     * widget overflowed its slot and covered its neighbour. Push them here,
     * from the laid-out container, and again whenever its size changes.
     */
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        for (i in 0 until childCount) {
            val c = slotChild(i) ?: continue
            if (c.visibility != View.VISIBLE || !manager.isSlotBound(i)) continue
            if (c.width <= 0 || c.height <= 0) continue
            if (pushedW[i] != c.width || pushedH[i] != c.height) {
                pushedW[i] = c.width
                pushedH[i] = c.height
                manager.pushWidgetOptions(i)
            }
        }
    }

    private fun persist(slot: Int) {
        val child = slotChild(slot) ?: return
        val lp = child.layoutParams as? FrameLayout.LayoutParams ?: return
        // Clamp on the way out too: nothing unclamped can ever reach prefs, so
        // a rect restored later can never put a widget outside the canvas.
        val maxW = canvasW().coerceAtLeast(1)
        val maxH = canvasH().coerceAtLeast(1)
        val w = lp.width.coerceIn(0, maxW)
        val h = lp.height.coerceIn(0, maxH)
        val l = lp.leftMargin.coerceIn(0, (maxW - w).coerceAtLeast(0))
        val t = lp.topMargin.coerceIn(0, (maxH - h).coerceAtLeast(0))
        // R11-1: never write a rect that breaks the invariant. If the commit
        // would escape the canvas or sit on a sibling, drop it and re-derive
        // the layout from the stored (valid) rects instead — a move that does
        // not fit is simply not accepted.
        if (invalidCommit(slot, l, t, w, h)) {
            Log.d(TAG, "persist: refusing invalid rect for slot $slot, reverting")
            applyPositions()
            return
        }
        manager.persistSlotRect(
            slot,
            l / canvasWf(),
            t / canvasHf(),
            w / canvasWf(),
            h / canvasHf(),
        )
    }

    /** True when a candidate pixel rect escapes the canvas or hits a sibling. */
    private fun invalidCommit(slot: Int, l: Int, t: Int, w: Int, h: Int): Boolean {
        if (l < 0 || t < 0 || w <= 0 || h <= 0) return true
        if (l + w > canvasW() || t + h > canvasH()) return true
        val me = RectF(l.toFloat(), t.toFloat(), (l + w).toFloat(), (t + h).toFloat())
        for (i in 0 until childCount) {
            if (i == slot) continue
            val c = slotChild(i) ?: continue
            if (c.visibility == GONE || !manager.isSlotBound(i)) continue
            val other = childRect(i) ?: continue
            if (intersects(me, other)) return true
        }
        return false
    }

    // ------------------------------------------------------------------
    // Overlap: widgets may never sit on top of each other
    // ------------------------------------------------------------------

    /** Visible, bound child's rect in canvas pixels, or null. */
    private fun childRect(i: Int): RectF? {
        val c = slotChild(i) ?: return null
        if (c.visibility == View.GONE || !manager.isSlotBound(i)) return null
        return RectF(c.left.toFloat(), c.top.toFloat(), c.right.toFloat(), c.bottom.toFloat())
    }

    private fun intersects(a: RectF, b: RectF): Boolean =
        a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top

    /** Every bound slot that [rect] would sit on top of. */
    private fun overlappingSlots(rect: RectF, exclude: Int): List<Int> =
        (0 until childCount).filter { i ->
            i != exclude && childRect(i)?.let { intersects(rect, it) } == true
        }

    /**
     * Push [slot] out of every sibling it overlaps, smallest move first, and
     * only along moves that stay inside the canvas. Called when a drag is
     * dropped and when the layout is applied, so an overlap can neither be
     * created nor be left behind by an older layout.
     *
     * Returns true when anything moved (and persists the new position).
     */
    private fun pushApart(slot: Int): Boolean {
        val child = slotChild(slot) ?: return false
        val me = childRect(slot) ?: return false
        var moved = false
        var guard = 0
        while (guard++ < 12) {
            val hit = overlappingSlots(me, slot).firstOrNull() ?: break
            val other = childRect(hit) ?: break
            // Full pushes that clear this sibling on one axis, cheapest first.
            val pushes = listOf(
                (other.right - me.left) to 0f,
                (other.left - me.right) to 0f,
                0f to (other.bottom - me.top),
                0f to (other.top - me.bottom),
            )
            val chosen = pushes
                .filter { (dx, dy) ->
                    val nl = me.left + dx
                    val nt = me.top + dy
                    nl >= 0f && nt >= 0f &&
                        nl + me.width() <= canvasWf() &&
                        nt + me.height() <= canvasHf()
                }
                .minByOrNull { (dx, dy) -> abs(dx) + abs(dy) } ?: break
            me.offset(chosen.first, chosen.second)
            moved = true
        }
        if (!moved) return false
        val lp = child.layoutParams as? FrameLayout.LayoutParams ?: return false
        lp.leftMargin = me.left.roundToInt()
        lp.topMargin = me.top.roundToInt()
        child.layoutParams = lp
        persist(slot)
        return true
    }

    /**
     * Draw order is child order, and child order IS the slot index
     * ([slotChild]), so reordering children would break slot ↔ view mapping.
     * Elevation gives the same result without moving anything: the selected
     * or dragged widget renders above its siblings, and [slotAt] resolves a
     * hit in favour of whatever is on top.
     */
    private fun raise(slot: Int) {
        for (i in 0 until childCount) {
            val c = slotChild(i) ?: continue
            val want = if (i == slot) 12f * density else 0f
            if (c.elevation != want) c.elevation = want
        }
    }

    // ------------------------------------------------------------------
    // Snap helpers
    // ------------------------------------------------------------------

    /** Vertical guide targets: margins, center, sibling vertical edges. */
    private fun vTargets(exclude: Int): List<Float> {
        val list = mutableListOf(
            paddingLeft + marginPx,
            width / 2f,
            width - paddingRight - marginPx,
        )
        for (i in 0 until childCount) {
            if (i == exclude) continue
            val c = getChildAt(i) ?: continue
            if (c.visibility == View.GONE) continue
            list += c.left.toFloat()
            list += c.right.toFloat()
            list += (c.left + c.right) / 2f
        }
        return list
    }

    private fun hTargets(exclude: Int): List<Float> {
        val list = mutableListOf(
            paddingTop + marginPx,
            height / 2f,
            height - paddingBottom - marginPx,
        )
        for (i in 0 until childCount) {
            if (i == exclude) continue
            val c = getChildAt(i) ?: continue
            if (c.visibility == View.GONE) continue
            list += c.top.toFloat()
            list += c.bottom.toFloat()
            list += (c.top + c.bottom) / 2f
        }
        return list
    }

    /**
     * Snap [pos] so one of its edges (left/center/right for vertical axis)
     * lands on the nearest target within [snapPx]. Returns the adjusted
     * position and the guide line coordinate (NaN when nothing snapped).
     */
    private fun snap(pos: Float, span: Int, targets: List<Float>): Pair<Float, Float> {
        val edges = floatArrayOf(pos, pos + span / 2f, pos + span)
        var best = snapPx
        var bestTarget = Float.NaN
        var bestDelta = 0f
        for (edge in edges) {
            for (target in targets) {
                val d = abs(edge - target)
                if (d < best) {
                    best = d
                    bestTarget = target
                    bestDelta = target - edge
                }
            }
        }
        return if (bestTarget.isNaN()) pos to Float.NaN else (pos + bestDelta) to bestTarget
    }

    // ------------------------------------------------------------------
    // Gestures
    // ------------------------------------------------------------------

    private fun beginMove(slot: Int, x: Float, y: Float) {
        val lp = slotChild(slot)?.layoutParams as? FrameLayout.LayoutParams ?: return
        moveSlot = slot
        downX = x
        downY = y
        startL = lp.leftMargin
        startT = lp.topMargin
        select(slot)
        haptic()
    }

    private fun moveTo(x: Float, y: Float) {
        val child = slotChild(moveSlot) ?: return
        val lp = child.layoutParams as? FrameLayout.LayoutParams ?: return
        val maxL = (canvasW() - lp.width).coerceAtLeast(0)
        val maxT = (canvasH() - lp.height).coerceAtLeast(0)
        var l = (startL + (x - downX)).coerceIn(0f, maxL.toFloat())
        var t = (startT + (y - downY)).coerceIn(0f, maxT.toFloat())
        var guideV = Float.NaN
        var guideH = Float.NaN
        snap(l, lp.width, vTargets(moveSlot)).let { (s, g) ->
            l = s.roundToInt().coerceIn(0, maxL).toFloat()
            guideV = g
        }
        snap(t, lp.height, hTargets(moveSlot)).let { (s, g) ->
            t = s.roundToInt().coerceIn(0, maxT).toFloat()
            guideH = g
        }
        val snappedV = !guideV.isNaN()
        val snappedH = !guideH.isNaN()
        if (snappedV || snappedH) {
            // One haptic tick per new snap engagement.
            if ((snappedV && snapVGuide.isNaN()) || (snappedH && snapHGuide.isNaN())) haptic()
        }
        snapVGuide = guideV
        snapHGuide = guideH
        val li = l.roundToInt()
        val ti = t.roundToInt()
        if (lp.leftMargin != li || lp.topMargin != ti) {
            lp.leftMargin = li
            lp.topMargin = ti
            child.layoutParams = lp
        }
        invalidate()
    }

    private fun beginResize(slot: Int, handle: Handle) {
        val lp = slotChild(slot)?.layoutParams as? FrameLayout.LayoutParams ?: return
        resizeSlot = slot
        select(slot)
        edgeL = handle.l
        edgeR = handle.r
        edgeT = handle.t
        edgeB = handle.b
        rectL = lp.leftMargin
        rectT = lp.topMargin
        rectR = rectL + lp.width
        rectB = rectT + lp.height
        haptic()
    }

    private fun resizeTo(x: Float, y: Float) {
        val child = slotChild(resizeSlot) ?: return
        if (edgeR) rectR = x.roundToInt().coerceIn(minOf(rectL + minPx, canvasW()), canvasW())
        if (edgeL) rectL = x.roundToInt().coerceIn(0, maxOf(rectR - minPx, 0))
        if (edgeB) rectB = y.roundToInt().coerceIn(minOf(rectT + minPx, canvasH()), canvasH())
        if (edgeT) rectT = y.roundToInt().coerceIn(0, maxOf(rectB - minPx, 0))
        val lp = child.layoutParams as? FrameLayout.LayoutParams ?: return
        // A growing edge stops at a sibling: resizing may not push one widget
        // over another (the free move is what gets resolved on drop instead).
        // A layout that is ALREADY overlapping (a third widget squeezed in by
        // an older build) must stay editable, otherwise every resize is
        // refused forever: the guard only refuses overlap that the resize
        // would newly create.
        val proposed = RectF(rectL.toFloat(), rectT.toFloat(), rectR.toFloat(), rectB.toFloat())
        // "current" comes from the layout params (the last accepted rect),
        // not from getLeft()/getWidth(), which lag a frame behind the drag.
        val current = if (lp.width > 0 && lp.height > 0) {
            RectF(
                lp.leftMargin.toFloat(),
                lp.topMargin.toFloat(),
                (lp.leftMargin + lp.width).toFloat(),
                (lp.topMargin + lp.height).toFloat(),
            )
        } else null
        val currentOverlaps = if (current != null) overlappingSlots(current, resizeSlot).toSet() else emptySet()
        val newOverlaps = overlappingSlots(proposed, resizeSlot).toSet()
        if (newOverlaps.isEmpty() || currentOverlaps.containsAll(newOverlaps)) {
            val w = rectR - rectL
            val h = rectB - rectT
            if (lp.width != w || lp.height != h || lp.leftMargin != rectL || lp.topMargin != rectT) {
                lp.width = w
                lp.height = h
                lp.leftMargin = rectL
                lp.topMargin = rectT
                child.layoutParams = lp
            }
        }
        invalidate()
    }

    private fun clearGestureState() {
        moveSlot = -1
        resizeSlot = -1
        pendingSlot = -1
        pendingPlus = false
        pendingEmpty = false
        pendingRemove = false
        snapVGuide = Float.NaN
        snapHGuide = Float.NaN
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        detector.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                // A tap on the widget that is already selected belongs to that
                // widget: selection happens on the first tap, the second one
                // reaches the widget's own controls (play, check, open). The
                // canvas still takes the gesture back the moment the finger
                // moves, so dragging keeps working.
                passThroughGesture = editActive() &&
                    selectedSlot >= 0 &&
                    manager.isSlotBound(selectedSlot) &&
                    childRect(selectedSlot)?.contains(ev.x, ev.y) == true &&
                    handleAt(selectedSlot, ev.x, ev.y) == null &&
                    !inPlus(ev.x, ev.y) &&
                    !inDeleteBadge(ev.x, ev.y)
                if (passThroughGesture) {
                    pendingSlot = selectedSlot
                    return false
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (passThroughGesture) {
                    if (abs(ev.x - downX) > 8 || abs(ev.y - downY) > 8) {
                        passThroughGesture = false
                        return true
                    }
                    return false
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val widgetKeepsIt = passThroughGesture
                passThroughGesture = false
                if (widgetKeepsIt) return false
            }
        }
        return editActive()
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!editActive()) {
            detector.onTouchEvent(ev)
            return true // idle dream: consume, the slot guard owns widget taps
        }

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                pendingSlot = -1
                pendingPlus = false
                pendingEmpty = false
                pendingRemove = false
                when {
                    inPlus(ev.x, ev.y) -> pendingPlus = true
                    selectedSlot >= 0 && inDeleteBadge(ev.x, ev.y) -> pendingRemove = true
                    else -> {
                        selectedSlot
                            .takeIf { it >= 0 }
                            ?.let { handleAt(it, ev.x, ev.y) }
                            ?.let { beginResize(selectedSlot, it) }
                            ?: run {
                                val idx = slotAt(ev.x, ev.y)
                                if (idx >= 0 && manager.isSlotBound(idx)) pendingSlot = idx
                                else pendingEmpty = true
                            }
                    }
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val x = ev.x
                val y = ev.y
                if (resizeSlot >= 0) {
                    resizeTo(x, y)
                    return true
                }
                if (moveSlot < 0 && pendingSlot >= 0) {
                    if (abs(x - downX) > 8 || abs(y - downY) > 8) beginMove(pendingSlot, x, y)
                }
                if (moveSlot >= 0) moveTo(x, y)
                return true
            }

            MotionEvent.ACTION_UP -> {
                val wasResize = resizeSlot >= 0
                val wasMove = moveSlot >= 0
                val movedSlot = moveSlot
                val tappedSlot = pendingSlot
                val tappedPlus = pendingPlus
                val tappedEmpty = pendingEmpty
                val tappedRemove = pendingRemove
                if (wasResize) persist(resizeSlot)
                // Dropped on top of a sibling: push it clear FIRST, then let
                // persist validate — if it still does not fit, persist refuses
                // the rect and reverts to the last valid layout (R11-1).
                if (wasMove) {
                    pushApart(movedSlot)
                    persist(movedSlot)
                }
                clearGestureState()

                when {
                    wasResize || wasMove -> invalidate()
                    tappedRemove -> {
                        selectedSlot
                            .takeIf { it >= 0 && manager.isSlotBound(it) }
                            ?.let {
                                haptic()
                                manager.removeWidget(it)
                                select(-1)
                                invalidate()
                            }
                    }
                    tappedPlus -> addWidget()
                    tappedSlot >= 0 -> {
                        select(tappedSlot)
                        invalidate()
                    }
                    tappedEmpty -> {
                        select(-1)
                        if (!editAlways) editMode = false
                        invalidate()
                    }
                    else -> invalidate()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                clearGestureState()
                applyPositions() // restore the last persisted layout
                invalidate()
                return true
            }
        }
        return true
    }

    /** Editor: fire the picker callback. Dream: wake + land in the editor. */
    private fun addWidget() {
        val cb = onAddRequest
        if (cb != null) {
            cb()
            return
        }
        var c: Context? = context
        while (c is ContextWrapper && c !is DreamService) {
            c = c.baseContext
        }
        (c as? DreamService)?.wakeUp()
        val intent = Intent(context, com.dock.settings.RedesignActivity::class.java)
            .putExtra("open_editor", true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------------
    // Drawing: "+" button, selection + handles, snap guides, hint
    // ------------------------------------------------------------------

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!editActive()) return

        // "+" add button (top-left)
        val plusRect = RectF(plusCx - plusR, plusCy - plusR, plusCx + plusR, plusCy + plusR)
        canvas.drawRoundRect(plusRect, plusR, plusR, plusBg)
        canvas.drawRoundRect(plusRect, plusR, plusR, plusBorder)
        canvas.drawLine(plusCx - 8f * density, plusCy, plusCx + 8f * density, plusCy, plusGlyph)
        canvas.drawLine(plusCx, plusCy - 8f * density, plusCx, plusCy + 8f * density, plusGlyph)

        // Snap guides
        if (!snapVGuide.isNaN()) {
            canvas.drawLine(snapVGuide, 0f, snapVGuide, height.toFloat(), guidePaint)
        }
        if (!snapHGuide.isNaN()) {
            canvas.drawLine(0f, snapHGuide, width.toFloat(), snapHGuide, guidePaint)
        }

        // Selection: outline + 8 handles
        val sel = selectedSlot.takeIf { it in 0 until childCount }?.let { slotChild(it) }
        if (sel != null && sel.visibility != View.GONE && manager.isSlotBound(selectedSlot)) {
            val l = sel.left.toFloat()
            val t = sel.top.toFloat()
            val r = sel.right.toFloat()
            val b = sel.bottom.toFloat()
            canvas.drawRect(l, t, r, b, outlinePaint)
            val corners = floatArrayOf(
                l, t,
                r, t,
                r, b,
                l, b,
            )
            for (i in 0..3) {
                canvas.drawCircle(corners[i * 2], corners[i * 2 + 1], 8f * density, handleFill)
                canvas.drawCircle(corners[i * 2], corners[i * 2 + 1], 4f * density, handleCore)
            }
            val mids = floatArrayOf(
                (l + r) / 2f, t,
                r, (t + b) / 2f,
                (l + r) / 2f, b,
                l, (t + b) / 2f,
            )
            for (i in 0..3) {
                canvas.drawCircle(mids[i * 2], mids[i * 2 + 1], 6f * density, handleFill)
                canvas.drawCircle(mids[i * 2], mids[i * 2 + 1], 3f * density, handleCore)
            }

            // Delete badge (X) just outside the top-right corner
            deleteBadgeCenter()?.let { (bx, by) ->
                canvas.drawCircle(bx, by, deleteR, plusBg)
                canvas.drawCircle(bx, by, deleteR, plusBorder)
                val arm = 6f * density
                canvas.drawLine(bx - arm, by - arm, bx + arm, by + arm, plusGlyph)
                canvas.drawLine(bx + arm, by - arm, bx - arm, by + arm, plusGlyph)
            }
        }

        // Dream-only hint (the editor has a toolbar)
        if (!editAlways) {
            canvas.drawText(
                "Drag to move · handles to resize",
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
    }
}
