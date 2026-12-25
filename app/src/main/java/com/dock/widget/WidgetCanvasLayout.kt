package com.dock.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.dock.ui.theme.Dock
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Free-form canvas — shared by the screensaver's Main page, the extra
 * widget pages and the in-app "Edit dock" screen.
 *
 * Two kinds of child live on it:
 *  - STATIC ITEMS — the Main page's clock, date and battery, registered
 *    with [registerItem] and placed from their own `main_item_*` rects;
 *  - WIDGET SLOTS — created by [WidgetHostManager] and placed from
 *    `slot_rect_*`.
 *
 * Both take part in the same geometry, so the clock can never end up under
 * a widget and a widget can never be dropped on the date: one
 * [Placement.resolve] pass covers every child, in child order.
 *
 * Every rect is a normalized x/y/w/h fraction of the canvas, so ONE layout
 * adapts to portrait, landscape and any resolution.
 *
 * Gestures (on the canvas, so the slot lock guard keeps blocking widget
 * taps while locked):
 *  - tap a child → select: outline + 8 handles (4 corners, 4 edge midpoints)
 *  - tap the WIDGET that is ALREADY selected → the tap goes to the widget
 *    itself, so its own controls (play, check, open) work; a finger that
 *    moves instead of tapping is taken back as a drag
 *  - drag the body → move freely anywhere, snapping to screen
 *    center/margins and sibling edges with guide lines + haptic tick; a drop
 *    on top of a sibling pushes it clear instead of leaving one on another
 *  - drag any handle → free resize: width and height independently,
 *    anchored on the opposite edges, min 60dp, clamped inside the canvas and
 *    stopped by a sibling it would otherwise grow over
 *  - the selected/dragged child is drawn above the others (elevation; child
 *    order is fixed, so it cannot be reordered)
 *  - "+" (top-left) → open the widget picker
 *  - the X badge removes a WIDGET — the clock, date and battery cannot be
 *    removed, so they never show it
 *  - tap empty space → deselect
 *
 * The editor ([editAlways]) is the only editable surface: the screensaver's
 * canvas is display-only (nothing there is selected, moved or resized; use
 * Edit dock).
 */
class WidgetCanvasLayout(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {

    private companion object {
        const val TAG = "WidgetCanvas"
    }

    private val manager get() = WidgetHostManager.getInstance(context)
    private val density = resources.displayMetrics.density

    /**
     * True only on the Edit dock canvas. The screensaver's canvas is
     * display-only: no selection, no drag, no resize, no "+" (R15).
     */
    var editAlways = false

    /** Editor's "+" callback. */
    var onAddRequest: (() -> Unit)? = null

    /**
     * Draw the built-in "+" add button in the top-left corner (Edit dock).
     * Edit dock turns it OFF: its toolbar already has a "+" and the floating
     * one collided with the undo/redo pair and with the user's items.
     */
    var showAddButton: Boolean = true

    /**
     * Static items on this canvas: child view → rect key base, in child
     * order. Registered before the widget manager creates its slot
     * containers, and [slotChildren] excludes them by identity, so the two
     * kinds never get confused whatever order they arrive in.
     */
    private val itemRectKeys = LinkedHashMap<View, String>()

    /** First-run rect per item key: (portrait, landscape). */
    private val itemDefaults = HashMap<String, Pair<FloatArray, FloatArray>>()

    /** Resolved item rects in canvas pixels, refreshed on every layout. */
    private val itemRectsPx = HashMap<String, RectF>()

    /**
     * True when this canvas carries clock/date/battery items — i.e. it IS
     * the page, not just a widget rail. The widget host uses it to keep the
     * rail visible when widgets are switched off.
     */
    var holdsStaticItems = false
        private set

    /** Called after every layout / commit with the items' pixel rects. */
    var onItemsLaidOut: (() -> Unit)? = null

    /**
     * Fired when a USER action (drag drop, resize drop, align) committed a
     * new rect to prefs. Not fired for corrections made while applying the
     * stored layout (applyPositions resolves and persists those itself).
     * Edit dock uses it to record an undo step.
     */
    var onLayoutCommitted: (() -> Unit)? = null

    /** True while applyPositions runs (re-deriving from prefs, not a user edit). */
    private var applyingLayout = false

    /** Register a static item and its first-run rects (portrait, landscape). */
    fun registerItem(view: View, rectKey: String, defaults: Pair<FloatArray, FloatArray>) {
        itemRectKeys[view] = rectKey
        itemDefaults[rectKey] = defaults
        holdsStaticItems = true
        if (isAttachedToWindow && width > 0 && height > 0) applyPositions()
    }

    /** Resolved pixel rect of an item, or null while it takes no room. */
    fun itemRectPx(key: String): RectF? = itemRectsPx[key]

    /** Re-derive the whole layout (an item's visibility or a binding changed). */
    fun reapply() {
        applyPositions()
    }

    /** Selection callback: CHILD index (-1 = none), -items first, then slots. */
    var onSelectionChanged: ((Int) -> Unit)? = null

    /**
     * Fired true when a drag or resize starts, false when the gesture ends.
     * Edit dock uses it to hide the floating align card while the finger is
     * down so the card never covers the item being moved.
     */
    var onInteraction: ((Boolean) -> Unit)? = null

    /** Rect key of the selected child when it is a static item, else null. */
    fun itemKeyAt(childIndex: Int): String? =
        childAt(childIndex)?.let { itemRectKeys[it] }

    /** Widget slot of the selected child, or -1 when it is not a slot. */
    fun slotIndexAt(childIndex: Int): Int =
        childAt(childIndex)?.let { slotIndexOf(it) } ?: -1

    /** Bounds of the selected child in canvas pixels, or null when none. */
    fun selectedRectPx(): RectF? {
        val c = childAt(selectedChild) ?: return null
        if (!participates(c)) return null
        return RectF(c.left.toFloat(), c.top.toFloat(), c.right.toFloat(), c.bottom.toFloat())
    }

    private var selectedChild = -1

    private fun select(childIndex: Int) {
        val changed = selectedChild != childIndex
        selectedChild = childIndex
        // Selection is also z-order: whatever you picked is drawn on top.
        raise(childIndex)
        if (changed) onSelectionChanged?.invoke(childIndex)
    }

    // Move state
    private var moveChild: View? = null
    private var downX = 0f
    private var downY = 0f
    private var startL = 0
    private var startT = 0
    private var pendingChild = -1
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
    private var resizeChild: View? = null
    private var edgeL = false
    private var edgeR = false
    private var edgeT = false
    private var edgeB = false
    private var rectL = 0
    private var rectT = 0
    private var rectR = 0
    private var rectB = 0

    // 24dp: the old 60dp floor was taller than the date/battery boxes
    // (h 0.07-0.096 of a 1920px canvas = 135-185px), so their bottom
    // edge could never be dragged up and their size never went down.
    private val minPx = (24 * density).toInt()
    private val snapPx = 6 * density
    private val cornerHitPx = 30f * density
    private val edgeHitPx = 26f * density
    private val marginPx = 16 * density
    private val plusCx = 34f * density
    private val plusCy = 34f * density
    private val plusR = 22f * density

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


    private fun haptic() {
        try {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        } catch (_: Exception) {
        }
    }

    private fun editActive(): Boolean = editAlways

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
    // Children: static items and widget slots
    // ------------------------------------------------------------------

    private fun childAt(index: Int): View? =
        if (index in 0 until childCount) getChildAt(index) else null

    private fun childIndexOf(view: View): Int =
        (0 until childCount).firstOrNull { getChildAt(it) === view } ?: -1

    /** The slot containers in slot order (static items excluded). */
    private fun slotChildren(): List<View> {
        val out = ArrayList<View>(manager.slotCount)
        for (i in 0 until childCount) {
            val c = getChildAt(i) ?: continue
            if (itemRectKeys.containsKey(c)) continue
            out += c
            if (out.size >= manager.slotCount) break
        }
        return out
    }

    private fun slotChild(slot: Int): View? = slotChildren().getOrNull(slot)

    /** Slot index of a child, or -1 when it is a static item (or unknown). */
    private fun slotIndexOf(child: View): Int = slotChildren().indexOf(child)

    /**
     * An item with no visible content — battery off, date off — takes no
     * room and must not block a widget from using it.
     */
    private fun hasVisibleContent(v: View): Boolean {
        if (v.visibility != View.VISIBLE) return false
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) if (hasVisibleContent(v.getChildAt(i))) return true
            return false
        }
        return true
    }

    /** Whether [c] takes part in the layout, and therefore in overlap checks. */
    private fun participates(c: View): Boolean {
        if (itemRectKeys.containsKey(c)) return hasVisibleContent(c)
        if (c.visibility == View.GONE) return false
        val slot = slotIndexOf(c)
        return slot >= 0 &&
            manager.isSlotBoundFor(this, slot) &&
            manager.slotAllowedFor(this, slot)
    }

    /** Only a bound widget slot can be removed — never the clock/date/battery. */
    private fun canDelete(c: View?): Boolean {
        if (c == null || itemRectKeys.containsKey(c)) return false
        val slot = slotIndexOf(c)
        return slot >= 0 && manager.isSlotBoundFor(this, slot)
    }

    // ------------------------------------------------------------------
    // Geometry
    // ------------------------------------------------------------------

    private fun canvasW(): Int = (width - paddingLeft - paddingRight).coerceAtLeast(1)
    private fun canvasH(): Int = (height - paddingTop - paddingBottom).coerceAtLeast(1)
    private fun canvasWf(): Float = canvasW().toFloat()
    private fun canvasHf(): Float = canvasH().toFloat()

    private fun slotAt(x: Float, y: Float): Int {
        var best = -1
        var bestZ = Float.NEGATIVE_INFINITY
        for (i in 0 until childCount) {
            val c = getChildAt(i) ?: continue
            // Only live children take hits: an unbound / out-of-scope slot
            // container is invisible but can still carry stale full-canvas
            // bounds and swallow every tap meant for the item beneath it.
            if (!participates(c)) continue
            if (x >= c.left && x <= c.right && y >= c.top && y <= c.bottom) {
                // Children are drawn in Z order, so hit-test the same way:
                // whatever is on top wins, not the lowest child index.
                if (c.elevation > bestZ || (c.elevation == bestZ && i > best)) {
                    best = i
                    bestZ = c.elevation
                }
            }
        }
        return best
    }

    private data class Handle(val l: Boolean, val r: Boolean, val t: Boolean, val b: Boolean)

    /** 8 handles on a child: 4 corners + 4 edge midpoints (corners win ties). */
    private fun handleAt(child: View, x: Float, y: Float): Handle? {
        if (child.visibility == View.GONE) return null
        val l = child.left.toFloat()
        val t = child.top.toFloat()
        val r = child.right.toFloat()
        val b = child.bottom.toFloat()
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

    private fun inPlus(x: Float, y: Float): Boolean =
        showAddButton && hypot(x - plusCx, y - plusCy) <= plusR

    /** Delete badge sits just outside the selection's top-right corner. */
    private val deleteR = 14f * density

    private fun deleteBadgeCenter(): Pair<Float, Float>? {
        val sel = childAt(selectedChild) ?: return null
        // Items are not removable: no badge, no delete hit area.
        if (!canDelete(sel)) return null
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

    /** First-run rect for a static item, picked for this canvas's orientation. */
    private fun seedItemRect(key: String): FloatArray {
        val landscape = width >= height
        val rect = itemDefaults[key]
            ?.let { if (landscape) it.second else it.first }
            ?: floatArrayOf(0.10f, 0.40f, 0.80f, 0.20f)
        Log.d(TAG, "seedItemRect $key ${if (landscape) "landscape" else "portrait"} -> ${rect.toList()}")
        manager.persistItemRectFor(this, key, rect[0], rect[1], rect[2], rect[3])
        return rect
    }

    /** Apply persisted (or seeded/auto-placed) rects to every child. */
    fun applyPositions() {
        if (applyingLayout) return
        applyingLayout = true
        try {
            applyPositionsInner()
        } finally {
            applyingLayout = false
        }
    }

    private fun applyPositionsInner() {
        // Edit dock's canvas gets its first layout pass before EditorScreen's
        // LaunchedEffect calls init(): with no binding the orientation suffix
        // falls back to "_p" and the min-size pass uses THIS box's height, so
        // the run wrote landscape-editor minimums into the portrait keys
        // (main_item_* h 0.07 -> 0.2461) and left overlaps that then made
        // every drag/resize fail the invalidCommit check. Wait for the
        // binding: init()/bindPage() call recomputeSlots -> applyPositions.
        if (!manager.isRailBound(this)) return
        if (width == 0 || height == 0) {
            if (waitingLogged < 5) {
                waitingLogged++
                Log.d(
                    TAG,
                    "applyPositions: waiting for layout (${width}x${height}) " +
                        "shown=$isShown visibility=$visibility attached=$isAttachedToWindow",
                )
            }
            // A rail that is GONE never gets a layout pass, so an unbounded
            // re-post here spins the main thread at 100% for as long as the
            // screensaver runs. Retry only while the view can actually be
            // laid out, at frame cadence, and stop after ~1.4s; when the view
            // really gets a size, onSizeChanged applies the real layout.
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
        // Normalized minimums: 60dp as a fraction of the REAL screen in the
        // orientation this rail belongs to — NOT of this view. Edit dock can be
        // a scaled box for the other orientation (a short box: 638px tall on a
        // landscape phone), and a minimum derived from that box was huge
        // (24.6% of height) and got baked into the stored rects. On a
        // full-screen canvas (the dream, or the editor in the phone's own
        // orientation) this is identical to the old result.
        val dm = resources.displayMetrics
        val longestPx = maxOf(dm.widthPixels, dm.heightPixels).toFloat()
        val shortestPx = minOf(dm.widthPixels, dm.heightPixels).toFloat()
        val designingLandscape = manager.railIsLandscape(this) ?: (width >= height)
        val designW = if (designingLandscape) longestPx else shortestPx
        val designH = if (designingLandscape) shortestPx else longestPx
        val minW = (minPx / designW).coerceAtLeast(0.02f)
        val minH = (minPx / designH).coerceAtLeast(0.02f)

        // R11-1: read every child's rect, sanitize it and resolve the WHOLE
        // layout in normalized space before a single child is positioned.
        // Items come first (they are the page's own content), then the bound
        // widget slots — so a new widget is what gets pushed aside when it
        // would land on the clock, never the other way round.
        val views = ArrayList<View>()
        val rects = ArrayList<NRect?>()
        val keys = ArrayList<String?>()   // item rect key, null for a slot
        val slots = ArrayList<Int>()      // slot index, -1 for an item
        val bound = (0 until manager.slotCount).filter { manager.isSlotBoundFor(this, it) }

        for ((view, key) in itemRectKeys) {
            // Hidden date / switched-off battery: no room, no overlap.
            if (!hasVisibleContent(view)) continue
            val raw = manager.readItemRectFor(this, key) ?: seedItemRect(key)
            views += view
            rects += NRect(raw[0], raw[1], raw[2], raw[3])
            keys += key
            slots += -1
        }
        for (slot in 0 until manager.slotCount) {
            val child = slotChild(slot) ?: continue
            // Hidden when widgets are off, when unbound, or when the widget
            // is scoped to the other orientation only: it must not show here,
            // take room here or block a resize of the ones that do.
            val show = manager.isEnabled() &&
                manager.isSlotBoundFor(this, slot) &&
                manager.slotAllowedFor(this, slot)
            child.visibility = if (show) View.VISIBLE else View.GONE
            if (!show) continue
            val raw = manager.readSlotRectFor(this, slot)
                ?: autoRect(slot, bound.indexOf(slot).coerceAtLeast(0), bound.size.coerceAtLeast(1))
            views += child
            rects += NRect(
                raw[0],
                raw[1],
                raw[2] * manager.slotScale(slot),
                raw[3] * manager.slotScaleY(slot),
            )
            keys += null
            slots += slot
        }
        val resolved = Placement.resolve(rects, minW, minH)

        // Write back anything the resolver had to correct (persistItem/Slot
        // sanitizes again, so this can never introduce a bad value).
        for (k in views.indices) {
            val before = rects[k] ?: continue
            val after = resolved[k] ?: continue
            if (kotlin.math.abs(before.x - after.x) > 0.001f ||
                kotlin.math.abs(before.y - after.y) > 0.001f ||
                kotlin.math.abs(before.w - after.w) > 0.001f ||
                kotlin.math.abs(before.h - after.h) > 0.001f
            ) {
                Log.d(TAG, "placement corrected child $k: $before -> $after")
                val key = keys[k]
                if (key != null) {
                    manager.persistItemRectFor(this, key, after.x, after.y, after.w, after.h)
                } else {
                    manager.persistSlotRectFor(this, slots[k], after.x, after.y, after.w, after.h)
                }
            }
        }

        var lpChanged = false
        itemRectsPx.clear()
        for (k in views.indices) {
            val child = views[k]
            val r = resolved[k] ?: continue
            var w = (r.w * cw).roundToInt().coerceAtLeast((minW * cw).roundToInt().coerceAtLeast(1))
            var h = (r.h * ch).roundToInt().coerceAtLeast((minH * ch).roundToInt().coerceAtLeast(1))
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
            keys[k]?.let {
                itemRectsPx[it] = RectF(
                    l.toFloat(), t.toFloat(), (l + w).toFloat(), (t + h).toFloat(),
                )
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
        if (itemRectKeys.isNotEmpty()) onItemsLaidOut?.invoke()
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
        manager.persistSlotRectFor(this, slot, x, y, w, h)
        return floatArrayOf(x, y, w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyPositions()
    }

    // ---------------------------------------------------------------
    // Widget size options: pushed from onLayout, with the slot's REAL size
    // ---------------------------------------------------------------

    private val pushedW = IntArray(4)
    private val pushedH = IntArray(4)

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
     * Only slot containers get options — the clock/date/battery items are
     * not widgets and must never be handed to a provider.
     */
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val slots = slotChildren()
        for (slot in slots.indices) {
            val c = slots[slot]
            if (c.visibility != View.VISIBLE || !manager.isSlotBoundFor(this, slot)) continue
            if (c.width <= 0 || c.height <= 0) continue
            if (slot !in pushedW.indices) continue
            if (pushedW[slot] != c.width || pushedH[slot] != c.height) {
                pushedW[slot] = c.width
                pushedH[slot] = c.height
                manager.pushWidgetOptionsFor(this, slot)
            }
        }
    }

    /** Commit one child's laid-out rect to prefs (item or widget slot). */
    private fun persist(child: View) {
        val lp = child.layoutParams as? FrameLayout.LayoutParams ?: return
        // Clamp on the way out too: nothing unclamped can ever reach prefs, so
        // a rect restored later can never put a child outside the canvas.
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
        if (invalidCommit(child, l, t, w, h)) {
            Log.d(TAG, "persist: refusing invalid rect, reverting")
            applyPositions()
            return
        }
        val x = l / canvasWf()
        val y = t / canvasHf()
        val nw = w / canvasWf()
        val nh = h / canvasHf()
        val itemKey = itemRectKeys[child]
        if (itemKey != null) {
            manager.persistItemRectFor(this, itemKey, x, y, nw, nh)
            itemRectsPx[itemKey] = RectF(
                l.toFloat(), t.toFloat(), (l + w).toFloat(), (t + h).toFloat(),
            )
        } else {
            val slot = slotIndexOf(child)
            if (slot >= 0) manager.persistSlotRectFor(this, slot, x, y, nw, nh)
        }
        // Sizes derive from rects, so a resize/move of an item re-derives them.
        onItemsLaidOut?.invoke()
        if (!applyingLayout) onLayoutCommitted?.invoke()
    }

    /** Outcome of [alignSelected]: it moved, it was already there, or no room. */
    enum class AlignOutcome { MOVED, NO_CHANGE, BLOCKED }

    /**
     * Align the selected child to the canvas: [horizontal] is "l" / "c" / "r",
     * [vertical] is "t" / "m" / "b", and null leaves that axis alone. This is
     * the quick-align half of Edit dock's free drag — same commit path as a
     * drop, so a move that would leave the canvas or sit on a sibling is
     * refused and nothing is written to prefs.
     */
    fun alignSelected(horizontal: String?, vertical: String?): AlignOutcome {
        if (!manager.isRailBound(this)) return AlignOutcome.NO_CHANGE
        val child = childAt(selectedChild) ?: return AlignOutcome.NO_CHANGE
        if (!participates(child)) return AlignOutcome.NO_CHANGE
        val lp = child.layoutParams as? FrameLayout.LayoutParams ?: return AlignOutcome.NO_CHANGE
        val w = lp.width.coerceIn(1, canvasW())
        val h = lp.height.coerceIn(1, canvasH())
        val l = when (horizontal) {
            "l" -> 0
            "c" -> (canvasW() - w) / 2
            "r" -> canvasW() - w
            else -> lp.leftMargin
        }.coerceIn(0, (canvasW() - w).coerceAtLeast(0))
        val t = when (vertical) {
            "t" -> 0
            "m" -> (canvasH() - h) / 2
            "b" -> canvasH() - h
            else -> lp.topMargin
        }.coerceIn(0, (canvasH() - h).coerceAtLeast(0))
        if (l == lp.leftMargin && t == lp.topMargin) return AlignOutcome.NO_CHANGE
        // Same rule as the resize drag: refuse only an overlap the move would
        // NEWLY create. A layout that is already overlapping (e.g. a slot that
        // spans most of the canvas) must stay alignable — the old strict check
        // made every align pill a silent no-op for such a layout.
        val self = childIndexOf(child)
        val curRect = RectF(
            lp.leftMargin.toFloat(), lp.topMargin.toFloat(),
            (lp.leftMargin + lp.width).toFloat(), (lp.topMargin + lp.height).toFloat(),
        )
        val curOverlaps = overlappingSlots(curRect, self).toSet()
        val target = RectF(l.toFloat(), t.toFloat(), (l + w).toFloat(), (t + h).toFloat())
        val newOverlaps = overlappingSlots(target, self).toSet()
        if (newOverlaps.isNotEmpty() && !curOverlaps.containsAll(newOverlaps)) {
            return AlignOutcome.BLOCKED
        }
        lp.leftMargin = l
        lp.topMargin = t
        child.layoutParams = lp
        // Commit directly (persist's strict veto would refuse the same move we
        // just accepted). Bounds are already clamped above.
        val nx = l / canvasWf()
        val ny = t / canvasHf()
        val nw = w / canvasWf()
        val nh = h / canvasHf()
        val itemKey = itemRectKeys[child]
        if (itemKey != null) {
            manager.persistItemRectFor(this, itemKey, nx, ny, nw, nh)
            itemRectsPx[itemKey] = RectF(l.toFloat(), t.toFloat(), (l + w).toFloat(), (t + h).toFloat())
        } else {
            val slot = slotIndexOf(child)
            if (slot >= 0) manager.persistSlotRectFor(this, slot, nx, ny, nw, nh)
        }
        onItemsLaidOut?.invoke()
        onLayoutCommitted?.invoke()
        invalidate()
        return AlignOutcome.MOVED
    }

    /** True when a candidate pixel rect escapes the canvas or hits a sibling. */
    private fun invalidCommit(self: View, l: Int, t: Int, w: Int, h: Int): Boolean {
        if (l < 0 || t < 0 || w <= 0 || h <= 0) return true
        if (l + w > canvasW() || t + h > canvasH()) return true
        val me = RectF(l.toFloat(), t.toFloat(), (l + w).toFloat(), (t + h).toFloat())
        for (i in 0 until childCount) {
            val c = getChildAt(i) ?: continue
            if (c === self || !participates(c)) continue
            val other = childRect(i) ?: continue
            if (intersects(me, other)) return true
        }
        return false
    }

    // ------------------------------------------------------------------
    // Overlap: children may never sit on top of each other
    // ------------------------------------------------------------------

    /** Participating child's rect in canvas pixels, or null. */
    private fun childRect(childIndex: Int): RectF? {
        val c = childAt(childIndex) ?: return null
        if (!participates(c)) return null
        return RectF(c.left.toFloat(), c.top.toFloat(), c.right.toFloat(), c.bottom.toFloat())
    }

    private fun intersects(a: RectF, b: RectF): Boolean =
        a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top

    /** Every participating child that [rect] would sit on top of. */
    private fun overlappingSlots(rect: RectF, excludeChild: Int): List<Int> =
        (0 until childCount).filter { i ->
            i != excludeChild && childRect(i)?.let { intersects(rect, it) } == true
        }

    /**
     * Push [child] out of every sibling it overlaps, smallest move first, and
     * only along moves that stay inside the canvas. Called when a drag is
     * dropped and when the layout is applied, so an overlap can neither be
     * created nor be left behind by an older layout.
     *
     * Returns true when anything moved (and persists the new position).
     */
    private fun pushApart(child: View): Boolean {
        val self = childIndexOf(child)
        if (self < 0) return false
        val me = childRect(self) ?: return false
        var moved = false
        var guard = 0
        while (guard++ < 12) {
            val hit = overlappingSlots(me, self).firstOrNull() ?: break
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
        persist(child)
        return true
    }

    /**
     * Draw order is child order, and reordering children would break the
     * item/slot mapping, so elevation gives the same result without moving
     * anything: the selected or dragged child renders above its siblings and
     * [slotAt] resolves a hit in favour of whatever is on top.
     */
    private fun raise(targetIndex: Int) {
        for (i in 0 until childCount) {
            val c = getChildAt(i) ?: continue
            val want = if (i == targetIndex) 12f * density else 0f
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
            if (!participates(c)) continue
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
            if (!participates(c)) continue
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

    private fun beginMove(child: View, x: Float, y: Float) {
        val lp = child.layoutParams as? FrameLayout.LayoutParams ?: return
        moveChild = child
        onInteraction?.invoke(true)
        downX = x
        downY = y
        startL = lp.leftMargin
        startT = lp.topMargin
        select(childIndexOf(child))
        haptic()
    }

    private fun moveTo(x: Float, y: Float) {
        val child = moveChild ?: return
        val lp = child.layoutParams as? FrameLayout.LayoutParams ?: return
        val exclude = childIndexOf(child)
        val maxL = (canvasW() - lp.width).coerceAtLeast(0)
        val maxT = (canvasH() - lp.height).coerceAtLeast(0)
        var l = (startL + (x - downX)).coerceIn(0f, maxL.toFloat())
        var t = (startT + (y - downY)).coerceIn(0f, maxT.toFloat())
        var guideV = Float.NaN
        var guideH = Float.NaN
        snap(l, lp.width, vTargets(exclude)).let { (s, g) ->
            l = s.roundToInt().coerceIn(0, maxL).toFloat()
            guideV = g
        }
        snap(t, lp.height, hTargets(exclude)).let { (s, g) ->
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

    private fun beginResize(child: View, handle: Handle) {
        val lp = child.layoutParams as? FrameLayout.LayoutParams ?: return
        resizeChild = child
        onInteraction?.invoke(true)
        select(childIndexOf(child))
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
        val child = resizeChild ?: return
        if (edgeR) rectR = x.roundToInt().coerceIn(minOf(rectL + minPx, canvasW()), canvasW())
        if (edgeL) rectL = x.roundToInt().coerceIn(0, maxOf(rectR - minPx, 0))
        if (edgeB) rectB = y.roundToInt().coerceIn(minOf(rectT + minPx, canvasH()), canvasH())
        if (edgeT) rectT = y.roundToInt().coerceIn(0, maxOf(rectB - minPx, 0))
        val lp = child.layoutParams as? FrameLayout.LayoutParams ?: return
        val self = childIndexOf(child)
        // A growing edge stops at a sibling: resizing may not push one child
        // over another (the free move is what gets resolved on drop instead).
        // A layout that is ALREADY overlapping must stay editable, otherwise
        // every resize is refused forever: the guard only refuses overlap that
        // the resize would newly create.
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
        val currentOverlaps =
            if (current != null) overlappingSlots(current, self).toSet() else emptySet()
        val newOverlaps = overlappingSlots(proposed, self).toSet()
        if (newOverlaps.isEmpty() || currentOverlaps.containsAll(newOverlaps)) {
            val w = rectR - rectL
            val h = rectB - rectT
            if (lp.width != w || lp.height != h || lp.leftMargin != rectL || lp.topMargin != rectT) {
                lp.width = w
                lp.height = h
                lp.leftMargin = rectL
                lp.topMargin = rectT
                child.layoutParams = lp
                // Re-derive the item sizes from the new box WHILE the finger
                // is still down: the clock glyphs have to grow with the box as
                // he drags, not only when he lets go.
                onItemsLaidOut?.invoke()
            }
        }
        invalidate()
    }

    private fun clearGestureState() {
        if (moveChild != null || resizeChild != null) onInteraction?.invoke(false)
        moveChild = null
        resizeChild = null
        pendingChild = -1
        pendingPlus = false
        pendingEmpty = false
        pendingRemove = false
        snapVGuide = Float.NaN
        snapHGuide = Float.NaN
    }

    /** True when the current selection is a bound widget slot (not an item). */
    private fun selectedIsWidget(): Boolean = canDelete(childAt(selectedChild))

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                // A tap on the widget that is already selected belongs to that
                // widget: selection happens on the first tap, the second one
                // reaches the widget's own controls (play, check, open). The
                // canvas still takes the gesture back the moment the finger
                // moves, so dragging keeps working. Static items have no
                // controls of their own, so they never take it over.
                val sel = childAt(selectedChild)
                passThroughGesture = editActive() &&
                    sel != null &&
                    selectedIsWidget() &&
                    childRect(selectedChild)?.contains(ev.x, ev.y) == true &&
                    handleAt(sel, ev.x, ev.y) == null &&
                    !inPlus(ev.x, ev.y) &&
                    !inDeleteBadge(ev.x, ev.y)
                if (passThroughGesture) {
                    pendingChild = selectedChild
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
            // Screensaver: display-only. Consume here; the slot lock guard
            // owns whatever reaches the widget itself.
            return true
        }

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                pendingChild = -1
                pendingPlus = false
                pendingEmpty = false
                pendingRemove = false
                when {
                    inPlus(ev.x, ev.y) -> pendingPlus = true
                    selectedChild >= 0 && inDeleteBadge(ev.x, ev.y) -> pendingRemove = true
                    else -> {
                        val sel = childAt(selectedChild)
                        val handle =
                            if (sel != null && participates(sel)) handleAt(sel, ev.x, ev.y)
                            else null
                        if (handle != null && sel != null) {
                            beginResize(sel, handle)
                        } else {
                            val idx = slotAt(ev.x, ev.y)
                            val c = childAt(idx)
                            val selectable = c != null && (
                                itemRectKeys.containsKey(c) ||
                                    slotIndexOf(c).let { s ->
                                        s >= 0 && manager.isSlotBoundFor(this, s)
                                    }
                                )
                            if (selectable) pendingChild = idx else pendingEmpty = true
                        }
                    }
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val x = ev.x
                val y = ev.y
                if (resizeChild != null) {
                    resizeTo(x, y)
                    return true
                }
                if (moveChild == null && pendingChild >= 0) {
                    if (abs(x - downX) > 8 || abs(y - downY) > 8) {
                        childAt(pendingChild)?.let { beginMove(it, x, y) }
                    }
                }
                if (moveChild != null) moveTo(x, y)
                return true
            }

            MotionEvent.ACTION_UP -> {
                val wasResize = resizeChild != null
                val wasMove = moveChild != null
                val movedChild = moveChild
                val tappedChild = childAt(pendingChild)
                val tappedPlus = pendingPlus
                val tappedEmpty = pendingEmpty
                val tappedRemove = pendingRemove
                if (wasResize) resizeChild?.let { persist(it) }
                // Dropped on top of a sibling: push it clear FIRST, then let
                // persist validate — if it still does not fit, persist refuses
                // the rect and reverts to the last valid layout (R11-1).
                if (wasMove) {
                    movedChild?.let { pushApart(it) ; persist(it) }
                }
                clearGestureState()

                when {
                    wasResize || wasMove -> invalidate()
                    tappedRemove -> {
                        if (canDelete(tappedChild)) {
                            val slot = tappedChild?.let { slotIndexOf(it) } ?: -1
                            if (slot >= 0) {
                                haptic()
                                manager.removeWidget(slot)
                                select(-1)
                                invalidate()
                            }
                        }
                    }
                    tappedPlus -> addWidget()
                    tappedChild != null -> {
                        select(childIndexOf(tappedChild))
                        invalidate()
                    }
                    tappedEmpty -> {
                        select(-1)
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

    /** Open the widget picker (Edit dock only). */
    private fun addWidget() {
        onAddRequest?.invoke()
    }

    // ------------------------------------------------------------------
    // Drawing: "+" button, selection + handles, snap guides
    // ------------------------------------------------------------------

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!editActive()) return

        // "+" add button (top-left), only when the host asks for it
        if (showAddButton) {
            val plusRect = RectF(plusCx - plusR, plusCy - plusR, plusCx + plusR, plusCy + plusR)
            canvas.drawRoundRect(plusRect, plusR, plusR, plusBg)
            canvas.drawRoundRect(plusRect, plusR, plusR, plusBorder)
            canvas.drawLine(plusCx - 8f * density, plusCy, plusCx + 8f * density, plusCy, plusGlyph)
            canvas.drawLine(plusCx, plusCy - 8f * density, plusCx, plusCy + 8f * density, plusGlyph)
        }

        // Snap guides
        if (!snapVGuide.isNaN()) {
            canvas.drawLine(snapVGuide, 0f, snapVGuide, height.toFloat(), guidePaint)
        }
        if (!snapHGuide.isNaN()) {
            canvas.drawLine(0f, snapHGuide, width.toFloat(), snapHGuide, guidePaint)
        }

        // Selection: outline + 8 handles (items are selectable too — they can
        // be moved and resized, just not deleted).
        val sel = childAt(selectedChild)
        if (sel != null && participates(sel)) {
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

            // Delete badge (X) just outside the top-right corner — widgets only,
            // deleteBadgeCenter() returns null for the clock/date/battery.
            deleteBadgeCenter()?.let { (bx, by) ->
                canvas.drawCircle(bx, by, deleteR, plusBg)
                canvas.drawCircle(bx, by, deleteR, plusBorder)
                val arm = 6f * density
                canvas.drawLine(bx - arm, by - arm, bx + arm, by + arm, plusGlyph)
                canvas.drawLine(bx + arm, by - arm, bx - arm, by + arm, plusGlyph)
            }
        }

    }
}
