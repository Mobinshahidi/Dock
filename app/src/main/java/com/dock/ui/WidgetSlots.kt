package com.dock.ui

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import com.dock.widget.WidgetHostManager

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

    /** Slots per widget page (matches WidgetHostManager's rail). */
    const val MAX_SLOTS = 4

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
        val scale = scalePrefs(context, pageNum).getFloat(scaleKey(pageNum, slot), -1f)
        // Mirror WidgetHostManager.slotScale()'s fallback chain: a legacy
        // `slot_size_N` with no numeric `slot_scale_N` still drives the render,
        // so the picker must report it instead of claiming "medium" for a slot
        // that is actually drawn at 0.7x or 1.3x.
        val legacy = if (pageNum == 1) {
            androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)
                .getString("slot_size_${slot + 1}", null)
        } else {
            null
        }
        val size = when {
            scale > 0f -> if (scale < 0.85f) "small" else if (scale > 1.15f) "large" else "medium"
            legacy == "small" -> "small"
            legacy == "large" -> "large"
            else -> "medium"
        }
        return Slot(provider, id, size)
    }

    /** Page1 scales live in DEFAULT prefs (that's what the dream reads). */
    private fun scalePrefs(context: Context, pageNum: Int): SharedPreferences =
        if (pageNum == 1) androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)
        else prefs(context)

    private fun scaleKey(pageNum: Int, slot: Int): String =
        if (pageNum == 1) "slot_scale_${slot + 1}" else "page${pageNum}_slot_scale_${slot + 1}"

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

    // ------------------------------------------------------------------
    // Per-widget orientation scope (R6-2 / R7-5): "both" (default), "p", "l".
    // Same keys the widget host reads, so Widget pages and the screensaver
    // always agree.
    // ------------------------------------------------------------------

    private fun scopeKey(pageNum: Int, slot: Int): String =
        if (pageNum == 1) "slot_scope_$slot" else "page${pageNum}_slot_scope_$slot"

    fun scope(context: Context, pageNum: Int, slot: Int): String =
        prefs(context).getString(scopeKey(pageNum, slot), "both") ?: "both"

    fun setScope(context: Context, pageNum: Int, slot: Int, value: String) {
        prefs(context).edit().putString(scopeKey(pageNum, slot), value).apply()
    }

    fun setSize(context: Context, pageNum: Int, slot: Int, size: String) {
        val scale = when (size) {
            "small" -> 0.7f
            "large" -> 1.3f
            else -> 1f
        }
        scalePrefs(context, pageNum).edit().putFloat(scaleKey(pageNum, slot), scale).apply()
    }

    fun boundCount(context: Context, pageNum: Int): Int =
        (0 until MAX_SLOTS).count { read(context, pageNum, it).provider != null }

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
        if (count == MAX_SLOTS && enabled) return
        p.edit()
            .putInt("widget_slot_count", MAX_SLOTS)
            .putBoolean("widgets_enabled", true)
            .apply()
        val manager = WidgetHostManager.getInstance(context)
        if (count != MAX_SLOTS) manager.setSlotCount(MAX_SLOTS)
        if (!enabled) manager.setEnabled(true)
    }
}
