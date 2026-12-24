package com.dock.ui

import android.content.res.Configuration
import android.view.LayoutInflater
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavHostController
import androidx.preference.PreferenceManager
import com.dock.R
import com.dock.ui.theme.Dock
import com.dock.ui.theme.DockType
import com.dock.widget.WidgetCanvasLayout
import com.dock.widget.WidgetHostManager

private val Pill = RoundedCornerShape(999.dp)

private fun pageLabel(id: String): String =
    if (id == PagesPrefs.ID_MAIN) "Main" else "Page ${PagesPrefs.pageNumOf(id)}"

/**
 * "Edit dock" — run a page OUTSIDE the screensaver: the same free-form
 * canvas with the real hosted widgets and, on the Main page, the clock,
 * date and battery items too. Move, resize, add — whatever is set here is
 * exactly what the screensaver renders (both read the same persisted
 * normalized rects).
 *
 * Two switchers sit on top of it (R5-3 / R5-6):
 *  - which page is being edited (Main plus the widget pages),
 *  - which orientation the layout applies to (Portrait / Landscape), with
 *    "Apply to both" copying the current layout across.
 */
@Composable
fun EditorScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val hostManager = remember { WidgetHostManager.getInstance(ctx) }
    val resumeTick = rememberResumeTick()
    val prefs = remember { PagesPrefs.prefs(ctx) }
    val scopePrefs = remember { PreferenceManager.getDefaultSharedPreferences(ctx) }

    var selectedPageId by remember(resumeTick) {
        mutableStateOf(PagesPrefs.defaultEditPageId(prefs))
    }
    // Which orientation the surface designs (R6-1): starts on the device's own
    // orientation, the toolbar chips override it and keep it until changed.
    val deviceLandscape =
        LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var surfaceLandscape by remember(resumeTick) { mutableStateOf(deviceLandscape) }
    // Selection is a CHILD index: the static items come first, then the slots.
    var selectedChild by remember { mutableStateOf(-1) }
    var refreshTick by remember { mutableStateOf(0) }
    var snackbar by remember { mutableStateOf<String?>(null) }
    fun toast(msg: String) {
        snackbar = msg
    }

    val editPages = remember(resumeTick) { PagesPrefs.editPageIds(prefs) }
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

        // ---- Page switcher (R5-6): Main first, then the widget pages ----
        if (editPages.size > 1) {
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
                editPages.forEach { id ->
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
                                    selectedChild = -1
                                    toast(pageLabel(id))
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            pageLabel(id),
                            style = DockType.labelMd,
                            color = if (active) Dock.OnAccent else Dock.Mid,
                        )
                    }
                }
            }
        }

        // ---- Canvas ----
        // Keyed on the page: the Main page's canvas carries the clock/date/
        // battery items as children, a widget page's does not, so a fresh
        // canvas is built for each instead of mutating one in place.
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            val density = LocalDensity.current
            val cw = constraints.maxWidth
            val ch = constraints.maxHeight
            // Designing the other orientation: give the canvas that aspect
            // ratio so what you draw here is what the screensaver renders
            // in that orientation (R6-1).
            val swap = surfaceLandscape != isLandscape && cw > 0 && ch > 0
            // Built outside `key` so both scope-bound modifiers (the column
            // weight above, the box alignment below) resolve where they belong.
            val canvasModifier = if (swap) {
                // The other orientation's aspect, fitted into what is
                // available and drawn upright (R7-2 — a quarter-turn
                // broke both the content and the touch mapping).
                val fit = minOf(cw.toFloat() / ch, ch.toFloat() / cw)
                val boxW = ch * fit
                val boxH = cw * fit
                Modifier
                    .size(
                        width = with(density) { boxW.toDp() },
                        height = with(density) { boxH.toDp() },
                    )
                    .align(Alignment.Center)
            } else {
                Modifier.fillMaxSize()
            }
            key(selectedPageId) {
                AndroidView(
                    factory = { c ->
                        val isMain = selectedPageId == PagesPrefs.ID_MAIN
                        // The factory must return a view with NO parent: on the
                        // Main page the canvas is the INFLATED ROOT's child, so
                        // handing that child straight to AndroidView made
                        // addView throw "The specified child already has a
                        // parent" and crash Edit dock on open.
                        val canvas: WidgetCanvasLayout
                        val host: android.view.View
                        if (isMain) {
                            val root = LayoutInflater.from(c).inflate(R.layout.page_main, null)
                            canvas = root.findViewById(R.id.widget_rail)
                            host = root
                            val clock: com.dock.dream.AnimatedClockView =
                                canvas.findViewById(R.id.clock_display)
                            val date: android.widget.TextClock =
                                canvas.findViewById(R.id.date_display)
                            val batteryRow: android.widget.LinearLayout =
                                canvas.findViewById(R.id.battery_row)
                            val batteryStatus: android.widget.TextView =
                                canvas.findViewById(R.id.battery_status)
                            val batteryIcon: com.dock.dream.BatteryIconView =
                                canvas.findViewById(R.id.battery_icon)
                            canvas.registerItem(clock, MainItems.CLOCK, MainItems.rects(MainItems.CLOCK))
                            canvas.registerItem(date, MainItems.DATE, MainItems.rects(MainItems.DATE))
                            canvas.registerItem(batteryRow, MainItems.BATTERY, MainItems.rects(MainItems.BATTERY))
                            // Same visibility rules as the dream, or the
                            // battery row never joins the layout here.
                            MainItems.applyVisibility(scopePrefs, date, batteryStatus, batteryIcon)
                            canvas.reapply()
                            canvas.onItemsLaidOut = {
                                MainItems.applySizes(
                                    canvas, clock, date, batteryStatus, batteryIcon,
                                )
                            }
                        } else {
                            canvas = WidgetCanvasLayout(c, null)
                            host = canvas
                        }
                        canvas.editAlways = true
                        canvas.onAddRequest = { nav.navigate(pickerRoute) }
                        canvas.onSelectionChanged = { selectedChild = it }
                        canvasRef = canvas
                        host
                    },
                    modifier = canvasModifier,
                )
            }
        }

        // ---- What the current selection is ----
        val selSlot = remember(selectedChild, refreshTick, resumeTick) {
            canvasRef?.slotIndexAt(selectedChild) ?: -1
        }
        val selItem = remember(selectedChild, refreshTick, resumeTick) {
            canvasRef?.itemKeyAt(selectedChild)
        }
        when {
            selSlot >= 0 -> {
                val scopeValue = remember(selSlot, refreshTick) {
                    hostManager.widgetScope(selSlot)
                }
                Text(
                    "This widget shows in " + when (scopeValue) {
                        "p" -> "portrait"
                        "l" -> "landscape"
                        else -> "both orientations"
                    } + " · change it on the widget card in Widget pages",
                    style = DockType.bodySm,
                    color = Dock.Mid,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 8.dp),
                )
            }
            selItem != null -> Text(
                when (selItem) {
                    MainItems.CLOCK ->
                        "Clock · drag to move, handles to resize · style and colours live in Clock settings"
                    MainItems.DATE ->
                        "Date · drag to move, handles to resize · its box sets the size"
                    else ->
                        "Battery · drag to move, handles to resize · its box sets the size"
                },
                style = DockType.bodySm,
                color = Dock.Mid,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 8.dp),
            )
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
