package com.nousresearch.dock.ui

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import com.nousresearch.dock.widget.WidgetHostManager

/**
 * Per-page widget slot persistence.
 *
 * Page `w1` reads/writes the classic `widget_slot_*` keys (so the classic
 * settings and the dream stay in sync); pages `w2`..`w4` use `page{N}_slot*`
 * keys. Allocation and id cleanup go through [WidgetHostManager]'s host;
 * binding uses AppWidgetManager directly — the settings screen never attaches
 * host views (the dream does that when it runs).
 */
object WidgetSlots {
    private const val PREFS_NAME = "dock_widget_prefs"

    data class Slot(val provider: ComponentName?, val appWidgetId: Int, val size: String)

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun key(pageNum: Int, slot: Int): String =
        if (pageNum == 1) "widget_slot_$slot" else "page${pageNum}_slot$slot"

    private fun sizeKey(pageNum: Int, slot: Int): String =
        if (pageNum == 1) "slot_size_${slot + 1}" else "page${pageNum}_slot_size_${slot + 1}"

    fun read(context: Context, pageNum: Int, slot: Int): Slot {
        val p = prefs(context)
        val k = key(pageNum, slot)
        val provider = p.getString("${k}_provider", null)?.let(ComponentName::unflattenFromString)
        val id = p.getInt("${k}_id", -1)
        val size = p.getString(sizeKey(pageNum, slot), null) ?: "medium"
        return Slot(provider, id, size)
    }

    fun saveProvider(context: Context, pageNum: Int, slot: Int, provider: ComponentName, appWidgetId: Int) {
        prefs(context).edit()
            .putString("${key(pageNum, slot)}_provider", provider.flattenToString())
            .putInt("${key(pageNum, slot)}_id", appWidgetId)
            .apply()
    }

    /** Clears the binding but keeps the size weight (as the design does). */
    fun clear(context: Context, pageNum: Int, slot: Int) {
        prefs(context).edit()
            .remove("${key(pageNum, slot)}_provider")
            .remove("${key(pageNum, slot)}_id")
            .apply()
    }

    fun setSize(context: Context, pageNum: Int, slot: Int, size: String) {
        prefs(context).edit().putString(sizeKey(pageNum, slot), size).apply()
    }

    fun boundCount(context: Context, pageNum: Int): Int =
        (0 until 3).count { read(context, pageNum, it).provider != null }

    fun allocateId(context: Context): Int =
        WidgetHostManager.getInstance(context).allocateId()

    fun cleanupId(context: Context, appWidgetId: Int) {
        if (appWidgetId != -1) WidgetHostManager.getInstance(context).cleanupWidgetId(appWidgetId)
    }

    fun bindAllowed(context: Context, appWidgetId: Int, provider: ComponentName): Boolean =
        AppWidgetManager.getInstance(context).bindAppWidgetIdIfAllowed(appWidgetId, provider)

    fun providerInfo(context: Context, appWidgetId: Int): AppWidgetProviderInfo? =
        AppWidgetManager.getInstance(context).getAppWidgetInfo(appWidgetId)

    fun installedProviders(context: Context): List<AppWidgetProviderInfo> {
        val pm = context.packageManager
        return try {
            AppWidgetManager.getInstance(context).installedProviders.sortedBy {
                it.loadLabel(pm).lowercase()
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * The redesign always runs the full 3-slot rail with widgets enabled —
     * classic's "Number of slots" / "Widgets" switches no longer have a UI,
     * so sync them the first time a page is edited.
     */
    fun ensureRail(context: Context) {
        val p = prefs(context)
        val count = p.getInt("widget_slot_count", 1)
        val enabled = p.getBoolean("widgets_enabled", true)
        if (count == 3 && enabled) return
        p.edit()
            .putInt("widget_slot_count", 3)
            .putBoolean("widgets_enabled", true)
            .apply()
        val manager = WidgetHostManager.getInstance(context)
        if (count != 3) manager.setSlotCount(3)
        if (!enabled) manager.setEnabled(true)
    }
}
