package com.nousresearch.dock.settings

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import com.nousresearch.dock.ui.AppNavHost
import com.nousresearch.dock.ui.theme.DockTheme

/**
 * Launcher activity for the redesigned settings (Jetpack Compose).
 *
 * The classic preference screens stay reachable through [SettingsActivity]
 * ("Open classic settings") until the redesign reaches full parity — all
 * existing flows (photo picker, font upload, widget binding) keep working
 * there in the meantime.
 */
class RedesignActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        // Must run before super.onCreate() so the persisted day/night theme is
        // already active when the window/theme is resolved (same as classic).
        SettingsActivity.applyPersistedNightMode(this)
        super.onCreate(savedInstanceState)
        setContent {
            DockTheme {
                AppNavHost(
                    onOpenClassic = {
                        startActivity(Intent(this, SettingsActivity::class.java))
                    }
                )
            }
        }
    }
}
