package com.mobinshahidi.dock.widget

import android.content.SharedPreferences

/**
 * Scope of the Edit dock layout (R5-3): does the layout you are editing apply
 * to both orientations, or to one of them only.
 *
 * - [BOTH] (default) — one shared layout; every read/write uses the plain
 *   `slot_rect_N` / `widget_slot_N` keys, exactly like older builds.
 * - [PORTRAIT] / [LANDSCAPE] — split mode: the layout is keyed per
 *   orientation (`_p` / `_l`), seeded once from the shared layout so nothing
 *   disappears when you first split.
 *
 * Which suffix a given reader uses depends on who is asking: the Edit dock
 * edits the orientation named by the scope, while the screensaver uses the
 * orientation the phone is actually in.
 */
object LayoutScope {
    const val KEY = "layout_scope"
    const val BOTH = "both"
    const val PORTRAIT = "p"
    const val LANDSCAPE = "l"

    fun get(prefs: SharedPreferences): String =
        prefs.getString(KEY, BOTH) ?: BOTH

    fun set(prefs: SharedPreferences, scope: String) {
        prefs.edit().putString(KEY, scope).apply()
    }

    /** Suffix for the orientation the Edit dock is editing, or null when shared. */
    fun editorSuffix(scope: String): String? = when (scope) {
        PORTRAIT -> "_p"
        LANDSCAPE -> "_l"
        else -> null
    }

    /** Suffix for the orientation the screensaver is running in, or null when shared. */
    fun runtimeSuffix(scope: String, isLandscape: Boolean): String? =
        if (scope == BOTH) null else if (isLandscape) "_l" else "_p"
}
