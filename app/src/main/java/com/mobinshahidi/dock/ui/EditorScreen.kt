package com.mobinshahidi.dock.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavHostController
import com.mobinshahidi.dock.ui.theme.Dock
import com.mobinshahidi.dock.ui.theme.DockType
import com.mobinshahidi.dock.widget.WidgetCanvasLayout
import com.mobinshahidi.dock.widget.WidgetHostManager
import androidx.compose.foundation.layout.Arrangement
import android.content.res.Configuration

/**
 * "Edit dock" — run the widgets page OUTSIDE the screensaver: the same
 * free-form canvas with the real hosted widgets. Move, resize, add —
 * whatever is set here is exactly what the screensaver renders (both read
 * the same persisted normalized rects).
 */
@Composable
fun EditorScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val hostManager = remember { WidgetHostManager.getInstance(ctx) }
    val resumeTick = rememberResumeTick()
    val pickerRoute = remember(resumeTick) {
        "page_detail/${PagesPrefs.firstWidgetId(PagesPrefs.prefs(ctx))}"
    }
    var canvasRef by remember { mutableStateOf<WidgetCanvasLayout?>(null) }

    // Real orientation: the manager used to be told `false` here, so the editor
    // evaluated widget_show_portrait even in landscape (and, with that pref off,
    // showed an empty canvas in both orientations).
    val isLandscape =
        LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    // Bindings may have changed while we were away (picker flow or a
    // removal in Widget pages) — full stop/init/start rebinds from prefs
    // so the canvas always mirrors the stored state.
    LaunchedEffect(resumeTick, canvasRef, isLandscape) {
        canvasRef?.let {
            hostManager.stop()
            hostManager.init(it, isLandscape, editingSurface = true)
            hostManager.start()
        }
    }

    Scaffold(
        topBar = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircleIconButton("arrow_back", iconColor = Dock.Ink) { nav.popBackStack() }
                Text("Edit dock", style = DockType.titleMd, color = Dock.Ink)
                Spacer(Modifier.weight(1f))
                CircleIconButton("add", iconColor = Dock.Ink) { nav.navigate(pickerRoute) }
            }
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            AndroidView(
                factory = { c ->
                    WidgetCanvasLayout(c, null).also { canvas ->
                        canvas.editAlways = true
                        canvas.onAddRequest = { nav.navigate(pickerRoute) }
                        canvasRef = canvas
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            Text(
                "Drag to move · handles to resize · tap + to add",
                style = MaterialTheme.typography.labelMedium,
                color = Dock.Mid,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp),
            )
        }
    }
}
