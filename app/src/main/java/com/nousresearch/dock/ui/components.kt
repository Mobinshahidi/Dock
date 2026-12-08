package com.nousresearch.dock.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.nousresearch.dock.ui.theme.Dock
import com.nousresearch.dock.ui.theme.DockType

private val CardShape = RoundedCornerShape(12.dp)

/** Small-caps letterspaced section label — the design system's signature. */
@Composable
fun LabelCaps(text: String, color: Color = Dock.Mid, modifier: Modifier = Modifier) {
    Text(text = text.uppercase(), style = DockType.labelCaps, color = color, modifier = modifier)
}

/** Section navigation card: icon + title + state summary + chevron. */
@Composable
fun NavCard(
    icon: String,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(CardShape)
            .background(Dock.Panel)
            .border(1.dp, Dock.Rule, CardShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SymbolsIcon(icon, size = 22.dp, color = Dock.AccentInk)
        Column(Modifier.weight(1f)) {
            Text(title, style = DockType.titleMd, color = Dock.Ink)
            Text(subtitle, style = DockType.bodySm, color = Dock.Mid)
        }
        SymbolsIcon("chevron_right", size = 20.dp, color = Dock.Faint)
    }
}

/** Quick toggle tile: ON = accent border + accent-soft fill, OFF = panel. */
@Composable
fun QuickToggle(
    icon: String,
    label: String,
    on: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val contentColor = if (on) Dock.AccentInk else Dock.Mid
    Column(
        modifier = modifier
            .heightIn(min = 68.dp)
            .clip(CardShape)
            .background(if (on) Dock.AccentSoft else Dock.Panel)
            .border(1.dp, if (on) Dock.Accent else Dock.Rule, CardShape)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SymbolsIcon(icon, size = 18.dp, color = contentColor)
            Text(if (on) "ON" else "OFF", style = DockType.labelMd, color = contentColor)
        }
        Text(label, style = DockType.bodySm, color = Dock.Ink)
    }
}

/** Screen-saver status strip — the #1 setup issue, always visible. */
@Composable
fun StatusStrip(active: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(CardShape)
            .background(Dock.Panel)
            .border(1.dp, Dock.Rule, CardShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SymbolsIcon(
                if (active) "check_circle" else "warning",
                size = 20.dp,
                fill = if (active) 1f else 0f,
                color = Dock.AccentInk,
            )
            Text(
                if (active) "Screen saver: active" else "Not set up as screen saver",
                style = DockType.bodyMd,
                color = Dock.Ink,
            )
        }
        Text(
            if (active) "System settings" else "Set up →",
            style = DockType.labelMd,
            color = Dock.AccentInk,
        )
    }
}

/** Conditional update banner (accent-soft card). */
@Composable
fun UpdateBanner(version: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(CardShape)
            .background(Dock.AccentSoft)
            .border(1.dp, Dock.Accent, CardShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SymbolsIcon("system_update", size = 22.dp, color = Dock.AccentInk)
        Column(Modifier.weight(1f)) {
            Text("Dock $version available", style = DockType.titleMd, color = Dock.Ink)
            Text("Tap to review & update", style = DockType.bodySm, color = Dock.AccentInk)
        }
        SymbolsIcon("chevron_right", size = 20.dp, color = Dock.AccentInk)
    }
}

/** Live feedback bar — every action acknowledged within 300ms. */
@Composable
fun DockSnackbar(message: String?, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        AnimatedVisibility(visible = message != null, enter = fadeIn(), exit = fadeOut()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CardShape)
                    .background(Dock.Sunk)
                    .border(1.dp, Dock.Rule2, CardShape)
                    .clickable(onClick = onDismiss)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    message ?: "",
                    style = DockType.bodyMd,
                    color = Dock.Ink,
                    modifier = Modifier.weight(1f),
                )
                Text("Done", style = DockType.labelMd, color = Dock.AccentInk)
            }
        }
    }
}

/** Primary action button (accent fill, on-accent text, DEFAULT 10px radius). */
@Composable
fun PrimaryButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Dock.Accent)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        Text(label, style = DockType.labelMd, color = Dock.OnAccent)
    }
}

/** Small accent-tinted spacer used between inline icon+text pairs. */
@Composable
fun InlineGap() = Spacer(Modifier.width(4.dp))

/**48dp circular icon button (panel + hairline border). */
@Composable
fun CircleIconButton(
    icon: String,
    modifier: Modifier = Modifier,
    iconColor: Color = Dock.Mid,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(Dock.Panel)
            .border(1.dp, Dock.Rule, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        SymbolsIcon(icon, size = 20.dp, color = iconColor)
    }
}

/** The design's switch:52×32 track,24px thumb, accent ON / sunk OFF. */
@Composable
fun DockSwitch(on: Boolean, modifier: Modifier = Modifier, onCheckedChange: (Boolean) -> Unit) {
    val thumbOffset by animateDpAsState(if (on) 20.dp else 0.dp, label = "thumb")
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = modifier
            .size(width = 52.dp, height = 32.dp)
            .clip(shape)
            .background(if (on) Dock.Accent else Dock.Sunk)
            .border(1.dp, if (on) Dock.Accent else Dock.Rule2, shape)
            .clickable { onCheckedChange(!on) }
            .padding(4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .offset(x = thumbOffset)
                .size(24.dp)
                .clip(CircleShape)
                .background(if (on) Dock.OnAccent else Dock.Mid)
        )
    }
}

/**
 * Increments every time the host activity resumes, so screens can re-read
 * prefs changed while they were backgrounded (system screensaver setup,
 * classic-settings round trips, widget-bind consent dialogs).
 */
@Composable
fun rememberResumeTick(): Int {
    val owner = LocalLifecycleOwner.current
    var tick by remember { mutableStateOf(0) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) tick++
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return tick
}
