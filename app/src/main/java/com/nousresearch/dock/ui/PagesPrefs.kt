package com.nousresearch.dock.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager

/**
 * Persistence for the page model: N widget pages (1–4) plus optional
 * Clock/Photos pages in one swipe sequence.
 *
 * Widget page ids are stable (`w1`..`w4`, lowest unused on creation) while
 * the displayed number is the id's position among widget pages — removing a
 * page never moves its bound widgets. Page `w1` keeps the classic
 * `widget_slot_*` keys so the classic settings stay in sync with it.
 */
object PagesPrefs {
    const val KEY_SWIPE = "swipe_enabled"
    const val KEY_ORDER = "page_order"
    const val KEY_CLOCK_ON = "page_clock_enabled"
    const val KEY_PHOTOS_ON = "page_photos_enabled"
    const val KEY_LANDING = "landing_page"

    const val ID_CLOCK = "clock"
    const val ID_PHOTOS = "photos"

    private const val DEFAULT_ORDER = "w1,$ID_CLOCK,$ID_PHOTOS"

    fun prefs(context: Context): SharedPreferences =
        PreferenceManager.getDefaultSharedPreferences(context)

    fun order(prefs: SharedPreferences): List<String> =
        (prefs.getString(KEY_ORDER, null) ?: DEFAULT_ORDER)
            .split(",")
            .filter { it.isNotBlank() }

    fun saveOrder(prefs: SharedPreferences, order: List<String>) {
        prefs.edit().putString(KEY_ORDER, order.joinToString(",")).apply()
    }

    fun swipeEnabled(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(KEY_SWIPE, true)

    fun clockEnabled(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(KEY_CLOCK_ON, true)

    fun photosEnabled(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(KEY_PHOTOS_ON, true)

    /** Stable widget page ids in sequence order. */
    fun widgetIds(prefs: SharedPreferences): List<String> =
        order(prefs).filter { it.startsWith("w") }

    fun widgetCount(prefs: SharedPreferences): Int = widgetIds(prefs).size

    /** Next free stable id (`w1`..`w4`), or null when four exist. */
    fun allocateId(prefs: SharedPreferences): String? {
        val used = widgetIds(prefs).toSet()
        return (1..4).firstOrNull { "w$it" !in used }?.let { "w$it" }
    }

    fun landingPageId(prefs: SharedPreferences): String {
        val stored = prefs.getString(KEY_LANDING, null)
        val order = order(prefs)
        return if (stored != null && stored in order) stored
        else order.firstOrNull { it.startsWith("w") } ?: order.firstOrNull() ?: "w1"
    }

    fun setLanding(prefs: SharedPreferences, id: String) {
        prefs.edit().putString(KEY_LANDING, id).apply()
    }

    /** Numeric part of a stable widget id ("w2" →2);1 for anything else. */
    fun pageNumOf(id: String): Int = id.removePrefix("w").toIntOrNull() ?: 1

    fun firstWidgetId(prefs: SharedPreferences): String =
        widgetIds(prefs).firstOrNull() ?: "w1"
}

/** One row of the page sequence, fully derived from prefs. */
data class PageSpec(
    val id: String,
    val kind: Kind,
    /** Display position among widget pages (widgets only, else0). */
    val displayNum: Int,
    /** Include flag (clock/photos); widget pages are always included. */
    val enabled: Boolean,
    val summary: String,
) {
    enum class Kind { WIDGETS, CLOCK, PHOTOS }

    val name: String
        get() = when (kind) {
            Kind.WIDGETS -> "Page $displayNum — widgets"
            Kind.CLOCK -> "Clock"
            Kind.PHOTOS -> "Photos"
        }

    val icon: String
        get() = when (kind) {
            Kind.WIDGETS -> "widgets"
            Kind.CLOCK -> "schedule"
            Kind.PHOTOS -> "photo_library"
        }
}

/**
 * Builds the live sequence: order from prefs, widget display numbers from
 * position, state summaries (bound counts, clock style, photo interval).
 */
fun buildSequence(context: Context): List<PageSpec> {
    val prefs = PagesPrefs.prefs(context)
    var widgetNum = 0
    return PagesPrefs.order(prefs).mapNotNull { id ->
        when (id) {
            PagesPrefs.ID_CLOCK -> PageSpec(
                id, PageSpec.Kind.CLOCK, 0, PagesPrefs.clockEnabled(prefs),
                "${styleLabel(prefs.getString(context.getString(com.nousresearch.dock.R.string.pref_key_clock_style), "default") ?: "default")} · " +
                    positionLabel(prefs.getString(context.getString(com.nousresearch.dock.R.string.pref_key_clock_position), "left") ?: "left"),
            )
            PagesPrefs.ID_PHOTOS -> PageSpec(
                id, PageSpec.Kind.PHOTOS, 0, PagesPrefs.photosEnabled(prefs),
                "Every ${intervalLabel((prefs.getString("slideshow_interval", "60000") ?: "60000").toLongOrNull() ?: 60000L)}",
            )
            else -> if (id.startsWith("w")) {
                widgetNum += 1
                val bound = WidgetSlots.boundCount(context, PagesPrefs.pageNumOf(id))
                PageSpec(
                    id, PageSpec.Kind.WIDGETS, widgetNum, true,
                    if (bound == 0) "Empty" else "$bound/3 widgets",
                )
            } else null
        }
    }
}
