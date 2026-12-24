package com.dock.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.dock.ui.theme.Dock
import com.dock.ui.theme.DockType
import kotlinx.coroutines.delay

private val Card12 = RoundedCornerShape(12.dp)

private data class Confirm(
    val title: String,
    val body: String,
    val onConfirm: () -> Unit,
)

/**
 * Pages — swipe master switch, total page count (1–4, the Main page
 * included), the live sequence list (reorder / remove), landing-page
 * selector and the swipe-order preview.
 *
 * The Main page is always there and always first: it cannot be removed,
 * excluded or moved, so its row is locked. Widget pages are added and
 * dropped from the end (w4, then w3, then w2).
 */
@Composable
fun PagesScreen(nav: NavController) {
    val ctx = LocalContext.current
    val prefs = remember { PagesPrefs.prefs(ctx) }
    // External changes (classic settings round trips) refresh on resume.
    val resumeTick = rememberResumeTick()
    var sequence by remember(resumeTick) { mutableStateOf(buildSequence(ctx)) }
    var swipe by remember(resumeTick) { mutableStateOf(PagesPrefs.swipeEnabled(prefs)) }
    var landing by remember(resumeTick) { mutableStateOf(PagesPrefs.landingPageId(prefs)) }
    var snackbar by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }

    LaunchedEffect(snackbar) {
        if (snackbar != null) {
            delay(2200)
            snackbar = null
        }
    }

    fun refresh() {
        sequence = buildSequence(ctx)
        landing = PagesPrefs.landingPageId(prefs)
    }

    fun toast(msg: String) {
        snackbar = msg
    }

    val totalPages = sequence.size
    val widgetCount = sequence.count { it.kind == PageSpec.Kind.WIDGETS }

    fun persistOrder(newOrder: List<String>) {
        PagesPrefs.saveOrder(prefs, newOrder)
        refresh()
    }

    fun removeWidgetPage(id: String) {
        val order = PagesPrefs.order(prefs).filterNot { it == id }
        PagesPrefs.saveOrder(prefs, order)
        (0 until 4).forEach { WidgetSlots.clear(ctx, PagesPrefs.pageNumOf(id), it) }
        refresh()
        toast("Widget page removed")
    }

    /** Total pages 1–4: raising adds w2..w4, lowering drops them from the end. */
    fun changeCount(target: Int) {
        if (target == totalPages) return
        val order = PagesPrefs.order(prefs).toMutableList()
        if (target > totalPages) {
            val used = order.filter { it.startsWith("w") }.toMutableSet()
            while (order.size < target) {
                val next = (2..4).firstOrNull { "w$it" !in used } ?: break
                used.add("w$next")
                order.add("w$next")
            }
            persistOrder(order)
            toast("$target page${if (target > 1) "s" else ""}")
            return
        }
        // Lowering: the widget page with the highest number goes first.
        val toRemove = order.filter { it.startsWith("w") }
            .sortedByDescending { PagesPrefs.pageNumOf(it) }
            .take(totalPages - target)
        fun doLower() {
            persistOrder(order.filterNot { it in toRemove })
            toRemove.forEach { id ->
                (0 until 4).forEach { WidgetSlots.clear(ctx, PagesPrefs.pageNumOf(id), it) }
            }
            toast("$target page${if (target > 1) "s" else ""}")
        }
        val firstBound = toRemove.firstOrNull {
            WidgetSlots.boundCount(ctx, PagesPrefs.pageNumOf(it)) > 0
        }
        if (firstBound != null) {
            val num = PagesPrefs.pageNumOf(firstBound)
            val bound = WidgetSlots.boundCount(ctx, num)
            confirm = Confirm(
                title = "Remove widgets from Page $num?",
                body = "Lowering to $target page${if (target > 1) "s" else ""} removes " +
                    "$bound widget${if (bound > 1) "s" else ""} on Page $num.",
                onConfirm = ::doLower,
            )
        } else {
            doLower()
        }
    }

    Box(Modifier.fillMaxSize().background(Dock.Bg)) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxHeight()
                .widthIn(max = 412.dp)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // ---- Header ----
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircleIconButton("arrow_back", iconColor = Dock.Ink) { nav.popBackStack() }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Pages", style = DockType.headlineLg, color = Dock.Ink)
                    Text(
                        "One Main page with the clock and widgets, plus optional widget-only pages.",
                        style = DockType.bodySm,
                        color = Dock.Mid,
                    )
                }
            }

            // ---- Master swipe switch ----
            SectionCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("Swipe between pages", style = DockType.titleMd, color = Dock.Ink)
                        Text(
                            if (swipe) "Enabled · Swipe left/right while charging"
                            else "Disabled · Single landing page only",
                            style = DockType.bodySm,
                            color = Dock.Mid,
                        )
                    }
                    DockSwitch(on = swipe) { value ->
                        swipe = value
                        prefs.edit().putBoolean(PagesPrefs.KEY_SWIPE, value).apply()
                        toast(if (value) "Swipe between pages enabled" else "Single landing page mode")
                    }
                }
            }

            // ---- Total page count (Main + widget pages, 1–4) ----
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LabelCaps("Pages")
                    Text(
                        "$totalPages of 4 · $widgetCount widget page" +
                            if (widgetCount == 1) "" else "s",
                        style = DockType.bodySm,
                        color = Dock.AccentInk,
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(999.dp))
                        .background(Dock.Sunk)
                        .border(1.dp, Dock.Rule, RoundedCornerShape(999.dp))
                        .padding(4.dp),
                ) {
                    (1..4).forEach { n ->
                        val selected = n == totalPages
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 40.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (selected) Dock.Accent else Dock.Sunk)
                                .clickable { if (!selected) changeCount(n) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                n.toString(),
                                style = DockType.labelMd,
                                color = if (selected) Dock.OnAccent else Dock.Mid,
                            )
                        }
                    }
                }
                Text(
                    "1 is the Main page only. Extra pages hold widgets and are added or " +
                        "removed from the end.",
                    style = DockType.bodySm,
                    color = Dock.Mid,
                )
            }

            if (swipe) {
                // ---- Page sequence ----
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        LabelCaps("Page sequence")
                        Text(
                            "$totalPages page${if (totalPages > 1) "s" else ""} in order",
                            style = DockType.bodySm,
                            color = Dock.Mid,
                        )
                    }
                    sequence.forEachIndexed { index, page ->
                        if (page.kind == PageSpec.Kind.MAIN) {
                            // Locked: the Main page cannot be moved, removed
                            // or excluded — it is page 1 by definition.
                            MainSequenceCard(
                                summary = page.summary,
                                onOpen = { nav.navigate("page_detail/${page.id}") },
                            )
                        } else {
                            SequenceCard(
                                page = page,
                                index = index,
                                total = sequence.size,
                                canMoveUp = index > 1,
                                canMoveDown = index < sequence.size - 1,
                                onMove = { dir ->
                                    val order = PagesPrefs.order(prefs).toMutableList()
                                    val a = order.indexOf(page.id)
                                    val b = a + dir
                                    if (a in order.indices && b in order.indices &&
                                        order[b] != PagesPrefs.ID_MAIN
                                    ) {
                                        val tmp = order[a]
                                        order[a] = order[b]
                                        order[b] = tmp
                                        persistOrder(order)
                                        toast("Page order updated")
                                    }
                                },
                                onRemove = {
                                    val bound = WidgetSlots.boundCount(
                                        ctx, PagesPrefs.pageNumOf(page.id),
                                    )
                                    if (bound > 0) {
                                        confirm = Confirm(
                                            title = "Remove ${page.name}?",
                                            body = "This page has $bound bound widget" +
                                                (if (bound > 1) "s" else "") +
                                                ". Removing it clears those bindings.",
                                            onConfirm = { removeWidgetPage(page.id) },
                                        )
                                    } else {
                                        removeWidgetPage(page.id)
                                    }
                                },
                                onOpen = if (widgetCount > 1) {
                                    { nav.navigate("page_detail/${page.id}") }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }

                // ---- Live swipe order ----
                PreviewStrip(sequence)
            }

            // ---- Main screen — selectable whether or not swipe is on (R5-2) ----
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LabelCaps("Main screen")
                Text(
                    if (swipe) {
                        "The screensaver opens on this page. You can still swipe to the others while charging."
                    } else {
                        "Swipe is off. Dock shows only this page while charging."
                    },
                    style = DockType.bodySm,
                    color = Dock.Mid,
                )
                    sequence.forEach { page ->
                        val active = page.id == landing
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 60.dp)
                                .clip(Card12)
                                .background(if (active) Dock.AccentSoft else Dock.Panel)
                                .border(1.dp, if (active) Dock.Accent else Dock.Rule, Card12)
                                .clickable {
                                    landing = page.id
                                    PagesPrefs.setLanding(prefs, page.id)
                                    toast("Landing page updated")
                                }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SymbolsIcon(
                                page.icon,
                                size = 20.dp,
                                color = if (active) Dock.AccentInk else Dock.Mid,
                            )
                            Column(Modifier.weight(1f)) {
                                Text(page.name, style = DockType.titleMd, color = Dock.Ink)
                                Text(page.summary, style = DockType.bodySm, color = Dock.Mid)
                            }
                            SymbolsIcon(
                                if (active) "radio_button_checked" else "radio_button_unchecked",
                                size = 20.dp,
                                color = if (active) Dock.AccentInk else Dock.Mid,
                            )
                        }
                    }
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

    confirm?.let { c ->
        ConfirmDialog(
            title = c.title,
            body = c.body,
            onDismiss = { confirm = null },
            onConfirm = {
                confirm = null
                c.onConfirm()
            },
        )
    }
}

/** Panel card wrapper (border rule, radius 12). */
@Composable
private fun SectionCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Card12)
            .background(Dock.Panel)
            .border(1.dp, Dock.Rule, Card12)
            .padding(horizontal = 16.dp),
    ) {
        content()
    }
}

/** The locked Main page row: no move buttons, no remove, opens Page Detail. */
@Composable
private fun MainSequenceCard(summary: String, onOpen: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Card12)
            .background(Dock.Panel)
            .border(1.dp, Dock.Rule, Card12)
            .clickable(onClick = onOpen)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SymbolsIcon("schedule", size = 18.dp, color = Dock.AccentInk)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Main page", style = DockType.titleMd, color = Dock.Ink, maxLines = 1)
                LockPill()
            }
            Text(
                "$summary · Tap to edit its widgets",
                style = DockType.bodySm,
                color = Dock.Mid,
            )
        }
        SymbolsIcon("chevron_right", size = 18.dp, color = Dock.Mid)
    }
}

@Composable
private fun LockPill() {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Dock.Sunk)
            .border(1.dp, Dock.Rule, RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text("Page 1", style = DockType.labelMd, color = Dock.Mid)
    }
}

@Composable
private fun SequenceCard(
    page: PageSpec,
    index: Int,
    total: Int,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
    onOpen: (() -> Unit)?,
    ) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Card12)
            .background(Dock.Panel)
            .border(1.dp, Dock.Rule, Card12)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Move up / down (never past the locked Main page at index 0)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            MoveButton("arrow_upward", disabled = !canMoveUp) { onMove(-1) }
            MoveButton("arrow_downward", disabled = !canMoveDown) { onMove(1) }
        }

        // Title + summary. With a single widget page the edit entry point
        // is the Home "Widget pages" card — no duplicate tap target here.
        Column(
            modifier = Modifier
                .weight(1f)
                .then(
                    if (onOpen != null) Modifier.clickable(onClick = onOpen)
                    else Modifier
                ),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SymbolsIcon(page.icon, size = 18.dp, color = Dock.AccentInk)
                Text(
                    page.name,
                    style = DockType.titleMd,
                    color = Dock.Ink,
                    maxLines = 1,
                )
            }
            Text(
                if (onOpen != null) "${page.summary} · Tap to edit" else page.summary,
                style = DockType.bodySm,
                color = if (page.summary == "Empty") Dock.AccentInk else Dock.Mid,
            )
        }

        // Right control: remove the page (never the Main page)
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Dock.Sunk)
                .border(1.dp, Dock.Rule, RoundedCornerShape(999.dp))
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            SymbolsIcon("close", size = 18.dp, color = Dock.Mid)
        }
    }
}

@Composable
private fun MoveButton(icon: String, disabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(width = 32.dp, height = 24.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(Dock.Sunk)
            .border(1.dp, Dock.Rule, RoundedCornerShape(4.dp))
            .alpha(if (disabled) 0.3f else 1f)
            .then(if (disabled) Modifier else Modifier.clickable(onClick = onClick)),
        contentAlignment = Alignment.Center,
    ) {
        SymbolsIcon(icon, size = 16.dp, color = Dock.Mid)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PreviewStrip(pages: List<PageSpec>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LabelCaps("Live swipe order")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Card12)
                .background(Dock.Sunk)
                .border(1.dp, Dock.Rule, Card12)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                pages.forEachIndexed { idx, page ->
                    val shortName = when {
                        page.kind == PageSpec.Kind.MAIN -> "Main"
                        page.kind == PageSpec.Kind.WIDGETS -> "Widgets ${page.displayNum}"
                        else -> page.name
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (idx == 0) Dock.AccentSoft else Dock.Panel)
                            .border(
                                1.dp,
                                if (idx == 0) Dock.Accent else Dock.Rule,
                                RoundedCornerShape(999.dp),
                            )
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SymbolsIcon(
                            page.icon,
                            size = 14.dp,
                            color = if (idx == 0) Dock.AccentInk else Dock.Mid,
                        )
                        Text(
                            shortName,
                            style = DockType.labelMd,
                            color = if (idx == 0) Dock.AccentInk else Dock.Mid,
                        )
                    }
                    if (idx < pages.size - 1) {
                        Text("→", style = DockType.bodySm, color = Dock.Mid)
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                pages.forEachIndexed { idx, _ ->
                    Box(
                        Modifier
                            .size(width = if (idx == 0) 24.dp else 4.dp, height = 4.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (idx == 0) Dock.Accent else Dock.Rule2)
                    )
                }
            }
        }
    }
}

@Composable
private fun ConfirmDialog(title: String, body: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Dock.Panel,
        titleContentColor = Dock.Ink,
        textContentColor = Dock.Mid,
        shape = Card12,
        title = { Text(title, style = DockType.titleLg, color = Dock.Ink) },
        text = { Text(body, style = DockType.bodyMd, color = Dock.Mid) },
        confirmButton = {
            DialogAction(label = "Remove", filled = true, onClick = onConfirm)
        },
        dismissButton = {
            DialogAction(label = "Cancel", filled = false, onClick = onDismiss)
        },
    )
}

/** Design dialog action: pill button — Cancel = text, Remove = sunk fill. */
@Composable
fun DialogAction(label: String, filled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(if (filled) Dock.Sunk else Dock.Panel)
            .then(
                if (filled) Modifier.border(1.dp, Dock.Rule2, RoundedCornerShape(999.dp))
                else Modifier
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = DockType.labelMd,
            color = if (filled) Dock.AccentInk else Dock.Mid,
        )
    }
}
