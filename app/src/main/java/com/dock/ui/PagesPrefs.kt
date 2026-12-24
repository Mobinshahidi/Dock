package com.dock.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager

/**
 * Persistence for the page model: ONE Main page (clock, date, battery, up
 * to 4 widget slots and the optional photo-slideshow background) plus up to
 * three extra widget-only pages — four pages in total, Main page first.
 *
 * Page ids: `main`, which keeps the classic page-1 `widget_slot_*` /
 * `slot_rect_*` keys so no bound widget ever moves, and `w2`..`w4`, whose
 * number IS the page number (`w3` reads `page3_slot*`). The
 * pre-unification ids (`w1`, `clock`, `photos`) are rewritten in place by
 * [migrate].
 */
object PagesPrefs {
    const val KEY_SWIPE = "swipe_enabled"
    const val KEY_ORDER = "page_order"
    const val KEY_LANDING = "landing_page"

    const val ID_MAIN = "main"

    /** Legacy ids — kept only so [migrate] can recognise them. */
    const val ID_CLOCK = "clock"
    const val ID_PHOTOS = "photos"

    private const val DEFAULT_ORDER = ID_MAIN

    fun prefs(context: Context): SharedPreferences =
        PreferenceManager.getDefaultSharedPreferences(context)

    /**
     * Rewrites a pre-unification `page_order` in place:
     *  - `w1`, `clock` and `photos` all collapse into `main` (the Clock
     *    page became the Main page, the Photos page became its background),
     *    and `main` always sits first — Main page IS page 1;
     *  - `w2`..`w4` survive untouched, which is what keeps every bound
     *    widget and every stored rect on the page it was designed for;
     *  - a landing value of `clock` / `photos` / `w1` maps onto `main`.
     *
     * Idempotent: prefs are only written when the mapping changes them.
     */
    fun migrate(prefs: SharedPreferences): Boolean {
        val raw = prefs.getString(KEY_ORDER, null)
        val landing = prefs.getString(KEY_LANDING, null)
        var changed = false
        val edit = prefs.edit()
        if (raw != null) {
            val seen = HashSet<String>()
            val extras = ArrayList<String>()
            for (id in raw.split(",").map { it.trim() }.filter { it.isNotBlank() }) {
                if (id == ID_CLOCK || id == ID_PHOTOS || id == ID_MAIN || id == "w1") continue
                if (!id.startsWith("w")) continue
                if (seen.add(id)) extras.add(id)
            }
            val mapped = (listOf(ID_MAIN) + extras).joinToString(",")
            if (mapped != raw) {
                edit.putString(KEY_ORDER, mapped)
                changed = true
            }
        }
        if (landing != null && (landing == ID_CLOCK || landing == ID_PHOTOS || landing == "w1")) {
            edit.putString(KEY_LANDING, ID_MAIN)
            changed = true
        }
        if (changed) edit.apply()
        return changed
    }

    fun order(prefs: SharedPreferences): List<String> {
        migrate(prefs)
        return (prefs.getString(KEY_ORDER, null) ?: DEFAULT_ORDER)
            .split(",")
            .filter { it.isNotBlank() }
    }

    fun saveOrder(prefs: SharedPreferences, order: List<String>) {
        prefs.edit().putString(KEY_ORDER, order.joinToString(",")).apply()
    }

    fun swipeEnabled(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(KEY_SWIPE, true)

    /** Stable widget page ids (`w2`..`w4`) in sequence order. */
    fun widgetIds(prefs: SharedPreferences): List<String> =
        order(prefs).filter { it.startsWith("w") }

    fun widgetCount(prefs: SharedPreferences): Int = widgetIds(prefs).size

    /** Next free widget page id (`w2`..`w4`), or null when three exist. */
    fun allocateId(prefs: SharedPreferences): String? {
        val used = widgetIds(prefs).toSet()
        return (2..4).firstOrNull { "w$it" !in used }?.let { "w$it" }
    }

    /** Every page the settings can open: Main first, then the widget pages. */
    fun editPageIds(prefs: SharedPreferences): List<String> =
        listOf(ID_MAIN) + widgetIds(prefs)

    /** Page Detail's default target: the Main page holds widgets too. */
    fun defaultEditPageId(@Suppress("UNUSED_PARAMETER") prefs: SharedPreferences): String = ID_MAIN

    fun landingPageId(prefs: SharedPreferences): String {
        val order = order(prefs)
        val stored = prefs.getString(KEY_LANDING, null)
        return if (stored != null && stored in order) stored else ID_MAIN
    }

    fun setLanding(prefs: SharedPreferences, id: String) {
        prefs.edit().putString(KEY_LANDING, id).apply()
    }

    /** Page number of an id: `main` (and legacy `clock`/`w1`) is page 1. */
    fun pageNumOf(id: String): Int = id.removePrefix("w").toIntOrNull() ?: 1
}

/** One row of the page sequence, fully derived from prefs. */
data class PageSpec(
    val id: String,
    val kind: Kind,
    /** Page number: Main = 1, a widget page = its id's own number. */
    val displayNum: Int,
    /** Always true now — neither kind of page can be excluded any more. */
    val enabled: Boolean,
    val summary: String,
) {
    enum class Kind { WIDGETS, MAIN }

    val name: String
        get() = when (kind) {
            Kind.WIDGETS -> "Page $displayNum — widgets"
            Kind.MAIN -> "Main page"
        }

    val icon: String
        get() = when (kind) {
            Kind.WIDGETS -> "widgets"
            Kind.MAIN -> "schedule"
        }
}

/**
 * Builds the live sequence: order from prefs (already migrated), page
 * numbers from the ids and widget summaries from the bound counts.
 */
fun buildSequence(context: Context): List<PageSpec> {
    val prefs = PagesPrefs.prefs(context)
    return PagesPrefs.order(prefs).mapNotNull { id ->
        when {
            id == PagesPrefs.ID_MAIN -> {
                val bound = WidgetSlots.boundCount(context, 1)
                PageSpec(
                    id, PageSpec.Kind.MAIN, 1, true,
                    if (bound == 0) "Clock · date · battery" else "$bound/4 widgets · Clock · date",
                )
            }
            id.startsWith("w") -> {
                val num = PagesPrefs.pageNumOf(id)
                val bound = WidgetSlots.boundCount(context, num)
                PageSpec(
                    id, PageSpec.Kind.WIDGETS, num, true,
                    if (bound == 0) "Empty" else "$bound/4 widgets",
                )
            }
            else -> null
        }
    }
}
