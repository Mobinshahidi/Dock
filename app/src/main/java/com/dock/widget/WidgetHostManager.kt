package com.dock.widget

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.annotation.VisibleForTesting
import androidx.preference.PreferenceManager
import com.dock.R

/**
 * WidgetHostManager — manages AppWidgetHost with 1–3 slots.
 *
 * Responsibilities:
 * - Create and manage AppWidgetHost + AppWidgetHostView instances
 * - Launch widget picker (ACTION_APPWIDGET_PICK)
 * - Add/remove/reorder slots per user config (1-3 slots)
 * - Style each slot: rounded corners, @color/bg_surface background, no shadows
 * - When widgets_enabled=false: hide rail and slot containers
 * - Release widget host on dream stop to avoid leaks
 */
class WidgetHostManager private constructor(
    private val context: Context
) {

    companion object {
        private const val TAG = "WidgetHostManager"
        private const val HOST_ID = 0xD0CC // "Dock"
        private const val MAX_SLOTS = 3
        private const val PREFS_NAME = "dock_widget_prefs"
        private const val PREFS_KEY_SLOT_COUNT = "widget_slot_count"
        private const val PREFS_KEY_SLOT_PREFIX = "widget_slot_"

        /**
         * Smallest accepted rect, as a fraction of the canvas — the stored
         * form of the layout's 60dp minimum (R11-1).
         */
        private const val MIN_N = 0.05f
        private const val PREFS_KEY_ENABLED = "widgets_enabled"

        @Volatile private var INSTANCE: WidgetHostManager? = null

        fun getInstance(context: Context): WidgetHostManager =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: WidgetHostManager(context.applicationContext).also { INSTANCE = it }
            }

        @VisibleForTesting
        fun resetInstance() {
            INSTANCE = null
        }
    }

    // AppWidgetHost
    private val appWidgetHost = LoggingAppWidgetHost(context, HOST_ID)
    private val appWidgetManager: AppWidgetManager = AppWidgetManager.getInstance(context)

    // Views
    private var widgetRail: ViewGroup? = null
    private val slotViews = arrayOfNulls<FrameLayout>(MAX_SLOTS)
    private val hostViews = arrayOfNulls<AppWidgetHostView>(MAX_SLOTS)

    // Host views kept per widget page. createView() re-inflates the widget's
    // RemoteViews and the slot stays blank until the provider answers — that
    // was the reload flash when the screensaver swapped pages. Keeping the
    // views lets a page swap just re-parent them into the new containers.
    private val pageHostCache = HashMap<Int, Array<AppWidgetHostView?>>()
    private val pageIdCache = HashMap<Int, IntArray>()

    // State
    var slotCount = 1
        private set
    private var isEnabled = true
    private var isStarted = false
    private var currentIsLandscape = false
    private var editingSurface = false

    /**
     * Which orientation the Edit dock is designing (R6-1). Set from the
     * orientation the editor passes to [init]; the screensaver ignores it and
     * always uses the phone's real orientation.
     */
    private var editorIsLandscape = true

    /** Which widget page this rail is bound to (1 = the classic page-1 keys). */
    var pageNum: Int = 1
        private set

    private fun widgetPrefs(): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Base binding key for this page, before any orientation suffix. */
    private fun bindingBase(slot: Int): String =
        if (pageNum == 1) "${PREFS_KEY_SLOT_PREFIX}$slot" else "page${pageNum}_slot$slot"

    /**
     * Orientation suffix for this surface. The Edit dock edits the
     * orientation its switch is on; the screensaver must use the orientation
     * the phone is actually in — using the editor's choice here would make a
     * portrait screensaver render the landscape layout. Layout sets are
     * always per orientation, seeded from the shared keys so an existing
     * layout keeps working untouched.
     */
    private fun suffix(): String {
        val landscape = if (editingSurface) editorIsLandscape else currentIsLandscape
        return if (landscape) "_l" else "_p"
    }

    /** Which orientation the Edit dock is designing (R6-1). */
    fun setEditorOrientation(isLandscape: Boolean) {
        editorIsLandscape = isLandscape
    }

    /**
     * Bindings are orientation-independent: which widget sits in a slot is
     * decided once, and the per-widget scope (R6-2) decides which
     * orientations show it.
     */
    private fun bindingKey(slot: Int): String = bindingBase(slot)

    /** Rect key base for this page; page 1 keeps living in the default prefs. */
    private fun rectBase(slot: Int): String =
        if (pageNum == 1) "slot_rect_${slot + 1}" else "page${pageNum}_slot_rect_${slot + 1}"

    private fun rectPrefs(): SharedPreferences =
        if (pageNum == 1) PreferenceManager.getDefaultSharedPreferences(context) else widgetPrefs()

    private fun rectKey(slot: Int): String = rectBase(slot) + suffix()

    /**
     * First use of an orientation layout copies the shared rectangles into
     * the per-orientation keys, so an existing layout keeps working and
     * nothing ever vanishes when you start designing one orientation.
     * Idempotent: it only fills keys that do not exist yet.
     */
    private fun seedSplitKeys() {
        val s = suffix()
        val rp = rectPrefs()
        for (i in 0 until slotCount) {
            val base = rectBase(i)
            val shared = rp.getString(base, null) ?: continue
            if (rp.getString(base + s, null) == null) {
                rp.edit().putString(base + s, shared).apply()
            }
        }
        Log.d(TAG, "seedOrientationRects: page=$pageNum suffix=$s done")
    }

    /**
     * "Apply to both" (R5-3): copy the layout currently being edited into the
     * shared keys and into the other orientation's keys, so both orientations
     * end up identical. Widget bindings are shared already, so only the
     * rectangles move.
     */
    fun applyToBoth() {
        val s = suffix()
        val other = if (s == "_l") "_p" else "_l"
        val rp = rectPrefs()
        val re = rp.edit()
        for (i in 0 until slotCount) {
            val base = rectBase(i)
            val cur = rp.getString(base + s, null)
            if (cur == null) {
                re.remove(base).remove(base + other)
            } else {
                re.putString(base, cur).putString(base + other, cur)
            }
        }
        re.apply()
        Log.d(TAG, "applyToBoth: page=$pageNum from suffix=$s")
    }

    // ------------------------------------------------------------------
    // Per-widget orientation scope (R6-2): Both / Portrait / Landscape on
    // the widget itself, replacing the page-level show-in-portrait/
    // show-in-landscape switches (R6-3).
    // ------------------------------------------------------------------

    private fun scopeKey(slot: Int): String =
        if (pageNum == 1) "slot_scope_$slot" else "page${pageNum}_slot_scope_$slot"

    /** "both" (default) / "p" / "l". */
    fun widgetScope(slot: Int): String =
        widgetPrefs().getString(scopeKey(slot), "both") ?: "both"

    fun setWidgetScope(slot: Int, scope: String) {
        widgetPrefs().edit().putString(scopeKey(slot), scope).apply()
        applyScopeAlphas()
        // The canvas hides out-of-scope widgets (and gives their room back),
        // so re-derive the layout as soon as the scope changes.
        recomputeSlots()
    }

    private fun scopeAllows(slot: Int, isLandscape: Boolean): Boolean =
        when (widgetScope(slot)) {
            "p" -> !isLandscape
            "l" -> isLandscape
            else -> true
        }

    /**
     * True when the slot's widget is allowed in the orientation currently
     * being designed (Edit dock) or shown (screensaver). An out-of-scope
     * widget is not drawn at all and does not take part in the layout: while
     * it was left dimmed in the editor its box still blocked resizing of the
     * widgets that do show in this orientation.
     */
    fun slotAllowedHere(slot: Int): Boolean = scopeAllows(slot, currentIsLandscape)

    private fun applyScopeAlphas() {
        for (i in 0 until slotCount) {
            val view = hostViews[i] ?: continue
            view.alpha = if (scopeAllows(i, currentIsLandscape)) 1f else 0f
        }
    }

    /**
     * True when [pageNum] has at least one widget whose scope allows this
     * orientation — the screensaver uses it to decide whether the page would
     * render anything at all (so it never opens on a blank page).
     */
    fun pageHasWidget(context: Context, pageNum: Int, isLandscape: Boolean): Boolean {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        for (i in 0 until 3) {
            val base = if (pageNum == 1) "${PREFS_KEY_SLOT_PREFIX}$i" else "page${pageNum}_slot$i"
            if (p.getString("${base}_provider", null) == null) continue
            val scope = p.getString(
                if (pageNum == 1) "slot_scope_$i" else "page${pageNum}_slot_scope_$i",
                "both",
            ) ?: "both"
            val allowed = when (scope) {
                "p" -> !isLandscape
                "l" -> isLandscape
                else -> true
            }
            if (allowed) return true
        }
        return false
    }

    // Themed context for RemoteViews inflation (set by init)
    private var viewContext: Context = context

    /**
     * Initialize with the widget rail container and the current orientation.
     *
     * @param editingSurface the Edit dock screen: it must always show the widgets it
     *   edits, so the screensaver's per-orientation visibility toggle does not apply
     *   there (otherwise a user who turned widgets off in portrait gets an empty,
     *   uneditable canvas).
     */
    fun init(widgetRail: ViewGroup, isLandscape: Boolean, editingSurface: Boolean = false, pageNum: Int = 1) {
        val prevPage = this.pageNum
        this.widgetRail = widgetRail
        this.editingSurface = editingSurface
        this.viewContext = widgetRail.context.applicationContext
        this.currentIsLandscape = isLandscape
        this.pageNum = pageNum
        if (editingSurface) editorIsLandscape = isLandscape
        loadPersistedState()
        seedSplitKeys()
        createSlotViews()
        // Re-parent already-bound host views into the new slot containers —
        // the rail instance may have changed (screensaver ↔ Edit dock).
        // Only when they belong to this same page: another page's views must
        // not be dragged into this rail.
        if (prevPage == pageNum) {
            for (i in 0 until slotCount) {
                hostViews.getOrNull(i)?.let { setHostView(i, it) }
            }
        }
        // The rail starts GONE in XML; if setEnabled() ran while the rail
        // was still null, apply the desired visibility now that it exists.
        if (isEnabled) showRail() else hideRail()
    }

    /**
     * True when this manager is currently bound to this exact rail and page.
     * The screensaver's pages ask before rebinding on a page change: a swipe
     * back to an already-bound widget page must not rebuild its host views.
     */
    fun isBoundTo(rail: ViewGroup, page: Int): Boolean =
        isStarted && !editingSurface && widgetRail === rail && pageNum == page

    /** Start binding all widgets. Must be called after init(). */
    fun start() {
        if (!isEnabled || isStarted) return
        isStarted = true
        appWidgetHost.startListening()
        bindAllWidgets()
    }

    /** Stop and release all widget resources. */
    fun stop() {
        if (!isStarted) return
        isStarted = false
        unbindAllWidgets()
        appWidgetHost.stopListening()
    }

    /** Enable/disable widgets entirely. When disabled, views are hidden. */
    fun setEnabled(enabled: Boolean) {
        Log.d(TAG, "setEnabled: $enabled (was $isEnabled)")
        isEnabled = enabled
        persistEnabled()
        if (enabled) {
            if (isStarted) start()
            showRail()
        } else {
            stop()
            hideRail()
        }
    }

    fun isEnabled(): Boolean = isEnabled

    /** Allocate a new widget ID for a slot. */
    fun allocateWidgetIdForSlot(slotIndex: Int): Int {
        if (slotIndex !in 0 until slotCount) return -1
        return appWidgetHost.allocateAppWidgetId()
    }

    /** Allocate a raw widget id for any slot/page (used by the redesigned settings). */
    fun allocateId(): Int = appWidgetHost.allocateAppWidgetId()

    /** Clean up a widget ID if picker was cancelled. */
    fun cleanupWidgetId(appWidgetId: Int) {
        appWidgetHost.deleteAppWidgetId(appWidgetId)
    }

    /** Set number of slots (1-3). Recreates slot views. */
    fun setSlotCount(count: Int) {
        slotCount = count.coerceIn(1, MAX_SLOTS)
        createSlotViews()
        persistSlotCount()
        if (isStarted) {
            unbindAllWidgets()
            bindAllWidgets()
        }
    }

    /** Call after per-slot size preferences change to rebuild views. */
    fun notifySlotSizeChanged() {
        createSlotViews()
        if (isStarted) {
            unbindAllWidgets()
            bindAllWidgets()
        }
    }

    /** Launch widget picker for a specific slot. */
    fun pickWidgetForSlot(slotIndex: Int, onPicked: (Boolean) -> Unit) {
        if (slotIndex !in 0 until slotCount) {
            onPicked(false)
            return
        }
        val appWidgetId = appWidgetHost.allocateAppWidgetId()
        val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_PICK)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        // Need to start activity from a context that can start activities
        // This will be called from the settings (a Compose screen in an Activity)
        try {
            context.startActivity(intent)
            // The result will come back via onActivityResult in the host activity
            // We'll handle binding there
            onPicked(true)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch widget picker", e)
            appWidgetHost.deleteAppWidgetId(appWidgetId)
            onPicked(false)
        }
    }

    fun bindAppWidget(slotIndex: Int, appWidgetId: Int, resultData: Intent?): Boolean {
        if (slotIndex !in 0 until slotCount) return false

        appWidgetManager.getAppWidgetInfo(appWidgetId)?.let { info ->
            return finalizeWidgetBinding(slotIndex, appWidgetId, info.provider)
        }

        val provider = resultData?.getParcelableExtra<ComponentName>(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER)
        if (provider == null) {
            Log.w(TAG, "bindAppWidget: no provider info and no provider extra for id=$appWidgetId")
            appWidgetHost.deleteAppWidgetId(appWidgetId)
            return false
        }
        if (appWidgetManager.bindAppWidgetIdIfAllowed(appWidgetId, provider)) {
            return finalizeWidgetBinding(slotIndex, appWidgetId, provider)
        }
        return false
    }

    /** Complete widget binding after user grants permission via ACTION_APPWIDGET_BIND. */
    fun finalizeWidgetBinding(slotIndex: Int, appWidgetId: Int, provider: ComponentName?): Boolean {
        if (slotIndex !in 0 until slotCount || provider == null) {
            Log.w(TAG, "finalizeWidgetBinding: invalid slot=$slotIndex or provider=$provider")
            appWidgetHost.deleteAppWidgetId(appWidgetId)
            return false
        }
        try {
            val info = getWidgetProviderInfo(appWidgetId) ?: run {
                Log.w(TAG, "finalizeWidgetBinding: no info for id=$appWidgetId")
                appWidgetHost.deleteAppWidgetId(appWidgetId)
                return false
            }
            val hostView = appWidgetHost.createView(viewContext, appWidgetId, info)
            hostView.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setHostView(slotIndex, hostView)
            persistWidget(slotIndex, provider, appWidgetId)
            Log.d(TAG, "finalizeWidgetBinding: success slot=$slotIndex id=$appWidgetId provider=$provider")
            return true
        } catch (e: Exception) {
            Log.e(TAG, "finalizeWidgetBinding: exception slot=$slotIndex id=$appWidgetId", e)
            appWidgetHost.deleteAppWidgetId(appWidgetId)
            return false
        }
    }

    /** Remove widget from a slot. */
    fun removeWidget(slotIndex: Int) {
        if (slotIndex !in 0 until slotCount) return
        val hostView = hostViews[slotIndex]
        val appWidgetId = hostView?.appWidgetId
        if (appWidgetId != null) {
            appWidgetHost.deleteAppWidgetId(appWidgetId)
        }
        setHostView(slotIndex, null)
        clearPersistedWidget(slotIndex)
    }

    // ------------------------------------------------------------------
    // Private implementation
    // ------------------------------------------------------------------

    private fun createSlotViews() {
        widgetRail?.removeAllViews()

        // The canvas positions slots from persisted normalized rects —
        // no row orientation, no fixed rail height, no weight layout.
        for (i in 0 until slotCount) {
            val slotContainer = WidgetSlotLayout(context)
            // No box of its own — the widget's RemoteViews is the border.
            widgetRail?.addView(slotContainer)
            slotViews[i] = slotContainer
        }
        recomputeSlots()
    }

    private fun bindAllWidgets() {
        for (i in 0 until slotCount) {
            bindPersistedWidget(i)
        }
    }

    private fun unbindAllWidgets() {
        // The views stay referenced by pageHostCache so a page swap can
        // re-parent them instead of re-inflating the widget.
        for (i in 0 until slotCount) {
            setHostView(i, null)
        }
    }

    private fun cacheHostView(slotIndex: Int, appWidgetId: Int, view: AppWidgetHostView) {
        val views = pageHostCache.getOrPut(pageNum) { arrayOfNulls(MAX_SLOTS) }
        if (slotIndex < views.size) views[slotIndex] = view
        val ids = pageIdCache.getOrPut(pageNum) { IntArray(MAX_SLOTS) { -1 } }
        if (slotIndex < ids.size) ids[slotIndex] = appWidgetId
    }

    private fun bindPersistedWidget(slotIndex: Int) {
        val prefs = widgetPrefs()
        val key = bindingKey(slotIndex)
        val flattened = prefs.getString("${key}_provider", null)
        val appWidgetId = prefs.getInt("${key}_id", -1)
        if (flattened != null && appWidgetId != -1) {
            val provider = ComponentName.unflattenFromString(flattened)
            if (provider != null) {
                Log.d(TAG, "bindPersistedWidget slot=$slotIndex id=$appWidgetId provider=$provider")
                try {
                    val info = getWidgetProviderInfo(appWidgetId) ?: run {
                        Log.w(TAG, "bindPersistedWidget: no info for slot=$slotIndex, clearing")
                        clearPersistedWidget(slotIndex)
                        return
                    }
                    val cached = pageHostCache[pageNum]?.getOrNull(slotIndex)
                    if (cached != null && pageIdCache[pageNum]?.getOrNull(slotIndex) == appWidgetId) {
                        Log.d(TAG, "bindPersistedWidget: reuse cached slot=$slotIndex id=$appWidgetId page=$pageNum")
                        setHostView(slotIndex, cached)
                        return
                    }
                    val hostView = appWidgetHost.createView(viewContext, appWidgetId, info)
                    hostView.layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    cacheHostView(slotIndex, appWidgetId, hostView)
                    Log.d(TAG, "bindPersistedWidget: success slot=$slotIndex id=$appWidgetId")
                    setHostView(slotIndex, hostView)
                } catch (e: Exception) {
                    Log.e(TAG, "bindPersistedWidget: exception slot=$slotIndex id=$appWidgetId", e)
                }
            } else {
                Log.w(TAG, "bindPersistedWidget: null provider for slot=$slotIndex, clearing")
                clearPersistedWidget(slotIndex)
            }
        }
    }

    private fun setHostView(slotIndex: Int, hostView: AppWidgetHostView?) {
        val container = slotViews[slotIndex] ?: run {
            Log.w(TAG, "setHostView: no container for slot=$slotIndex")
            return
        }
        container.removeAllViews()
        hostView?.let {
            // The view may still sit in a previous rail's container
            // (dream <-> Edit dock swaps) — detach before re-adding.
            (it.parent as? android.view.ViewGroup)?.removeView(it)
            container.addView(it)
        }
        hostViews[slotIndex] = hostView
        applyScopeAlphas()
        Log.d(TAG, "setHostView slot=$slotIndex view=${hostView != null}")

        // The canvas re-derives every slot's rect from prefs.
        recomputeSlots()

        // Widget size options are pushed from WidgetCanvasLayout.onLayout,
        // once the slot container has its real size — pushing them from here
        // (posted, before layout) told every widget it was the whole page.
        (widgetRail as? WidgetCanvasLayout)?.onSlotBindingChanged(slotIndex)
    }

    /** Push the container's laid-out size to the provider as sizing options. */
    fun pushWidgetOptions(slotIndex: Int) {
        val hostView = hostViews[slotIndex] ?: return
        val container = slotViews[slotIndex] ?: return
        val wPx = container.width
        val hPx = container.height
        if (wPx <= 0 || hPx <= 0) return
        val density = container.resources.displayMetrics.density
        val wDp = (wPx / density).toInt()
        val hDp = (hPx / density).toInt()
        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, wDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, hDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, wDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, hDp)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            hostView.updateAppWidgetSize(options, wDp, hDp, wDp, hDp)
        }
        appWidgetManager.updateAppWidgetOptions(hostView.appWidgetId, options)
        Log.d(TAG, "pushWidgetOptions: slot=$slotIndex ${wDp}x${hDp}dp")
    }

    /** True when a widget is bound to this rail position. */
    fun isSlotBound(slotIndex: Int): Boolean = hostViews.getOrNull(slotIndex) != null

    /** Provider's preferred size in dp (fallback when the provider is gone). */
    private fun naturalSize(slotIndex: Int): Pair<Int, Int> {
        val id = hostViews.getOrNull(slotIndex)?.appWidgetId ?: return 120 to 80
        val info = appWidgetManager.getAppWidgetInfo(id)
        val w = info?.minWidth ?: 0
        val h = info?.minHeight ?: 0
        return (if (w > 0) w else 120) to (if (h > 0) h else 80)
    }

    /**
     * Per-slot scale is gone (R5-4): the S/M/L weight UI was removed and the
     * free canvas is the only sizing now. Stored `slot_scale_*` /
     * `slot_size_*` values from older builds are deliberately ignored so a
     * layout saved while a slot was "small" is no longer rendered shrunk.
     */
    fun slotScale(slotIndex: Int): Float = 1f

    /** Vertical scale — always 1 with the weight UI gone. */
    fun slotScaleY(slotIndex: Int): Float = 1f

    /**
     * Flex layout pass → now delegates to the free-form canvas: every bound
     * slot gets its persisted normalized rect (x, y, w, h fractions) as
     * pixel layout params. Unbound slots collapse (GONE).
     */
    fun recomputeSlots() {
        val canvas = widgetRail
        if (canvas is WidgetCanvasLayout) {
            canvas.applyPositions()
            return
        }
        widgetRail?.requestLayout()
    }

    /**
     * Persisted normalized rect "x,y,w,h" (fractions of the canvas), or
     * null on first use — the canvas auto-places and persists at once.
     */
    fun readSlotRect(slotIndex: Int): FloatArray? {
        val raw = rectPrefs().getString(rectKey(slotIndex), null) ?: return null
        val parts = raw.split(",").mapNotNull { it.toFloatOrNull() }
        if (parts.size != 4) return null
        // R11-1: sanitize on read. A rect written by an older build (or by
        // hand) can still escape the canvas; nothing downstream should ever
        // see an unsanitized value.
        val r = Placement.sanitize(NRect(parts[0], parts[1], parts[2], parts[3]), MIN_N, MIN_N)
        return floatArrayOf(r.x, r.y, r.w, r.h)
    }

    fun persistSlotRect(slotIndex: Int, x: Float, y: Float, w: Float, h: Float) {
        // R11-1: clamping each value into [0,1] on its own is not enough —
        // x = 0.9 with w = 0.9 escapes the canvas, and that is exactly how an
        // overflowing rect got into prefs. Sanitize the rect as a whole.
        val r = Placement.sanitize(NRect(x, y, w, h), MIN_N, MIN_N)
        rectPrefs().edit()
            .putString(
                rectKey(slotIndex),
                "%.4f,%.4f,%.4f,%.4f".format(r.x, r.y, r.w, r.h),
            )
            .apply()
    }

    /**
     * The rail moved a child: rotate the bindings (provider/id/scale) exactly
     * like the view move, then re-derive the layout from the new order.
     */
    private fun <T> rotated(list: List<T>, from: Int, to: Int): List<T> {
        val arr = list.toMutableList()
        if (from !in arr.indices || to !in arr.indices || from == to) return list
        val moved = arr.removeAt(from)
        arr.add(to, moved)
        return arr
    }

    // Legacy scale-commit entry point — superseded by persistSlotRect
    // (the canvas stores normalized rects; settings S/M/L still compose
    // on top through slotScale/slotScaleY).

    /** Whether widgets are allowed in the current orientation. */
    private fun showRail() {
        // The rail is always visible now: per-widget scope decides which
        // widgets render in each orientation (R6-2 / R6-3), so a global
        // toggle can no longer blank the whole page.
        Log.d(
            TAG,
            "showRail: VISIBLE rail=$widgetRail enabled=$isEnabled" +
                if (editingSurface) " (editing surface)" else "",
        )
        widgetRail?.visibility = View.VISIBLE
        for (i in 0 until slotCount) {
            slotViews[i]?.visibility = View.VISIBLE
        }
    }

    private fun hideRail() {
        Log.d(TAG, "hideRail: GONE (enabled=$isEnabled)")
        widgetRail?.visibility = View.GONE
        for (i in 0 until slotCount) {
            slotViews[i]?.visibility = View.GONE
        }
    }

    private fun getWidgetProviderInfo(appWidgetId: Int): AppWidgetProviderInfo? {
        return appWidgetManager.getAppWidgetInfo(appWidgetId)
    }

    private fun loadPersistedState() {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        slotCount = prefs.getInt(PREFS_KEY_SLOT_COUNT, 1).coerceIn(1, MAX_SLOTS)
        isEnabled = prefs.getBoolean(PREFS_KEY_ENABLED, true)
    }

    private fun persistSlotCount() {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(PREFS_KEY_SLOT_COUNT, slotCount).apply()
    }

    private fun persistEnabled() {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(PREFS_KEY_ENABLED, isEnabled).apply()
    }

    private fun persistWidget(slotIndex: Int, provider: ComponentName, appWidgetId: Int) {
        val key = bindingKey(slotIndex)
        widgetPrefs().edit()
            .putString("${key}_provider", provider.flattenToString())
            .putInt("${key}_id", appWidgetId)
            .apply()
    }

    private fun clearPersistedWidget(slotIndex: Int) {
        val key = bindingKey(slotIndex)
        widgetPrefs().edit()
            .remove("${key}_provider")
            .remove("${key}_id")
            .apply()
    }

    private class LoggingHostView(context: Context) : AppWidgetHostView(context) {
        override fun updateAppWidget(remoteViews: android.widget.RemoteViews?) {
            // Compact on purpose: this fires on every widget update (the clock ticks
            // each minute), so the full RemoteViews dump used to bury everything else.
            Log.d(TAG, "updateAppWidget id=$appWidgetId")
            super.updateAppWidget(remoteViews)
        }
    }

    private class LoggingAppWidgetHost(context: Context, hostId: Int) : AppWidgetHost(context, hostId) {
        override fun onCreateView(
            context: Context, appWidgetId: Int, appWidget: AppWidgetProviderInfo?
        ): AppWidgetHostView {
            Log.d(TAG, "onCreateView for id=$appWidgetId provider=${appWidget?.provider}")
            return LoggingHostView(context)
        }
    }
}