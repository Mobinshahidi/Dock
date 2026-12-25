package com.dock.ui

import android.content.res.Configuration
import android.view.LayoutInflater
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavHostController
import androidx.preference.PreferenceManager
import com.dock.R
import com.dock.slideshow.PhotoSlideshowManager
import com.dock.ui.theme.Dock
import com.dock.ui.theme.DockType
import com.dock.widget.WidgetCanvasLayout
import com.dock.widget.WidgetHostManager

private val Pill = RoundedCornerShape(999.dp)
private val Card12 = RoundedCornerShape(12.dp)

private fun pageLabel(id: String): String =
    if (id == PagesPrefs.ID_MAIN) "Main" else "Page ${PagesPrefs.pageNumOf(id)}"

/** Toast wording for an align value ("l" -> "left"). */
private fun alignLabel(value: String): String = when (value) {
    "l" -> "left"
    "c" -> "centre"
    "r" -> "right"
    "t" -> "top"
    "m" -> "middle"
    else -> "bottom"
}

/** One align row: a caption plus three equal pills (Horizontal / Vertical). */
@Composable
private fun AlignRow(
    title: String,
    options: List<Pair<String, String>>,
    onAlign: (String) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = DockType.bodySm,
            color = Dock.Mid,
            modifier = Modifier.widthIn(min = 74.dp),
        )
        options.forEach { (value, label) ->
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 36.dp)
                    .clip(Pill)
                    .background(Dock.Sunk)
                    .border(1.dp, Dock.Rule, Pill)
                    .clickable { onAlign(value) },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = DockType.labelMd, color = Dock.Mid)
            }
        }
    }
}

/** Undo history for one (page, orientation) context; 8 steps each way. */
private class LayoutHistory {
    val undo = ArrayDeque<String>()
    val redo = ArrayDeque<String>()
    var last: String? = null
}

private const val HISTORY_LIMIT = 8

/** Undo / redo round button; the arrow is the bundled restart_alt glyph, mirrored for undo. */
@Composable
private fun HistoryButton(redo: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(Dock.Panel.copy(alpha = 0.92f))
            .border(1.dp, Dock.Rule, CircleShape)
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        SymbolsIcon(
            "restart_alt",
            size = 18.dp,
            color = if (enabled) Dock.Ink else Dock.Mid.copy(alpha = 0.35f),
            // The bundled restart_alt glyph turns counter-clockwise (arrow at
            // top-left) = undo; redo is the same glyph mirrored.
            modifier = if (redo) Modifier.graphicsLayer { scaleX = -1f } else Modifier,
        )
    }
}

/** Hamburger glyph drawn with lines: the icon font subset has no "menu". */
@Composable
private fun MenuIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val sw = h * 0.12f
        listOf(0.22f, 0.5f, 0.78f).forEach { f ->
            drawLine(
                color = color,
                start = Offset(w * 0.06f, h * f),
                end = Offset(w * 0.94f, h * f),
                strokeWidth = sw,
                cap = StrokeCap.Round,
            )
        }
    }
}

/** Compact single-line group for the floating align card: caption + pills. */
@Composable
private fun AlignGroup(
    title: String,
    options: List<Pair<String, String>>,
    modifier: Modifier = Modifier,
    onAlign: (String) -> Unit,
) {
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = DockType.bodySm, color = Dock.Mid)
        options.forEach { (value, label) ->
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 32.dp)
                    .clip(Pill)
                    .background(Dock.Sunk)
                    .border(1.dp, Dock.Rule, Pill)
                    .clickable { onAlign(value) },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = DockType.labelMd, color = Dock.Mid)
            }
        }
    }
}

/**
 * "Edit dock" — run a page OUTSIDE the screensaver: the same free-form
 * canvas with the real hosted widgets and, on the Main page, the clock,
 * date and battery items too. Move, resize, add — whatever is set here is
 * exactly what the screensaver renders (both read the same persisted
 * normalized rects).
 *
 * Two switchers sit on top of it (R5-3 / R5-6):
 *  - which page is being edited (Main plus the widget pages),
 *  - which orientation the layout applies to (Portrait / Landscape).
 *
 * With something selected, a quick-align row snaps it to the page edges
 * horizontally (Left / Center / Right) or vertically (Top / Middle / Bottom);
 * free drag and the resize handles still do the fine work.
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
    // True while a drag/resize is in flight: the floating align card hides so it cannot cover the item.
    var interacting by remember { mutableStateOf(false) }
    // Zen: canvas only, no toolbar or page row (portrait and landscape both).
    var zen by remember { mutableStateOf(false) }
    // Align bar: starts as a hamburger pill at the bottom, expands on tap.
    // Any change of selection collapses it again (tap another item, or tap
    // empty canvas -> selection cleared -> pill disappears).
    var alignOpen by remember { mutableStateOf(false) }
    LaunchedEffect(selectedChild) { alignOpen = false }
    var refreshTick by remember { mutableStateOf(0) }

    val editPages = remember(resumeTick) { PagesPrefs.editPageIds(prefs) }
    val pageNum = PagesPrefs.pageNumOf(selectedPageId)
    val pickerRoute = "page_detail/$selectedPageId"

    var canvasRef by remember { mutableStateOf<WidgetCanvasLayout?>(null) }

    // ---- Undo / redo (up to 8 steps each way per page + orientation) ----
    // A snapshot is the rect of every child that can move on this canvas
    // (the Main page's clock/date/battery items, then the four slots). The
    // canvas fires recordCommit after a successful drag drop, resize drop or
    // align; applying a snapshot writes the rects back and re-lays the rail.
    val histories = remember { HashMap<String, LayoutHistory>() }
    var historyTick by remember { mutableStateOf(0) }

    fun historyKeyNow(): String =
        selectedPageId + (if (surfaceLandscape) "_l" else "_p")

    fun layoutSnapshot(): String {
        val rail = canvasRef ?: return ""
        val sb = StringBuilder()
        fun fmt(r: FloatArray?): String =
            if (r == null) "-" else r.joinToString(",") {
                String.format(java.util.Locale.ROOT, "%.4f", it)
            }
        if (selectedPageId == PagesPrefs.ID_MAIN) {
            for (k in MainItems.ALL) {
                sb.append(k).append('=').append(fmt(hostManager.readItemRectFor(rail, k))).append('\n')
            }
        }
        for (slot in 0 until 4) {
            sb.append("slot").append(slot).append('=')
                .append(fmt(hostManager.readSlotRectFor(rail, slot))).append('\n')
        }
        return sb.toString()
    }

    fun applySnapshot(snap: String) {
        val rail = canvasRef ?: return
        for (line in snap.lineSequence()) {
            val i = line.indexOf('=')
            if (i <= 0) continue
            val key = line.substring(0, i)
            val v = line.substring(i + 1)
            if (v == "-") continue
            val p = v.split(",").mapNotNull { it.trim().toFloatOrNull() }
            if (p.size != 4) continue
            if (key.startsWith("slot")) {
                val slot = key.removePrefix("slot").toIntOrNull() ?: continue
                hostManager.persistSlotRectFor(rail, slot, p[0], p[1], p[2], p[3])
            } else {
                hostManager.persistItemRectFor(rail, key, p[0], p[1], p[2], p[3])
            }
        }
        rail.reapply()
    }

    fun recordCommit() {
        val h = histories.getOrPut(historyKeyNow()) { LayoutHistory() }
        val now = layoutSnapshot()
        val prev = h.last
        if (prev == null) {
            h.last = now
            return
        }
        if (prev == now) return
        h.undo.addLast(prev)
        while (h.undo.size > HISTORY_LIMIT) h.undo.removeFirst()
        h.redo.clear()
        h.last = now
        historyTick++
    }

    fun undoLayout() {
        val rail = canvasRef ?: return
        val h = histories[historyKeyNow()] ?: return
        val prev = h.undo.removeLastOrNull() ?: return
        h.last?.let { h.redo.addLast(it) }
        h.last = prev
        applySnapshot(prev)
        historyTick++
    }

    fun redoLayout() {
        val rail = canvasRef ?: return
        val h = histories[historyKeyNow()] ?: return
        val next = h.redo.removeLastOrNull() ?: return
        h.last?.let { h.undo.addLast(it) }
        h.last = next
        applySnapshot(next)
        historyTick++
    }

    // The photo background belongs to the Main page: the view factory inits
    // it (the factory owns the views), these two effects run the cycle.
    val editorSlideshow = remember { mutableStateOf<PhotoSlideshowManager?>(null) }

    /** Quick-align the current selection to the page edges (see AlignRow). */
    fun align(horizontal: String?, vertical: String?, label: String) {
        // No toast: Edit dock stays silent (no notifications at all).
        canvasRef?.alignSelected(horizontal, vertical)
    }

    // Real orientation: the manager used to be told `false` here, so the editor
    // evaluated widget_show_portrait even in landscape (and, with that pref off,
    // showed an empty canvas in both orientations).
    val isLandscape =
        LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // Compact chrome: when the surface being designed is landscape (or the
    // phone is held landscape, which is just as short). One toolbar row, the
    // align controls float over the canvas instead of taking layout height.
    val compact = surfaceLandscape || isLandscape

    // Bindings may have changed while we were away (picker flow or a removal
    // in Widget pages), and the page/scope switchers change which keys the
    // manager reads — full stop/init/start rebinds from prefs each time.
    LaunchedEffect(resumeTick, canvasRef, surfaceLandscape, selectedPageId, refreshTick) {
        canvasRef?.let {
            hostManager.stop()
            hostManager.init(it, surfaceLandscape, editingSurface = true, pageNum = pageNum)
            hostManager.start()
            // Baseline for the undo history of this page + orientation (the
            // init above may already have corrected the stored layout).
            histories.getOrPut(historyKeyNow()) { LayoutHistory() }.last = layoutSnapshot()
        }
    }

    // The photo background belongs to the Main page. The view factory hands
    // the manager over once the views exist, so the effect has to key on the
    // manager as well: keyed on the page alone it ran before the factory and
    // never started the cycle — the Background photos stayed black here.
    val editorBg = editorSlideshow.value
    DisposableEffect(selectedPageId, editorBg) {
        onDispose { editorBg?.stop() }
    }
    LaunchedEffect(selectedPageId, editorBg, resumeTick) {
        val manager = editorBg ?: return@LaunchedEffect
        if (selectedPageId != PagesPrefs.ID_MAIN) {
            manager.stop()
            return@LaunchedEffect
        }
        // Re-read Background settings on every return (they may have changed).
        manager.applyPrefs(scopePrefs)
        if (manager.isEnabled()) manager.start() else manager.stop()
    }

    // What the current selection is (the align card's caption + scope line).
    val selSlot = remember(selectedChild, refreshTick, resumeTick) {
        canvasRef?.slotIndexAt(selectedChild) ?: -1
    }
    val selName = remember(selectedChild, refreshTick) {
        when (canvasRef?.itemKeyAt(selectedChild)) {
            MainItems.CLOCK -> "Clock"
            MainItems.DATE -> "Date"
            MainItems.BATTERY -> "Battery"
            null -> if (selectedChild >= 0) "Widget" else ""
            else -> ""
        }
    }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        // Zen animates: the whole chrome (top bar + page row) grows / shrinks
        // vertically with a fade, so the canvas visibly gains the space
        // instead of the bars disappearing in one frame.
        androidx.compose.animation.AnimatedVisibility(
            visible = !zen,
            enter = androidx.compose.animation.expandVertically(tween(240)) +
                androidx.compose.animation.fadeIn(tween(200)),
            exit = androidx.compose.animation.shrinkVertically(tween(240)) +
                androidx.compose.animation.fadeOut(tween(160)),
        ) {
        // ONE Column inside the AnimatedVisibility: the unscoped
        // AnimatedVisibility does NOT stack its children — with the top bar
        // Row and the page switcher Row as two siblings the page row was laid
        // over the top bar (portrait: Main/Page 2 pills covered back,
        // Portrait/Landscape, zen and +). clipToBounds keeps the chrome from
        // painting over the canvas while it expands/shrinks.
        Column(Modifier.clipToBounds()) {
        // ---- Top bar ----
        // Compact (designing landscape, or the phone held landscape): ONE row
        // carries back, page chips, orientation and add — the canvas gets the
        // height instead of the chrome. Portrait keeps the two-row layout.
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = if (compact) 6.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
        ) {
            CircleIconButton("arrow_back", iconColor = Dock.Ink) { nav.popBackStack() }
            // No title: with the orientation pair, the zen button and the add
            // button the row overflowed a portrait phone and pushed the right
            // hand buttons off screen. The back arrow says where we are.
            if (!compact) {
                Spacer(Modifier.weight(1f))
            } else if (editPages.isNotEmpty()) {
                // Page chips inline, scrollable when the row is narrow
                // (portrait phone while designing the landscape surface).
                Row(
                    Modifier
                        .weight(1f)
                        .clip(Pill)
                        .background(Dock.Sunk)
                        .border(1.dp, Dock.Rule, Pill)
                        .padding(3.dp)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    editPages.forEach { id ->
                        val active = id == selectedPageId
                        Box(
                            Modifier
                                .heightIn(min = 32.dp)
                                .clip(Pill)
                                .background(if (active) Dock.Accent else Dock.Sunk)
                                .clickable {
                                    if (!active) {
                                        selectedPageId = id
                                        selectedChild = -1
                                    }
                                }
                                .padding(horizontal = 12.dp),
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
            } else {
                Spacer(Modifier.weight(1f))
            }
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
            CircleIconButton("bedtime", iconColor = Dock.Ink) { zen = true }
            CircleIconButton("add", iconColor = Dock.Ink) { nav.navigate(pickerRoute) }
        }

        // ---- Page switcher (R5-6): Main first, then the widget pages ----
        // Portrait only — compact folds the chips into the top row.
        if (!compact && editPages.isNotEmpty()) {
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
                            // The dream configures and starts this view; here
                            // nothing did, so displayText stayed "" and onDraw
                            // returned before drawing: an empty box where the
                            // clock should be. Configure it from the same
                            // prefs and start it, exactly like ClockFace does.
                            ClockFaceConfig.apply(
                                clock, scopePrefs,
                                c.resources.getDimension(R.dimen.clock_text_size),
                            )
                            clock.start()
                            MainItems.applyColors(scopePrefs, date, batteryStatus, batteryIcon)
                            // Same visibility rules as the dream, or the
                            // battery row never joins the layout here.
                            MainItems.applyVisibility(scopePrefs, date, batteryStatus, batteryIcon)
                            canvas.reapply()
                            // Photo background: the dream starts it on the
                            // Main page, and so does Edit dock — what he picks
                            // in Background is what he arranges against here.
                            val bgManager = PhotoSlideshowManager.getInstance(c)
                            bgManager.init(
                                root.findViewById<android.widget.ImageView>(R.id.slideshow_front),
                                root.findViewById<android.widget.ImageView>(R.id.slideshow_back),
                                root.findViewById(R.id.scrim_overlay),
                            )
                            bgManager.applyPrefs(scopePrefs)
                            editorSlideshow.value = bgManager
                            canvas.onItemsLaidOut = {
                                MainItems.applySizes(
                                    scopePrefs, canvas, clock, date, batteryStatus, batteryIcon,
                                )
                            }
                        } else {
                            canvas = WidgetCanvasLayout(c, null)
                            host = canvas
                        }
                        canvas.editAlways = true
                        // One "+" only: the toolbar's. The canvas' own floating
                        // plus sat on top of the user's items and collided with
                        // the undo/redo pair.
                        canvas.showAddButton = false
                        canvas.onAddRequest = { nav.navigate(pickerRoute) }
                        canvas.onSelectionChanged = { selectedChild = it }
                        canvas.onInteraction = { interacting = it }
                        canvas.onLayoutCommitted = { recordCommit() }
                        canvasRef = canvas
                        host
                    },
                    modifier = canvasModifier,
                )
            }

            // ---- Quick align: floating card over the canvas ----
            // Overlay, not a row in the page: the canvas height never changes
            // with the selection (it used to jump on every tap), and in
            // landscape the controls cost no vertical space at all. It hides
            // while a drag or resize is in flight so it cannot cover the item.
            // Explicit top-level call: inside the outer Column scope the
            // ColumnScope overload is picked by implicit receiver.
            // ---- Quick align: bottom-centre, hamburger first ----
            // Collapsed it is one 48dp round button with a menu (three lines)
            // icon; tapping it expands the full card above the button. It
            // hides while a drag or resize is in flight and whenever nothing
            // is selected. (No flip to the top any more: the button is small
            // and the user opens the card only when they want it.)
            androidx.compose.animation.AnimatedVisibility(
                visible = selectedChild >= 0 && !interacting,
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(140)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp)
                    .padding(vertical = 12.dp),
            ) {
                if (!alignOpen) {
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Dock.Panel)
                            .border(1.dp, Dock.Rule, CircleShape)
                            .clickable { alignOpen = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        MenuIcon(Dock.Ink, Modifier.size(20.dp))
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(Card12)
                            .background(Dock.Panel.copy(alpha = 0.94f))
                            .border(1.dp, Dock.Rule2, Card12)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            LabelCaps("Align")
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(selName, style = DockType.bodySm, color = Dock.AccentInk)
                                Box(
                                    Modifier
                                        .size(32.dp)
                                        .clip(Pill)
                                        .clickable { alignOpen = false },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    SymbolsIcon("arrow_downward", size = 20.dp, color = Dock.Mid)
                                }
                            }
                        }
                        if (compact) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                AlignGroup(
                                    "H",
                                    listOf("l" to "Left", "c" to "Center", "r" to "Right"),
                                    Modifier.weight(1f),
                                ) {
                                    align(it, null, alignLabel(it))
                                }
                                AlignGroup(
                                    "V",
                                    listOf("t" to "Top", "m" to "Middle", "b" to "Bottom"),
                                    Modifier.weight(1f),
                                ) {
                                    align(null, it, alignLabel(it))
                                }
                            }
                        } else {
                            AlignRow("Horizontal", listOf("l" to "Left", "c" to "Center", "r" to "Right")) {
                                align(it, null, alignLabel(it))
                            }
                            AlignRow("Vertical", listOf("t" to "Top", "m" to "Middle", "b" to "Bottom")) {
                                align(null, it, alignLabel(it))
                            }
                        }
                        if (selSlot >= 0) {
                            val scopeValue = remember(selSlot, refreshTick) {
                                hostManager.widgetScope(selSlot)
                            }
                            Text(
                                "Shows in " + when (scopeValue) {
                                    "p" -> "portrait"
                                    "l" -> "landscape"
                                    else -> "both orientations"
                                } + " · change it on the widget card in Widget pages",
                                style = DockType.bodySm,
                                color = Dock.Mid,
                            )
                        }
                    }
                }
            }

            // Undo / redo: floating pair at the canvas' top-end, visible in
            // zen too (in zen it sits below the exit eye). Order: undo on the
            // left, redo on the right. Disabled at 35% when empty.
            run {
                val undoDepth = remember(historyTick, historyKeyNow()) {
                    histories[historyKeyNow()]?.undo?.size ?: 0
                }
                val redoDepth = remember(historyTick, historyKeyNow()) {
                    histories[historyKeyNow()]?.redo?.size ?: 0
                }
                Row(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 8.dp, top = if (zen) 68.dp else 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // Undo on the left, redo on the right (standard order).
                    HistoryButton(redo = false, enabled = undoDepth > 0) { undoLayout() }
                    HistoryButton(redo = true, enabled = redoDepth > 0) { redoLayout() }
                }
            }

            // Zen exit: the only control left on screen while zen is on.
            androidx.compose.animation.AnimatedVisibility(
                visible = zen,
                enter = fadeIn(tween(220)) +
                    androidx.compose.animation.scaleIn(initialScale = 0.8f, animationSpec = tween(220)),
                exit = fadeOut(tween(140)) +
                    androidx.compose.animation.scaleOut(targetScale = 0.8f, animationSpec = tween(140)),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp),
            ) {
                CircleIconButton("visibility", iconColor = Dock.Ink) { zen = false }
            }
        }

    }

    }
}
