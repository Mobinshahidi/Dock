package com.nousresearch.dock.settings

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.preference.PreferenceManager
import com.nousresearch.dock.R

/**
 * Applies the persisted "App theme" pref (system/light/dark) as the process
 * night mode. Split out of the classic SettingsActivity, which the redesign
 * retired.
 */
object NightMode {
    fun apply(ctx: Context) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
        val themePref = prefs.getString(ctx.getString(R.string.pref_key_app_theme), "system") ?: "system"
        AppCompatDelegate.setDefaultNightMode(nightModeFor(themePref))
    }

    private fun nightModeFor(themePref: String): Int = when (themePref) {
        "light" -> AppCompatDelegate.MODE_NIGHT_NO
        "dark" -> AppCompatDelegate.MODE_NIGHT_YES
        else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    }
}
