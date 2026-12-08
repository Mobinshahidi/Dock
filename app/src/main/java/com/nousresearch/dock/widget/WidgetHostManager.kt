package com.nousresearch.dock.widget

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
import com.nousresearch.dock.R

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
    private var slotCount = 1
    private var isEnabled = true
    private var isStarted = false
    private var currentIsLandscape = false

    // Themed context for RemoteViews inflation (set by init)
    private var viewContext: Context = context

    /** Initialize with the widget rail container and the current orientation. */
    fun init(widgetRail: ViewGroup, isLandscape: Boolean) {
        this.widgetRail = widgetRail
        this.viewContext = widgetRail.context.applicationContext
        this.currentIsLandscape = isLandscape
        loadPersistedState()
        createSlotViews()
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
        val density = context.resources.displayMetrics.density
        val spacingPx = (12 * density).toInt()

        // The rail is always a horizontal flex row (landscape uses the
        // full-width centered layout variant).
        (widgetRail as? LinearLayout)?.let {
            it.orientation = LinearLayout.HORIZONTAL
        }

        // Give the portrait rail a configurable height
        if (!currentIsLandscape) {
            val prefs = PreferenceManager.getDefaultSharedPreferences(context)
            val sizePref = prefs.getString("widget_rail_height", "medium") ?: "medium"
            val baseHeight = when (sizePref) {
                "small" -> 80
                "large" -> 180
                else -> 120
            }
            val railHeightDp = baseHeight + (slotCount - 1) * 40
            widgetRail?.layoutParams?.height = (railHeightDp * density).toInt()
        }

        for (i in 0 until slotCount) {
            val lp = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1f
            )
            if (i < slotCount - 1) {
                lp.marginEnd = spacingPx
            }
            val slotContainer = WidgetSlotLayout(context).apply {
                layoutParams = lp
                // No box of its own — the widget's RemoteViews is the border.
            }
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
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val flattened = prefs.getString("${PREFS_KEY_SLOT_PREFIX}${slotIndex}_provider", null)
        val appWidgetId = prefs.getInt("${PREFS_KEY_SLOT_PREFIX}${slotIndex}_id", -1)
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
        hostView?.let { container.addView(it) }
        hostViews[slotIndex] = hostView
        Log.d(TAG, "setHostView slot=$slotIndex view=${hostView != null}")

        // Flex: cell size follows the bound widget's natural size × scale;
        // unbound slots collapse out of the flow.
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

    /** Continuous per-slot scale (settings S/M/L maps to0.7/1.0/1.3). */
    fun slotScale(slotIndex: Int): Float {
        val def = PreferenceManager.getDefaultSharedPreferences(context)
        def.getFloat("slot_scale_${slotIndex + 1}", -1f).let { if (it > 0f) return it }
        return when (def.getString("slot_size_${slotIndex + 1}", null)) {
            "small" -> 0.7f
            "large" -> 1.3f
            else -> 1f
        }
    }

    /** Vertical scale — falls back to the x scale (S/M/L sets both). */
    fun slotScaleY(slotIndex: Int): Float {
        val def = PreferenceManager.getDefaultSharedPreferences(context)
        def.getFloat("slot_scale_y_${slotIndex + 1}", -1f).let { if (it > 0f) return it }
        return slotScale(slotIndex)
    }

    /**
     * Flex layout pass, launcher-style: every bound slot gets its natural
     * size × user scale as a FIXED box (no stretching), the group is
     * centered by the rail's gravity, and the row shrinks proportionally
     * only when it would overflow. Unbound slots collapse (GONE).
     */
    fun recomputeSlots() {
        val rail = widgetRail ?: return
        val density = context.resources.displayMetrics.density
        val gapPx = (12 * density).toInt()
        val railH = rail.layoutParams?.height ?: 0
        val innerH = when {
            rail.height > 0 -> rail.height - rail.paddingTop - rail.paddingBottom
            railH > 0 -> railH - rail.paddingTop - rail.paddingBottom
            else -> 0
        }
        val railW = when {
            rail.width > 0 -> rail.width - rail.paddingStart - rail.paddingEnd
            else -> context.resources.displayMetrics.widthPixels -
                rail.paddingStart - rail.paddingEnd
        }

        val bound = (0 until slotCount).filter { hostViews[it] != null }
        if (bound.isEmpty()) {
            for (i in 0 until slotCount) {
                val v = slotViews[i] ?: continue
                v.visibility = View.GONE
                (v.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                    lp.weight = 0f
                    lp.width = 0
                    v.layoutParams = lp
                }
            }
            rail.requestLayout()
            return
        }

        val widths = bound.map { i ->
            val (w, _) = naturalSize(i)
            (w * slotScale(i) * density).toInt().coerceAtLeast(48)
        }
        val heights = bound.map { i ->
            val (_, h) = naturalSize(i)
            (h * slotScaleY(i) * density).toInt().coerceAtLeast(48)
        }

        // Flex-shrink: scale the whole row down only when it overflows.
        val gaps = gapPx * (bound.size - 1)
        val sum = widths.sum()
        val shrink = if (sum + gaps > railW && sum > 0) {
            (railW - gaps).toFloat() / sum
        } else 1f

        for (i in 0 until slotCount) {
            val container = slotViews[i] ?: continue
            val lp = container.layoutParams as? LinearLayout.LayoutParams ?: continue
            val pos = bound.indexOf(i)
            if (pos < 0) {
                container.visibility = View.GONE
                lp.weight = 0f
                lp.width = 0
                lp.marginEnd = 0
                container.layoutParams = lp
                continue
            }
            container.visibility = View.VISIBLE
            lp.weight = 0f
            lp.width = (widths[pos] * shrink).toInt().coerceAtLeast(32)
            lp.height = if (innerH > 0) heights[pos].coerceAtMost(innerH) else heights[pos]
            lp.gravity = android.view.Gravity.CENTER_VERTICAL
            lp.marginEnd = if (pos < bound.size - 1) gapPx else 0
            container.layoutParams = lp
        }
        rail.requestLayout()
    }

    /**
     * The rail moved a child: rotate the bindings (provider/id/scale) exactly
     * like the view move, then re-derive the layout from the new order.
     */
    fun applyChildOrder(from: Int, to: Int) {
        if (from == to) return
        val rail = widgetRail
        val def = PreferenceManager.getDefaultSharedPreferences(context)
        val own = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        val providers = (0 until slotCount).map { own.getString("widget_slot_${it}_provider", null) }
        val ids = (0 until slotCount).map { own.getInt("widget_slot_${it}_id", -1) }
        val scales = (0 until slotCount).map { def.getFloat("slot_scale_${it + 1}", -1f) }

        val newProviders = rotated(providers, from, to)
        val newIds = rotated(ids, from, to)
        val newScales = rotated(scales, from, to)

        own.edit().apply {
            for (i in 0 until slotCount) {
                putString("widget_slot_${i}_provider", newProviders[i])
                putInt("widget_slot_${i}_id", newIds[i])
            }
        }.apply()
        def.edit().apply {
            for (i in 0 until slotCount) {
                if (newScales[i] >= 0f) putFloat("slot_scale_${i + 1}", newScales[i])
            }
        }.apply()

        // slotViews are position-indexed: rebuild them from the new child order.
        if (rail != null) {
            for (i in 0 until slotCount) {
                slotViews[i] = rail.getChildAt(i) as? FrameLayout
            }
        }
        recomputeSlots()
    }

    private fun <T> rotated(list: List<T>, from: Int, to: Int): List<T> {
        val arr = list.toMutableList()
        if (from !in arr.indices || to !in arr.indices || from == to) return list
        val moved = arr.removeAt(from)
        arr.add(to, moved)
        return arr
    }

    /**
     * Commit a resize gesture from the rail: the visual factors multiply the
     * persisted x/y scales, the temporary view transform is cleared, cells
     * re-flow and the provider re-renders at the new size.
     */
    fun persistScaleFromVisual(slotIndex: Int, visualFactorX: Float, visualFactorY: Float) {
        val def = PreferenceManager.getDefaultSharedPreferences(context)
        val nextX = (slotScale(slotIndex) * visualFactorX).coerceIn(0.4f, 2.6f)
        val nextY = (slotScaleY(slotIndex) * visualFactorY).coerceIn(0.4f, 2.6f)
        def.edit()
            .putFloat("slot_scale_${slotIndex + 1}", nextX)
            .putFloat("slot_scale_y_${slotIndex + 1}", nextY)
            .apply()
        (widgetRail?.getChildAt(slotIndex) as? View)?.let {
            it.scaleX = 1f
            it.scaleY = 1f
            it.pivotX = it.width / 2f
            it.pivotY = it.height / 2f
        }
        recomputeSlots()
        pushWidgetOptions(slotIndex)
        Log.d(TAG, "persistScaleFromVisual: slot=$slotIndex scale=${nextX}x${nextY}")
    }

    /** Whether widgets are allowed in the current orientation. */
    private fun isOrientationAllowed(): Boolean {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val key = if (currentIsLandscape) "widget_show_landscape" else "widget_show_portrait"
        return prefs.getBoolean(key, true)
    }

    private fun showRail() {
        if (!isOrientationAllowed()) {
            widgetRail?.visibility = View.GONE
            return
        }
        widgetRail?.visibility = View.VISIBLE
        for (i in 0 until slotCount) {
            slotViews[i]?.visibility = View.VISIBLE
        }
    }

    private fun hideRail() {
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
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString("${PREFS_KEY_SLOT_PREFIX}${slotIndex}_provider", provider.flattenToString())
            .putInt("${PREFS_KEY_SLOT_PREFIX}${slotIndex}_id", appWidgetId)
            .apply()
    }

    private fun clearPersistedWidget(slotIndex: Int) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove("${PREFS_KEY_SLOT_PREFIX}${slotIndex}_provider")
            .remove("${PREFS_KEY_SLOT_PREFIX}${slotIndex}_id")
            .apply()
    }

    private class LoggingHostView(context: Context) : AppWidgetHostView(context) {
        override fun updateAppWidget(remoteViews: android.widget.RemoteViews?) {
            Log.d(TAG, "updateAppWidget DELIVERED for id=$appWidgetId: $remoteViews")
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