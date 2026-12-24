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
import androidx.annotation.VisibleForTesting
import androidx.preference.PreferenceManager
import com.dock.R
import java.util.Locale

/**
 * WidgetHostManager — manages AppWidgetHost with 1–4 slots.
 *
 * Responsibilities:
 * - Create and manage AppWidgetHost + AppWidgetHostView instances
 * - Launch widget picker (ACTION_APPWIDGET_PICK)
 * - Add/remove/reorder slots per user config (1-4 slots)
 * - Style each slot: rounded corners, @color/bg_surface background, no shadows
 * - When widgets_enabled=false: hide rail and slot containers
 * - Release widget host on dream stop to avoid leaks
 *
 * Every rail view (each screensaver page and the Edit dock canvas) gets its own
 * [Binding]: slot containers and host views live with the rail for as long as
 * the rail is alive. Swapping pages therefore never detaches a widget view.
 * That matters because a collection widget (the Users widget reads its list
 * through a RemoteViewsService) re-queries its adapter whenever its view is
 * detached and re-attached, which is the flicker you saw going page 1 -> page 2
 * -> page 1.
 */
class WidgetHostManager private constructor(
    private val context: Context
) {

    companion object {
        private const val TAG = "WidgetHostManager"
        private const val HOST_ID = 0xD0CC // "Dock"
        private const val MAX_SLOTS = 4
        private const val PREFS_NAME = "dock_widget_prefs"
        private const val PREFS_KEY_SLOT_COUNT = "widget_slot_count"
        private const val PREFS_KEY_SLOT_PREFIX = "widget_slot_"

        /**
         * Smallest accepted rect, as a fraction of the canvas — the stored
         * form of the layout's 60dp minimum (R11-1).
         */
        private const val MIN_N = 0.02f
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

    /** One rail's slot containers and host views. */
    private class Binding(
        val rail: ViewGroup,
        val pageNum: Int,
        var isLandscape: Boolean,
    ) {
        val slotViews = arrayOfNulls<FrameLayout>(MAX_SLOTS)
        val hostViews = arrayOfNulls<AppWidgetHostView>(MAX_SLOTS)
    }

    // AppWidgetHost
    private val appWidgetHost = LoggingAppWidgetHost(context, HOST_ID)
    private val appWidgetManager: AppWidgetManager = AppWidgetManager.getInstance(context)

    private val bindings = java.util.IdentityHashMap<ViewGroup, Binding>()

    /** The binding the no-rail API (edit flows) operates on. */
    private var binding: Binding? = null

    // State
    var slotCount = 1
        private set
    private var isEnabled = true
    private var isStarted = false
    private var editingSurface = false

    /**
     * Which orientation the Edit dock is designing (R6-1). Set from the
     * orientation the editor passes to [init]; the screensaver ignores it and
     * always uses the phone's real orientation.
     */
    private var editorIsLandscape = true

    /** Which widget page the no-rail API is bound to (1 = the classic page-1 keys). */
    var pageNum: Int = 1
        private set

    private fun bindingOf(rail: View?): Binding? = rail?.let { bindings[it] }

    /**
     * True once [init] or [bindPage] has bound this rail. Before that there is
     * no binding, so the orientation suffix, the page number and the slot count
     * are all unknown — the canvas must not read or write rects for it yet.
     */
    fun isRailBound(rail: ViewGroup): Boolean = bindings.containsKey(rail)

    /**
     * Orientation this rail's layout belongs to: the dream binds the phone's
     * real orientation, Edit dock binds the orientation its switch is on.
     * Null while unbound.
     */
    fun railIsLandscape(rail: ViewGroup): Boolean? = bindingOf(rail)?.isLandscape

    private fun widgetPrefs(): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Base binding key for a page, before any orientation suffix. */
    private fun bindingBase(page: Int, slot: Int): String =
        if (page == 1) "${PREFS_KEY_SLOT_PREFIX}$slot" else "page${page}_slot$slot"

    private fun bindingKey(page: Int, slot: Int): String = bindingBase(page, slot)

    /** Rect key base for a page; page 1 keeps living in the default prefs. */
    private fun rectBase(page: Int, slot: Int): String =
        if (page == 1) "slot_rect_${slot + 1}" else "page${page}_slot_rect_${slot + 1}"

    private fun rectPrefs(page: Int): SharedPreferences =
        if (page == 1) PreferenceManager.getDefaultSharedPreferences(context) else widgetPrefs()

    /**
     * Orientation suffix for a binding. The Edit dock edits the orientation
     * its switch is on; the screensaver must use the orientation the phone is
     * actually in — using the editor's choice here would make a portrait
     * screensaver render the landscape layout. Layout sets are always per
     * orientation, seeded from the shared keys so an existing layout keeps
     * working untouched.
     */
    private fun suffixOf(b: Binding?): String {
        val landscape = when {
            b != null -> b.isLandscape
            editingSurface -> editorIsLandscape
            else -> false
        }
        return if (landscape) "_l" else "_p"
    }

    private fun rectKeyOf(b: Binding?, slot: Int): String {
        val page = b?.pageNum ?: pageNum
        return rectBase(page, slot) + suffixOf(b)
    }

    /** Which orientation the Edit dock is designing (R6-1). */
    fun setEditorOrientation(isLandscape: Boolean) {
        editorIsLandscape = isLandscape
    }

    /**
     * First use of an orientation layout copies the shared rectangles into
     * the per-orientation keys, so an existing layout keeps working and
     * nothing ever vanishes when you start designing one orientation.
     * Idempotent: it only fills keys that do not exist yet.
     */
    private fun seedSplitKeys(b: Binding?) {
        val page = b?.pageNum ?: pageNum
        val s = suffixOf(b)
        val rp = rectPrefs(page)
        for (i in 0 until slotCount) {
            val base = rectBase(page, i)
            val shared = rp.getString(base, null) ?: continue
            if (rp.getString(base + s, null) == null) {
                rp.edit().putString(base + s, shared).apply()
            }
        }
        Log.d(TAG, "seedOrientationRects: page=$page suffix=$s done")
    }

    /**
     * "Apply to both" (R5-3): copy the layout currently being edited into the
     * shared keys and into the other orientation's keys, so both orientations
     * end up identical. Widget bindings are shared already, so only the
     * rectangles move.
     */
    fun applyToBoth() {
        val page = binding?.pageNum ?: pageNum
        val s = suffixOf(binding)
        val other = if (s == "_l") "_p" else "_l"
        val rp = rectPrefs(page)
        val re = rp.edit()
        for (i in 0 until slotCount) {
            val base = rectBase(page, i)
            val cur = rp.getString(base + s, null)
            if (cur == null) {
                re.remove(base).remove(base + other)
            } else {
                re.putString(base, cur).putString(base + other, cur)
            }
        }
        re.apply()
        Log.d(TAG, "applyToBoth: page=$page from suffix=$s")
    }

    // ------------------------------------------------------------------
    // Per-widget orientation scope (R6-2): Both / Portrait / Landscape on
    // the widget itself, replacing the page-level show-in-portrait/
    // show-in-landscape switches (R6-3).
    // ------------------------------------------------------------------

    private fun scopeKey(page: Int, slot: Int): String =
        if (page == 1) "slot_scope_$slot" else "page${page}_slot_scope_$slot"

    private fun scopeOf(page: Int, slot: Int): String =
        widgetPrefs().getString(scopeKey(page, slot), "both") ?: "both"

    /** "both" (default) / "p" / "l" for the current binding's page. */
    fun widgetScope(slot: Int): String = scopeOf(binding?.pageNum ?: pageNum, slot)

    fun setWidgetScope(slot: Int, scope: String) {
        val page = binding?.pageNum ?: pageNum
        widgetPrefs().edit().putString(scopeKey(page, slot), scope).apply()
        binding?.let { applyScopeAlphas(it) }
        // The canvas hides out-of-scope widgets (and gives their room back),
        // so re-derive the layout as soon as the scope changes.
        recomputeSlots(binding)
    }

    private fun scopeAllows(page: Int, slot: Int, isLandscape: Boolean): Boolean =
        when (scopeOf(page, slot)) {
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
    fun slotAllowedHere(slot: Int): Boolean {
        val b = binding
        val page = b?.pageNum ?: pageNum
        val land = b?.isLandscape ?: (if (editingSurface) editorIsLandscape else false)
        return scopeAllows(page, slot, land)
    }

    /** [slotAllowedHere] for one specific rail (the screensaver's canvases). */
    fun slotAllowedFor(rail: ViewGroup, slot: Int): Boolean {
        val b = bindingOf(rail) ?: return true
        return scopeAllows(b.pageNum, slot, b.isLandscape)
    }

    private fun applyScopeAlphas(b: Binding) {
        for (i in 0 until slotCount) {
            val view = b.hostViews[i] ?: continue
            view.alpha = if (scopeAllows(b.pageNum, i, b.isLandscape)) 1f else 0f
        }
    }

    /**
     * True when [pageNum] has at least one widget whose scope allows this
     * orientation — the screensaver uses it to decide whether the page would
     * render anything at all (so it never opens on a blank page).
     */
    fun pageHasWidget(context: Context, pageNum: Int, isLandscape: Boolean): Boolean {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        for (i in 0 until MAX_SLOTS) {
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
        this.editingSurface = editingSurface
        this.viewContext = widgetRail.context.applicationContext
        if (editingSurface) editorIsLandscape = isLandscape
        this.pageNum = pageNum
        loadPersistedState()

        val existing = bindings[widgetRail]
        val b = if (existing != null && existing.pageNum == pageNum) {
            existing.also { it.isLandscape = isLandscape }
        } else {
            Binding(widgetRail, pageNum, isLandscape).also { bindings[widgetRail] = it }
        }
        binding = b
        seedSplitKeys(b)
        if (b.slotViews.none { it != null }) createSlotViews(b)
        recomputeSlots(b)
        applyScopeAlphas(b)
        // The rail starts GONE in XML; apply the desired visibility now that
        // it is bound.
        if (isEnabled) showRail(b) else hideRail(b)
    }

    /**
     * Screensaver pages call this: bind this page's rail without touching the
     * other pages' views. The binding (containers + host views) stays alive
     * for the whole dream, so switching pages is just [showPage].
     */
    fun bindPage(widgetRail: ViewGroup, isLandscape: Boolean, pageNum: Int) {
        this.editingSurface = false
        this.viewContext = widgetRail.context.applicationContext
        this.pageNum = pageNum
        loadPersistedState()

        val b = bindings[widgetRail] ?: Binding(widgetRail, pageNum, isLandscape).also {
            bindings[widgetRail] = it
        }
        b.isLandscape = isLandscape
        binding = b
        seedSplitKeys(b)
        if (b.slotViews.none { it != null }) createSlotViews(b)
        if (!isStarted && isEnabled) {
            isStarted = true
            appWidgetHost.startListening()
        }
        if (isEnabled) {
            bindAllWidgets(b)
            showRail(b)
        } else {
            hideRail(b)
        }
        recomputeSlots(b)
    }

    /**
     * Make [rail] the page the no-rail API talks about (a screensaver page
     * became visible). Nothing is detached or re-bound: each page keeps its
     * own views.
     */
    fun showPage(rail: ViewGroup) {
        val b = bindings[rail] ?: return
        binding = b
        pageNum = b.pageNum
        applyScopeAlphas(b)
        recomputeSlots(b)
    }

    /** Start binding widgets for the current rail. Must be called after init(). */
    fun start() {
        if (!isEnabled || isStarted) return
        isStarted = true
        appWidgetHost.startListening()
        binding?.let { bindAllWidgets(it) }
    }

    /** Stop and release every page's widget views. */
    fun stop() {
        isStarted = false
        for (b in bindings.values.toList()) {
            for (i in 0 until slotCount) setHostView(b, i, null)
            // The binding is about to be forgotten: take its slot containers
            // off the rail too, or they pile up as dead children and steal the
            // canvas's slotChild() indexing from the next binding.
            for (i in 0 until MAX_SLOTS) {
                b.slotViews[i]?.let { (it.parent as? ViewGroup)?.removeView(it) }
                b.slotViews[i] = null
            }
        }
        bindings.clear()
        binding = null
        appWidgetHost.stopListening()
    }

    /** Enable/disable widgets entirely. When disabled, views are hidden. */
    fun setEnabled(enabled: Boolean) {
        Log.d(TAG, "setEnabled: $enabled (was $isEnabled)")
        isEnabled = enabled
        persistEnabled()
        if (enabled) {
            if (!isStarted) {
                isStarted = true
                appWidgetHost.startListening()
            }
            for (b in bindings.values) {
                bindAllWidgets(b)
                showRail(b)
            }
        } else {
            isStarted = false
            for (b in bindings.values) {
                for (i in 0 until slotCount) setHostView(b, i, null)
                hideRail(b)
            }
            appWidgetHost.stopListening()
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
        persistSlotCount()
        val b = binding ?: return
        createSlotViews(b)
        if (isStarted) bindAllWidgets(b)
    }

    /** Call after per-slot size preferences change to rebuild views. */
    fun notifySlotSizeChanged() {
        val b = binding ?: return
        createSlotViews(b)
        if (isStarted) bindAllWidgets(b)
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
            val b = binding
            if (b != null) { setHostView(b, slotIndex, hostView) } else { Log.w(TAG, "finalizeWidgetBinding: no binding") }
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
        val b = binding ?: return
        if (slotIndex !in 0 until slotCount) return
        val hostView = b.hostViews[slotIndex]
        val appWidgetId = hostView?.appWidgetId
        if (appWidgetId != null) {
            appWidgetHost.deleteAppWidgetId(appWidgetId)
        }
        setHostView(b, slotIndex, null)
        clearPersistedWidget(b.pageNum, slotIndex)
    }

    // ------------------------------------------------------------------
    // Private implementation
    // ------------------------------------------------------------------

    private fun createSlotViews(b: Binding) {
        // Drop only our own slot containers. The Main page's canvas also
        // carries the clock/date/battery item views as children, and the old
        // removeAllViews() deleted them with the slots — the page came back
        // clock-less after any rebind.
        for (i in 0 until MAX_SLOTS) {
            b.slotViews[i]?.let { b.rail.removeView(it) }
            b.slotViews[i] = null
        }
        // stop() clears the binding map WITHOUT removing its slot containers
        // from the rail, so a later init() created a second set: the old,
        // empty containers stayed first in child order (the canvas positions
        // those, they are GONE/empty) while the new ones holding the hosted
        // widgets were never positioned and covered the whole page — the
        // editor looked blank/full-screen and nothing could be selected.
        // Sweep every stray container that is not tracked as a static item.
        val strays = ArrayList<View>()
        for (i in 0 until b.rail.childCount) {
            val c = b.rail.getChildAt(i)
            if (c is WidgetSlotLayout) strays += c
        }
        for (c in strays) b.rail.removeView(c)

        // The canvas positions slots from persisted normalized rects —
        // no row orientation, no fixed rail height, no weight layout.
        for (i in 0 until slotCount) {
            val slotContainer = WidgetSlotLayout(context)
            // No box of its own — the widget's RemoteViews is the border.
            b.rail.addView(slotContainer)
            b.slotViews[i] = slotContainer
        }
        recomputeSlots(b)
    }

    private fun bindAllWidgets(b: Binding) {
        for (i in 0 until slotCount) {
            bindPersistedWidget(b, i)
        }
    }

    private fun bindPersistedWidget(b: Binding, slotIndex: Int) {
        val prefs = widgetPrefs()
        val key = bindingKey(b.pageNum, slotIndex)
        val flattened = prefs.getString("${key}_provider", null)
        val appWidgetId = prefs.getInt("${key}_id", -1)
        if (flattened != null && appWidgetId != -1) {
            val provider = ComponentName.unflattenFromString(flattened)
            if (provider != null) {
                Log.d(TAG, "bindPersistedWidget page=${b.pageNum} slot=$slotIndex id=$appWidgetId provider=$provider")
                try {
                    val info = getWidgetProviderInfo(appWidgetId) ?: run {
                        Log.w(TAG, "bindPersistedWidget: no info for slot=$slotIndex, clearing")
                        clearPersistedWidget(b.pageNum, slotIndex)
                        return
                    }
                    val existing = b.hostViews.getOrNull(slotIndex)
                    if (existing != null && existing.appWidgetId == appWidgetId) {
                        // Already bound in this rail: keep the live view, only
                        // make sure it sits in the current slot container.
                        setHostView(b, slotIndex, existing)
                        return
                    }
                    val hostView = appWidgetHost.createView(viewContext, appWidgetId, info)
                    hostView.layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    Log.d(TAG, "bindPersistedWidget: success page=${b.pageNum} slot=$slotIndex id=$appWidgetId")
                    setHostView(b, slotIndex, hostView)
                } catch (e: Exception) {
                    Log.e(TAG, "bindPersistedWidget: exception slot=$slotIndex id=$appWidgetId", e)
                }
            } else {
                Log.w(TAG, "bindPersistedWidget: null provider for slot=$slotIndex, clearing")
                clearPersistedWidget(b.pageNum, slotIndex)
            }
        }
    }

    private fun setHostView(b: Binding, slotIndex: Int, hostView: AppWidgetHostView?) {
        val container = b.slotViews[slotIndex] ?: run {
            Log.w(TAG, "setHostView: no container for slot=$slotIndex")
            return
        }
        container.removeAllViews()
        hostView?.let {
            // The view may still sit in another container (e.g. the View
            // recreated its slot containers) — detach before re-adding.
            (it.parent as? ViewGroup)?.removeView(it)
            container.addView(it)
        }
        b.hostViews[slotIndex] = hostView
        applyScopeAlphas(b)
        Log.d(TAG, "setHostView page=${b.pageNum} slot=$slotIndex view=${hostView != null}")

        // The canvas re-derives every slot's rect from prefs.
        recomputeSlots(b)

        // Widget size options are pushed from WidgetCanvasLayout.onLayout,
        // once the slot container has its real size — pushing them from here
        // (posted, before layout) told every widget it was the whole page.
        (b.rail as? WidgetCanvasLayout)?.onSlotBindingChanged(slotIndex)
    }

    /** Push the container's laid-out size to the provider as sizing options. */
    fun pushWidgetOptions(slotIndex: Int) = pushWidgetOptions(binding, slotIndex)

    /** [pushWidgetOptions] for one rail (the screensaver's canvases). */
    fun pushWidgetOptionsFor(rail: ViewGroup, slotIndex: Int) =
        pushWidgetOptions(bindingOf(rail), slotIndex)

    private fun pushWidgetOptions(b: Binding?, slotIndex: Int) {
        val bal = b ?: return
        val hostView = bal.hostViews.getOrNull(slotIndex) ?: return
        val container = bal.slotViews.getOrNull(slotIndex) ?: return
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
        Log.d(TAG, "pushWidgetOptions: page=${bal.pageNum} slot=$slotIndex ${wDp}x${hDp}dp")
    }

    /** True when a widget is bound to this rail position (current binding). */
    fun isSlotBound(slotIndex: Int): Boolean = binding?.hostViews?.getOrNull(slotIndex) != null

    /** [isSlotBound] for one rail (the screensaver's canvases). */
    fun isSlotBoundFor(rail: ViewGroup, slotIndex: Int): Boolean =
        bindingOf(rail)?.hostViews?.getOrNull(slotIndex) != null

    /** Provider's preferred size in dp (fallback when the provider is gone). */
    private fun naturalSize(b: Binding?, slotIndex: Int): Pair<Int, Int> {
        val id = b?.hostViews?.getOrNull(slotIndex)?.appWidgetId ?: return 120 to 80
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
    fun recomputeSlots() = recomputeSlots(binding)

    private fun recomputeSlots(b: Binding?) {
        val bal = b ?: return
        (bal.rail as? WidgetCanvasLayout)?.applyPositions() ?: bal.rail.requestLayout()
    }

    /**
     * Persisted normalized rect "x,y,w,h" (fractions of the canvas), or
     * null on first use — the canvas auto-places and persists at once.
     */
    fun readSlotRect(slotIndex: Int): FloatArray? = readSlotRect(binding, slotIndex)

    /** [readSlotRect] for one rail (the screensaver's canvases). */
    fun readSlotRectFor(rail: ViewGroup, slotIndex: Int): FloatArray? =
        readSlotRect(bindingOf(rail), slotIndex)

    private fun readSlotRect(b: Binding?, slotIndex: Int): FloatArray? {
        val page = b?.pageNum ?: pageNum
        val raw = rectPrefs(page).getString(rectKeyOf(b, slotIndex), null) ?: return null
        val parts = raw.split(",").mapNotNull { it.toFloatOrNull() }
        if (parts.size != 4) return null
        // R11-1: sanitize on read. A rect written by an older build (or by
        // hand) can still escape the canvas; nothing downstream should ever
        // see an unsanitized value.
        val r = Placement.sanitize(NRect(parts[0], parts[1], parts[2], parts[3]), MIN_N, MIN_N)
        return floatArrayOf(r.x, r.y, r.w, r.h)
    }

    fun persistSlotRect(slotIndex: Int, x: Float, y: Float, w: Float, h: Float) =
        persistSlotRect(binding, slotIndex, x, y, w, h)

    /** [persistSlotRect] for one rail (the screensaver's canvases). */
    fun persistSlotRectFor(rail: ViewGroup, slotIndex: Int, x: Float, y: Float, w: Float, h: Float) =
        persistSlotRect(bindingOf(rail), slotIndex, x, y, w, h)

    private fun persistSlotRect(b: Binding?, slotIndex: Int, x: Float, y: Float, w: Float, h: Float) {
        // R11-1: clamping each value into [0,1] on its own is not enough —
        // x = 0.9 with w = 0.9 escapes the canvas, and that is exactly how an
        // overflowing rect got into prefs. Sanitize the rect as a whole.
        val r = Placement.sanitize(NRect(x, y, w, h), MIN_N, MIN_N)
        val page = b?.pageNum ?: pageNum
        rectPrefs(page).edit()
            .putString(
                rectKeyOf(b, slotIndex),
                "%.4f,%.4f,%.4f,%.4f".format(r.x, r.y, r.w, r.h),
            )
            .apply()
    }

    // ------------------------------------------------------------------
    // Static item rects (the Main page's clock / date / battery)
    // ------------------------------------------------------------------

    /**
     * Rect key for a static item: the item's own base plus the orientation
     * suffix, exactly like `slot_rect_*`. Item rects always live in the
     * default prefs — the Main page IS page 1.
     */
    private fun itemKeyOf(b: Binding?, key: String): String = key + suffixOf(b)

    private fun itemPrefs(): SharedPreferences =
        PreferenceManager.getDefaultSharedPreferences(context)

    /** [readSlotRect] for a static item of one rail. */
    fun readItemRectFor(rail: ViewGroup, key: String): FloatArray? =
        readItemRect(bindingOf(rail), key)

    private fun readItemRect(b: Binding?, key: String): FloatArray? {
        val raw = itemPrefs().getString(itemKeyOf(b, key), null) ?: return null
        val parts = raw.split(",").mapNotNull { it.toFloatOrNull() }
        if (parts.size != 4) return null
        val r = Placement.sanitize(NRect(parts[0], parts[1], parts[2], parts[3]), MIN_N, MIN_N)
        return floatArrayOf(r.x, r.y, r.w, r.h)
    }

    /** [persistSlotRect] for a static item of one rail. */
    fun persistItemRectFor(
        rail: ViewGroup, key: String,
        x: Float, y: Float, w: Float, h: Float,
    ) = persistItemRect(bindingOf(rail), key, x, y, w, h)

    private fun persistItemRect(
        b: Binding?, key: String,
        x: Float, y: Float, w: Float, h: Float,
    ) {
        val r = Placement.sanitize(NRect(x, y, w, h), MIN_N, MIN_N)
        // Locale.ROOT: this string is read back with toFloatOrNull, and the
        // device locale is Persian — default-locale formatting can emit
        // digits the parser rejects, which silently resets the layout.
        itemPrefs().edit()
            .putString(
                itemKeyOf(b, key),
                "%.4f,%.4f,%.4f,%.4f".format(Locale.ROOT, r.x, r.y, r.w, r.h),
            )
            .apply()
    }

    /** Whether widgets are allowed in the current orientation. */
    private fun showRail(b: Binding) {
        // The rail is always visible: per-widget scope decides which widgets
        // render in each orientation (R6-2 / R6-3), so a global toggle can
        // no longer blank the whole page.
        Log.d(
            TAG,
            "showRail: VISIBLE page=${b.pageNum} rail=${b.rail} enabled=$isEnabled" +
                if (editingSurface) " (editing surface)" else "",
        )
        b.rail.visibility = View.VISIBLE
        // Only BOUND slots go visible: an unbound container left VISIBLE has
        // never been positioned (applyPositions skips GONE children), so it
        // keeps MATCH_PARENT bounds and its empty view swallows every tap on
        // the canvas (slotAt returns it, nothing is selectable).
        for (i in 0 until slotCount) {
            val bound = b.hostViews.getOrNull(i) != null
            b.slotViews[i]?.visibility = if (bound) View.VISIBLE else View.GONE
        }
    }

    private fun hideRail(b: Binding) {
        // The Main page's canvas IS the page: the clock, date and battery
        // are its children, so hiding the rail would blank the whole
        // screensaver whenever widgets are switched off. Only the slots go.
        val keepRail = (b.rail as? WidgetCanvasLayout)?.holdsStaticItems == true
        Log.d(
            TAG,
            "hideRail: page=${b.pageNum} (enabled=$isEnabled) " +
                if (keepRail) "slots GONE, rail kept (static items)" else "rail GONE",
        )
        b.rail.visibility = if (keepRail) View.VISIBLE else View.GONE
        for (i in 0 until slotCount) {
            b.slotViews[i]?.visibility = View.GONE
        }
    }

    private fun getWidgetProviderInfo(appWidgetId: Int): AppWidgetProviderInfo? {
        return appWidgetManager.getAppWidgetInfo(appWidgetId)
    }

    private fun loadPersistedState() {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        // The rail is always the full 4 slots: the redesign has no slot-count
        // UI any more, an unbound slot renders GONE, and one stored count used
        // to leave this binding at 3 while the settings promised 4.
        slotCount = MAX_SLOTS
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
        val page = binding?.pageNum ?: pageNum
        val key = bindingKey(page, slotIndex)
        widgetPrefs().edit()
            .putString("${key}_provider", provider.flattenToString())
            .putInt("${key}_id", appWidgetId)
            .apply()
    }

    private fun clearPersistedWidget(page: Int, slotIndex: Int) {
        val key = bindingKey(page, slotIndex)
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
