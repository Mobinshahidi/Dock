package com.mobinshahidi.dock.ui

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavHostController
import androidx.preference.PreferenceManager
import com.mobinshahidi.dock.ui.theme.Dock
import com.mobinshahidi.dock.ui.theme.DockType
import com.mobinshahidi.dock.widget.WidgetCanvasLayout
import com.mobinshahidi.dock.widget.WidgetHostManager

private val Pill = RoundedCornerShape(999.dp)

/**
 * "Edit dock" — run a widget page OUTSIDE the screensaver: the same free-form
 * canvas with the real hosted widgets. Move, resize, add — whatever is set
 * here is exactly what the screensaver renders (both read the same persisted
 * normalized rects).
 *
 * Two switchers sit on top of it (R5-3 / R5-6):
 *  - which widget page is being edited (pages come from the Pages screen),
 *  - which orientation the layout applies to (Both / Portrait / Landscape),
 *    with "Apply to both" copying the current layout across.
 */
@Composable
fun EditorScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val hostManager = remember { WidgetHostManager.getInstance(ctx) }
    val resumeTick = rememberResumeTick()
    val prefs = remember { PagesPrefs.prefs(ctx) }
    val scopePrefs = remember { PreferenceManager.getDefaultSharedPreferences(ctx) }

    var selectedPageId by remember(resumeTick) {
        mutableStateOf(PagesPrefs.firstWidgetId(prefs))
    }
    // Which orientation the surface designs (R6-1): starts on the device's own
    // orientation, the toolbar chips override it and keep it until changed.
    val deviceLandscape =
        LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var surfaceLandscape by remember(resumeTick) { mutableStateOf(deviceLandscape) }
    var selectedSlot by remember { mutableStateOf(-1) }
    var refreshTick by remember { mutableStateOf(0) }
    var snackbar by remember { mutableStateOf<String?>(null) }
    fun toast(msg: String) {
        snackbar = msg
    }

    val widgetPages = remember(resumeTick) { PagesPrefs.widgetIds(prefs) }
    val pageNum = PagesPrefs.pageNumOf(selectedPageId)
    val pickerRoute = "page_detail/$selectedPageId"

    var canvasRef by remember { mutableStateOf<WidgetCanvasLayout?>(null) }

    // Real orientation: the manager used to be told `false` here, so the editor
    // evaluated widget_show_portrait even in landscape (and, with that pref off,
    // showed an empty canvas in both orientations).
    val isLandscape =
        LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    // Bindings may have changed while we were away (picker flow or a removal
    // in Widget pages), and the page/scope switchers change which keys the
    // manager reads — full stop/init/start rebinds from prefs each time.
    LaunchedEffect(resumeTick, canvasRef, surfaceLandscape, selectedPageId, refreshTick) {
        canvasRef?.let {
            hostManager.stop()
            hostManager.init(it, surfaceLandscape, editingSurface = true, pageNum = pageNum)
            hostManager.start()
        }
    }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        // ---- Top bar ----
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
            // Orientation switch (R6-1): design one orientation at a time,
            // independently of how the phone is currently held.
            Row(
                Modifier
                    .clip(Pill)
                    .background(Dock.Sunk)
                    .border(1.dp, Dock.Rule, Pill)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                listOf(false to "Portrait", true to "Landscape").forEach { (land, label) ->
                    val active = land == surfaceLandscape
                    Box(
                        Modifier
                            .heightIn(min = 32.dp)
                            .clip(Pill)
                            .background(if (active) Dock.Accent else Dock.Sunk)
                            .clickable {
                                if (!active) {
                                    surfaceLandscape = land
                                    toast("Designing $label layout")
                                }
                            }
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            style = DockType.labelMd,
                            color = if (active) Dock.OnAccent else Dock.Mid,
                        )
                    }
                }
            }
            CircleIconButton("add", iconColor = Dock.Ink) { nav.navigate(pickerRoute) }
        }

        // ---- Page switcher (R5-6) ----
        if (widgetPages.size > 1) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .clip(Pill)
                    .background(Dock.Sunk)
                    .border(1.dp, Dock.Rule, Pill)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                widgetPages.forEach { id ->
                    val active = id == selectedPageId
                    Box(
                        Modifier
                            .weight(1f)
                            .heightIn(min = 36.dp)
                            .clip(Pill)
                            .background(if (active) Dock.Accent else Dock.Sunk)
                            .clickable {
                                if (!active) {
                                    selectedPageId = id
                                    toast("Page ${PagesPrefs.pageNumOf(id)}")
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Page ${PagesPrefs.pageNumOf(id)}",
                            style = DockType.labelMd,
                            color = if (active) Dock.OnAccent else Dock.Mid,
                        )
                    }
                }
            }
        }

        // ---- Canvas ----
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            val density = LocalDensity.current
            val cw = constraints.maxWidth
            val ch = constraints.maxHeight
            // Designing the other orientation: give the canvas that aspect
            // ratio and turn it a quarter turn, so what you draw here is what
            // the screensaver renders in that orientation (R6-1).
            val swap = surfaceLandscape != isLandscape && cw > 0 && ch > 0
            AndroidView(
                factory = { c ->
                    WidgetCanvasLayout(c, null).also { canvas ->
                        canvas.editAlways = true
                        canvas.onAddRequest = { nav.navigate(pickerRoute) }
                        canvas.onSelectionChanged = { selectedSlot = it }
                        canvasRef = canvas
                    }
                },
                modifier = if (swap) {
                    Modifier
                        .size(
                            width = with(density) { ch.toDp() },
                            height = with(density) { cw.toDp() },
                        )
                        .graphicsLayer { rotationZ = 90f }
                        .align(Alignment.Center)
                } else {
                    Modifier.fillMaxSize()
                },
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

        // ---- Per-widget orientation scope (R6-2) ----
        if (selectedSlot >= 0) {
            var scopeValue by remember(selectedSlot, refreshTick) {
                mutableStateOf(hostManager.widgetScope(selectedSlot))
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Widget shows in",
                    style = DockType.bodySm,
                    color = Dock.Mid,
                    modifier = Modifier.weight(1f),
                )
                listOf(
                    "both" to "Both",
                    "p" to "Portrait",
                    "l" to "Landscape",
                ).forEach { (value, label) ->
                    val active = value == scopeValue
                    Box(
                        Modifier
                            .heightIn(min = 36.dp)
                            .clip(Pill)
                            .background(if (active) Dock.Accent else Dock.Sunk)
                            .border(1.dp, if (active) Dock.Accent else Dock.Rule, Pill)
                            .clickable {
                                if (!active) {
                                    scopeValue = value
                                    hostManager.setWidgetScope(selectedSlot, value)
                                    toast("Widget shows in: $label")
                                }
                            }
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            style = DockType.labelMd,
                            color = if (active) Dock.OnAccent else Dock.Mid,
                        )
                    }
                }
            }
        }

        // ---- Apply this layout to both orientations (R5-3) ----
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(bottom = 8.dp)
                .heightIn(min = 44.dp)
                .clip(Pill)
                .background(Dock.Panel)
                .border(1.dp, Dock.Rule2, Pill)
                .clickable {
                    hostManager.applyToBoth()
                    refreshTick++
                    toast("Layout copied to both orientations")
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "Apply this layout to both orientations",
                style = DockType.labelMd,
                color = Dock.AccentInk,
            )
        }
    }

    DockSnackbar(
        message = snackbar,
        onDismiss = { snackbar = null },
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(horizontal = 16.dp, vertical = 16.dp)
            .widthIn(max = 380.dp),
    )
    }
}
