package com.mobinshahidi.dock.widget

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
import com.mobinshahidi.dock.R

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

    // State
    var slotCount = 1
        private set
    private var isEnabled = true
    private var isStarted = false
    private var currentIsLandscape = false
    private var editingSurface = false

    /** Which widget page this rail is bound to (1 = the classic page-1 keys). */
    var pageNum: Int = 1
        private set

    private fun widgetPrefs(): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Base binding key for this page, before any orientation suffix. */
    private fun bindingBase(slot: Int): String =
        if (pageNum == 1) "${PREFS_KEY_SLOT_PREFIX}$slot" else "page${pageNum}_slot$slot"

    /**
     * Orientation suffix in effect for this surface: the Edit dock edits the
     * orientation named by the scope, the screensaver uses the orientation the
     * phone is actually in; [LayoutScope.BOTH] shares one layout (null).
     */
    private fun suffix(): String? {
        val scope = LayoutScope.get(PreferenceManager.getDefaultSharedPreferences(context))
        if (scope == LayoutScope.BOTH) return null
        val landscape = if (editingSurface) scope == LayoutScope.LANDSCAPE else currentIsLandscape
        return if (landscape) "_l" else "_p"
    }

    /** Binding key this surface reads and writes right now. */
    private fun bindingKey(slot: Int): String = bindingBase(slot) + (suffix() ?: "")

    /** Rect key base for this page; page 1 keeps living in the default prefs. */
    private fun rectBase(slot: Int): String =
        if (pageNum == 1) "slot_rect_${slot + 1}" else "page${pageNum}_slot_rect_${slot + 1}"

    private fun rectPrefs(): SharedPreferences =
        if (pageNum == 1) PreferenceManager.getDefaultSharedPreferences(context) else widgetPrefs()

    private fun rectKey(slot: Int): String = rectBase(slot) + (suffix() ?: "")

    /**
     * First use of a split scope copies the shared layout into the per
     * orientation keys, so choosing Portrait/Landscape never makes a widget or
     * a rectangle vanish. Idempotent: it only fills keys that do not exist.
     */
    private fun seedSplitKeys() {
        val s = suffix() ?: return
        val rp = rectPrefs()
        for (i in 0 until slotCount) {
            val base = rectBase(i)
            val shared = rp.getString(base, null) ?: continue
            if (rp.getString(base + s, null) == null) {
                rp.edit().putString(base + s, shared).apply()
            }
        }
        val wp = widgetPrefs()
        for (i in 0 until slotCount) {
            val base = bindingBase(i)
            val provider = wp.getString("${base}_provider", null) ?: continue
            if (wp.getString("${base}${s}_provider", null) == null) {
                wp.edit()
                    .putString("${base}${s}_provider", provider)
                    .putInt("${base}${s}_id", wp.getInt("${base}_id", -1))
                    .apply()
            }
        }
        Log.d(TAG, "seedSplitKeys: page=$pageNum suffix=$s done")
    }

    /**
     * "Apply to both" (R5-3): copy the layout currently being edited (the
     * scope's orientation) into the shared keys and into the other
     * orientation's keys, so both orientations end up identical.
     */
    fun applyToBoth() {
        val s = suffix() ?: return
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

        val wp = widgetPrefs()
        val we = wp.edit()
        for (i in 0 until slotCount) {
            val base = bindingBase(i)
            val provider = wp.getString("${base}${s}_provider", null)
            val id = wp.getInt("${base}${s}_id", -1)
            if (provider == null || id == -1) {
                we.remove("${base}_provider").remove("${base}_id")
                    .remove("${base}${other}_provider").remove("${base}${other}_id")
            } else {
                we.putString("${base}_provider", provider).putInt("${base}_id", id)
                    .putString("${base}${other}_provider", provider).putInt("${base}${other}_id", id)
            }
        }
        we.apply()
        Log.d(TAG, "applyToBoth: page=$pageNum from suffix=$s")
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
        this.widgetRail = widgetRail
        this.editingSurface = editingSurface
        this.viewContext = widgetRail.context.applicationContext
        this.currentIsLandscape = isLandscape
        this.pageNum = pageNum
        loadPersistedState()
        seedSplitKeys()
        createSlotViews()
        // Re-parent already-bound host views into the new slot containers —
        // the rail instance may have changed (screensaver ↔ Edit dock).
        for (i in 0 until slotCount) {
            hostViews.getOrNull(i)?.let { setHostView(i, it) }
        }
        // The rail starts GONE in XML; if setEnabled() ran while the rail
        // was still null, apply the desired visibility now that it exists.
        if (isEnabled) showRail() else hideRail()
    }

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
        for (i in 0 until slotCount) {
            setHostView(i, null)
        }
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
                    val hostView = appWidgetHost.createView(viewContext, appWidgetId, info)
                    hostView.layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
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
        Log.d(TAG, "setHostView slot=$slotIndex view=${hostView != null}")

        // The canvas re-derives every slot's rect from prefs.
        recomputeSlots()

        // Set app widget sizing after layout — providers use OPTION_APPWIDGET_MIN/MAX_WIDTH/HEIGHT
        // to decide which RemoteViews layout to render. Without real dimensions many render 0x0.
        if (hostView != null) pushWidgetOptions(slotIndex)
    }

    /** Push the container's laid-out size to the provider as sizing options. */
    private fun pushWidgetOptions(slotIndex: Int) {
        val hostView = hostViews[slotIndex] ?: return
        val container = slotViews[slotIndex] ?: return
        container.post {
            val wPx = container.width
            val hPx = container.height
            if (wPx > 0 && hPx > 0) {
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
        }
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
        return floatArrayOf(parts[0], parts[1], parts[2], parts[3])
    }

    fun persistSlotRect(slotIndex: Int, x: Float, y: Float, w: Float, h: Float) {
        rectPrefs().edit()
            .putString(
                rectKey(slotIndex),
                "%.4f,%.4f,%.4f,%.4f".format(
                    x.coerceIn(0f, 1f),
                    y.coerceIn(0f, 1f),
                    w.coerceIn(0.05f, 1f),
                    h.coerceIn(0.05f, 1f),
                ),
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
    private fun isOrientationAllowed(): Boolean {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val key = if (currentIsLandscape) "widget_show_landscape" else "widget_show_portrait"
        val allowed = prefs.getBoolean(key, true)
        Log.d(TAG, "isOrientationAllowed: key=$key value=$allowed landscape=$currentIsLandscape")
        return allowed
    }

    private fun showRail() {
        if (!editingSurface && !isOrientationAllowed()) {
            Log.d(TAG, "showRail: GONE (orientation not allowed)")
            widgetRail?.visibility = View.GONE
            return
        }
        Log.d(
            TAG,
            "showRail: VISIBLE rail=$widgetRail enabled=$isEnabled" +
                if (editingSurface) " (editing surface, orientation gate skipped)" else "",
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