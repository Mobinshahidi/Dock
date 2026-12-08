package com.nousresearch.dock.ui

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Drawable
import android.widget.ImageView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavController
import com.nousresearch.dock.ui.theme.Dock
import com.nousresearch.dock.ui.theme.DockType
import kotlinx.coroutines.delay
import kotlin.math.ceil

private val Card12 = RoundedCornerShape(12.dp)

private data class SlotView(
    val slot: WidgetSlots.Slot,
    val label: String,
    val icon: Drawable?,
)

private data class PendingBind(
    val slot: Int,
    val id: Int,
    val provider: ComponentName,
    val label: String,
)

private data class RemoveTarget(val slot: Int, val label: String)

/**
 * Page Detail — one widget page's three slots: bound cards with size weight
 * (S/M/L), empty states with Add, the in-app picker (installed providers),
 * bind-consent round trip and confirmation dialogs. Byte-for-byte from the
 * Stitch screen "Page Detail — Widgets".
 */
@Composable
fun PageDetailScreen(pageId: String, nav: NavController) {
    val ctx = LocalContext.current
    val pm = ctx.packageManager
    val prefs = remember { PagesPrefs.prefs(ctx) }
    val pageNum = PagesPrefs.pageNumOf(pageId)
    val displayNum = remember(pageId) {
        buildSequence(ctx).firstOrNull { it.id == pageId }?.displayNum ?: pageNum
    }
    // External changes (classic settings, bind consent) refresh on resume.
    val resumeTick = rememberResumeTick()
    // First edit syncs the rail to the redesign's fixed3-slot model.
    remember { WidgetSlots.ensureRail(ctx) }
    var slots by remember(resumeTick) { mutableStateOf(loadSlots(ctx, pageNum)) }
    var guideDismissed by remember {
        mutableStateOf(PagesPrefs.prefs(ctx).getBoolean("page_detail_guide_dismissed", false))
    }
    var snackbar by remember { mutableStateOf<String?>(null) }
    var pickerSlot by remember { mutableStateOf<Int?>(null) }
    var removeTarget by remember { mutableStateOf<RemoveTarget?>(null) }
    var pendingBind by remember { mutableStateOf<PendingBind?>(null) }

    LaunchedEffect(snackbar) {
        if (snackbar != null) {
            delay(2200)
            snackbar = null
        }
    }

    // Assigned below; the consent handler references it through the var so
    // the local function does not have to be declared before the launcher.
    var finalizeBind: (PendingBind) -> Unit = {}

    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val pending = pendingBind
        pendingBind = null
        if (pending == null) return@rememberLauncherForActivityResult
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            finalizeBind(pending)
        } else {
            WidgetSlots.cleanupId(ctx, pending.id)
        }
    }

    finalizeBind = { p ->
        val old = WidgetSlots.read(ctx, pageNum, p.slot)
        if (old.appWidgetId != -1 && old.appWidgetId != p.id) {
            WidgetSlots.cleanupId(ctx, old.appWidgetId)
        }
        WidgetSlots.saveProvider(ctx, pageNum, p.slot, p.provider, p.id)
        slots = loadSlots(ctx, pageNum)
        pickerSlot = null
        snackbar = "${p.label} added to Page $displayNum, slot ${p.slot + 1}"
    }

    fun startBind(slotIndex: Int, info: AppWidgetProviderInfo) {
        val id = WidgetSlots.allocateId(ctx)
        if (id == -1) return
        val label = try {
            info.loadLabel(pm)?.toString() ?: "Widget"
        } catch (e: Exception) {
            "Widget"
        }
        if (WidgetSlots.bindAllowed(ctx, id, info.provider)) {
            finalizeBind(PendingBind(slotIndex, id, info.provider, label))
        } else {
            pendingBind = PendingBind(slotIndex, id, info.provider, label)
            consentLauncher.launch(
                Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            )
        }
    }

    val bound = slots.count { it.slot.provider != null }
    val arrangementText = when {
        bound <= 1 -> "Arrangement follows the number of widgets (1 full card)"
        bound == 2 -> "Arrangement follows the number of widgets (2 stacked cards)"
        else -> "Arrangement follows the number of widgets (3 stacked bands)"
    }

    Box(Modifier.fillMaxWidth().background(Dock.Bg)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 412.dp)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // ---- Header ----
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircleIconButton("arrow_back", iconColor = Dock.Ink) { nav.popBackStack() }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Page $displayNum · Widgets", style = DockType.headlineLg, color = Dock.Ink)
                    Text(
                        "$bound of 3 widgets bound · Display-only when locked",
                        style = DockType.bodySm,
                        color = Dock.Mid,
                    )
                }
            }

            // ---- First-run guide (Q: how do pages / slots work?) ----
            if (!guideDismissed) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Card12)
                        .background(Dock.AccentSoft)
                        .border(1.dp, Dock.Accent, Card12)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SymbolsIcon("info", size = 18.dp, color = Dock.AccentInk)
                        Text("How pages work", style = DockType.titleMd, color = Dock.Ink)
                    }
                    Text(
                        "Each page holds up to 3 widgets, shown side by side while " +
                            "charging. Swipe left or right on the screensaver to move " +
                            "between pages. Clock and Photos are full-screen pages you " +
                            "can include from the Pages list. Auto arrangement follows " +
                            "your widget count — add or remove widgets and the layout " +
                            "follows.",
                        style = DockType.bodySm,
                        color = Dock.Mid,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Row(
                            modifier = Modifier
                                .heightIn(min = 40.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Dock.Accent)
                                .clickable {
                                    prefs.edit()
                                        .putBoolean("page_detail_guide_dismissed", true)
                                        .apply()
                                    guideDismissed = true
                                }
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Got it", style = DockType.labelMd, color = Dock.OnAccent)
                        }
                    }
                }
            }

            // ---- Auto arrangement note + diagram ----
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
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Auto arrangement", style = DockType.titleMd, color = Dock.Ink)
                    Text(arrangementText, style = DockType.bodySm, color = Dock.Mid)
                }
                val bands = if (bound <= 1) 1 else bound
                Column(
                    modifier = Modifier
                        .size(width = 44.dp, height = 64.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Dock.Sunk)
                        .border(1.dp, Dock.Rule2, RoundedCornerShape(4.dp))
                        .padding(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    repeat(bands) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Dock.AccentSoft)
                                .border(1.dp, Dock.Accent, RoundedCornerShape(4.dp))
                        )
                    }
                }
            }

            // ---- Orientation (the classic portrait/landscape switches) ----
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LabelCaps("Orientation")
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Card12)
                        .background(Dock.Panel)
                        .border(1.dp, Dock.Rule, Card12)
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OrientationSwitch(
                        title = "Show in portrait",
                        sub = "Widgets when the phone is upright",
                        key = "widget_show_portrait",
                    )
                    OrientationSwitch(
                        title = "Show in landscape",
                        sub = "Widgets when the phone is turned sideways",
                        key = "widget_show_landscape",
                    )
                }
            }

            // ---- Slots ----
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LabelCaps("Widget slots (max 3)")
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    slots.forEachIndexed { index, view ->
                        if (view.slot.provider == null) {
                            EmptySlotCard(slotNumber = index + 1, onAdd = { pickerSlot = index })
                        } else {
                            BoundSlotCard(
                                view = view,
                                slotNumber = index + 1,
                                onChange = { pickerSlot = index },
                                onRemove = { removeTarget = RemoveTarget(index, view.label) },
                                onSize = { size ->
                                    WidgetSlots.setSize(ctx, pageNum, index, size)
                                    slots = loadSlots(ctx, pageNum)
                                    snackbar = "Slot ${index + 1} weight: " +
                                        when (size) {
                                            "small" -> "Small"
                                            "large" -> "Large"
                                            else -> "Medium"
                                        }
                                },
                            )
                        }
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

    // ---- Widget picker ----
    pickerSlot?.let { slotIndex ->
        val providers = remember(slotIndex) { WidgetSlots.installedProviders(ctx) }
        AlertDialog(
            onDismissRequest = { pickerSlot = null },
            containerColor = Dock.Panel,
            shape = Card12,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Choose widget", style = DockType.titleLg, color = Dock.Ink)
                        Text(
                            "Page $displayNum · Slot ${slotIndex + 1}",
                            style = DockType.bodySm,
                            color = Dock.Mid,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Dock.Sunk)
                            .border(1.dp, Dock.Rule, RoundedCornerShape(999.dp))
                            .clickable { pickerSlot = null },
                        contentAlignment = Alignment.Center,
                    ) {
                        SymbolsIcon("close", size = 18.dp, color = Dock.Mid)
                    }
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (providers.isEmpty()) {
                        Text(
                            "No widgets found on this device",
                            style = DockType.bodySm,
                            color = Dock.Mid,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                    providers.forEach { info ->
                        val label = try {
                            info.loadLabel(pm)?.toString() ?: "Widget"
                        } catch (e: Exception) {
                            "Widget"
                        }
                        val appLabel = try {
                            val ai = pm.getApplicationInfo(info.provider.packageName, 0)
                            pm.getApplicationLabel(ai)?.toString()
                        } catch (e: Exception) {
                            info.provider.packageName
                        }
                        val cells = if (info.minWidth > 0 && info.minHeight > 0) {
                            " · ${ceil(info.minWidth / 72.0).toInt()}×${ceil(info.minHeight / 72.0).toInt()}"
                        } else ""
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .clickable { startBind(slotIndex, info) }
                                .padding(horizontal = 4.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Dock.Sunk)
                                    .border(1.dp, Dock.Rule, RoundedCornerShape(4.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                WidgetGlyph(loadIcon(ctx, info), size = 20.dp)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(label, style = DockType.titleMd, color = Dock.Ink)
                                Text("$appLabel$cells", style = DockType.bodySm, color = Dock.Mid)
                            }
                            SymbolsIcon("add", size = 18.dp, color = Dock.Mid)
                        }
                    }
                }
            },
            confirmButton = {},
        )
    }

    // ---- Remove confirmation ----
    removeTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            containerColor = Dock.Panel,
            shape = Card12,
            title = {
                Text(
                    "Remove ${target.label} from Slot ${target.slot + 1}?",
                    style = DockType.titleLg,
                    color = Dock.Ink,
                )
            },
            text = {
                Text(
                    "This widget will be cleared from Page $displayNum.",
                    style = DockType.bodyMd,
                    color = Dock.Mid,
                )
            },
            confirmButton = {
                DialogAction(label = "Remove", filled = true) {
                    val slot = WidgetSlots.read(ctx, pageNum, target.slot)
                    if (slot.appWidgetId != -1) WidgetSlots.cleanupId(ctx, slot.appWidgetId)
                    WidgetSlots.clear(ctx, pageNum, target.slot)
                    slots = loadSlots(ctx, pageNum)
                    removeTarget = null
                    snackbar =
                        "${target.label} removed from Page $displayNum, slot ${target.slot + 1}"
                }
            },
            dismissButton = {
                DialogAction(label = "Cancel", filled = false) { removeTarget = null }
            },
        )
    }
}

@Composable
private fun OrientationSwitch(title: String, sub: String, key: String) {
    val ctx = LocalContext.current
    val prefs = remember { PagesPrefs.prefs(ctx) }
    var checked by remember { mutableStateOf(prefs.getBoolean(key, true)) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = DockType.titleMd, color = Dock.Ink)
            Text(sub, style = DockType.bodySm, color = Dock.Mid)
        }
        DockSwitch(on = checked) { value ->
            checked = value
            prefs.edit().putBoolean(key, value).apply()
        }
    }
}

@Composable
private fun EmptySlotCard(slotNumber: Int, onAdd: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Card12)
            .background(Dock.Panel)
            .border(1.dp, Dock.Rule, Card12)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Dock.Sunk)
                    .border(1.dp, Dock.Rule, RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.Center,
            ) {
                SymbolsIcon("widgets", size = 24.dp, color = Dock.Mid)
            }
            Column {
                Text("Slot $slotNumber · Empty", style = DockType.titleMd, color = Dock.Ink)
                Text("No widget assigned", style = DockType.bodySm, color = Dock.Mid)
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Dock.Accent)
                .clickable(onClick = onAdd),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SymbolsIcon("add", size = 18.dp, color = Dock.OnAccent)
            Spacer4()
            Text("Add widget", style = DockType.labelMd, color = Dock.OnAccent)
        }
    }
}

@Composable
private fun BoundSlotCard(
    view: SlotView,
    slotNumber: Int,
    onChange: () -> Unit,
    onRemove: () -> Unit,
    onSize: (String) -> Unit,
) {
    val sizeValue = if (view.slot.size in listOf("small", "medium", "large")) view.slot.size else "medium"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Card12)
            .background(Dock.Panel)
            .border(1.dp, Dock.Rule, Card12)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Dock.Sunk)
                    .border(1.dp, Dock.Rule2, RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (view.icon != null) {
                        WidgetGlyph(view.icon, size = 20.dp)
                    } else {
                        SymbolsIcon("widgets", size = 20.dp, color = Dock.AccentInk)
                    }
                    Text(
                        view.label.split(" ").first(),
                        style = DockType.labelMd,
                        color = Dock.Ink,
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "Slot $slotNumber · ${view.label}",
                    style = DockType.titleMd,
                    color = Dock.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "Weight: " + when (sizeValue) {
                        "small" -> "Small"
                        "large" -> "Large"
                        else -> "Medium"
                    },
                    style = DockType.bodySm,
                    color = Dock.Mid,
                )
            }
        }

        // S / M / L weight
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(999.dp))
                .background(Dock.Sunk)
                .border(1.dp, Dock.Rule, RoundedCornerShape(999.dp))
                .padding(4.dp),
        ) {
            listOf("small" to "Small", "medium" to "Medium", "large" to "Large").forEach { (value, label) ->
                val selected = value == sizeValue
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 36.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (selected) Dock.Accent else Dock.Sunk)
                        .clickable { onSize(value) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = DockType.labelMd,
                        color = if (selected) Dock.OnAccent else Dock.Mid,
                    )
                }
            }
        }

        // Change / Remove
        Column {
            Box(Modifier.fillMaxWidth().height(1.dp).background(Dock.Rule))
            Row(
                modifier = Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Dock.Panel)
                        .border(1.dp, Dock.Rule2, RoundedCornerShape(999.dp))
                        .clickable(onClick = onChange),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Change", style = DockType.labelMd, color = Dock.Ink)
                }
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Dock.Sunk)
                        .border(1.dp, Dock.Rule, RoundedCornerShape(999.dp))
                        .clickable(onClick = onRemove)
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Remove", style = DockType.labelMd, color = Dock.AccentInk)
                }
            }
        }
    }
}

@Composable
private fun Spacer4() = Box(Modifier.width(8.dp))

/** Real widget icon through AndroidView (no drawable-painter dependency). */
@Composable
private fun WidgetGlyph(drawable: Drawable?, size: Dp, modifier: Modifier = Modifier) {
    if (drawable == null) {
        SymbolsIcon("widgets", size = size, color = Dock.AccentInk, modifier = modifier)
        return
    }
    AndroidView(
        factory = { context ->
            ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_INSIDE }
        },
        update = { view -> view.setImageDrawable(drawable) },
        modifier = modifier.size(size),
    )
}

private fun loadIcon(
    ctx: android.content.Context,
    info: AppWidgetProviderInfo,
): Drawable? = try {
    info.loadIcon(ctx, ctx.resources.displayMetrics.densityDpi)
} catch (e: Exception) {
    null
}

private fun loadSlots(ctx: android.content.Context, pageNum: Int): List<SlotView> {
    val pm = ctx.packageManager
    return (0 until 3).map { index ->
        val slot = WidgetSlots.read(ctx, pageNum, index)
        val info = if (slot.appWidgetId != -1) {
            WidgetSlots.providerInfo(ctx, slot.appWidgetId)
        } else null
        val label = try {
            info?.loadLabel(pm)?.toString()
        } catch (e: Exception) {
            null
        } ?: slot.provider?.packageName ?: "Widget"
        val icon = try {
            info?.loadIcon(ctx, ctx.resources.displayMetrics.densityDpi)
        } catch (e: Exception) {
            null
        }
        SlotView(slot, label, icon)
    }
}
