package com.nousresearch.dock.settings

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import com.nousresearch.dock.ui.AppNavHost
import com.nousresearch.dock.ui.theme.DockTheme

/**
 * Launcher activity for the redesigned settings (Jetpack Compose) — the only
 * settings UI as of the classic-settings retirement.
 */
class RedesignActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        // Must run before super.onCreate() so the persisted day/night theme is
        // already active when the window/theme is resolved.
        NightMode.apply(this)
        super.onCreate(savedInstanceState)
        // The screensaver's "+" lands in the editor; the widget-picker
        // extra is kept for older entry points.
        val initialRoute = when {
            intent?.getBooleanExtra("open_editor", false) == true -> "editor"
            intent?.getBooleanExtra("open_widget_picker", false) == true ->
                "page_detail/${com.nousresearch.dock.ui.PagesPrefs.firstWidgetId(
                    com.nousresearch.dock.ui.PagesPrefs.prefs(this)
                )}"
            else -> null
        }
        setContent {
            DockTheme {
                AppNavHost(initialRoute = initialRoute)
            }
        }
    }
}
