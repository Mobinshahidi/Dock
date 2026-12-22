package com.dock.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavController
import androidx.preference.PreferenceManager
import com.dock.ui.theme.Dock
import com.dock.ui.theme.DockType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import android.widget.ImageView

private val Card12 = RoundedCornerShape(12.dp)

private val INTERVALS = listOf(
    "30000" to "30s",
    "60000" to "1m",
    "300000" to "5m",
    "600000" to "10m",
    "1800000" to "30m",
)

private fun loadThumb(ctx: android.content.Context, uri: Uri, maxPx: Int = 320): Bitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxPx && bounds.outHeight / (sample * 2) >= maxPx) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
} catch (e: Exception) {
    null
}

/**
 * Photos — slideshow master, interval segments, thumbnail grid with add /
 * remove / clear, empty state. Byte-for-byte from the Stitch "Photos" screen.
 */
@Composable
fun PhotosScreen(nav: NavController) {
    val ctx = LocalContext.current
    val prefs = remember { PreferenceManager.getDefaultSharedPreferences(ctx) }
    val resumeTick = rememberResumeTick()

    var enabled by remember(resumeTick) { mutableStateOf(prefs.getBoolean("slideshow_enabled", true)) }
    var interval by remember(resumeTick) {
        mutableStateOf(prefs.getString("slideshow_interval", "60000") ?: "60000")
    }
    var clockOn by remember(resumeTick) {
        mutableStateOf(prefs.getBoolean("photos_clock_enabled", true))
    }
    var clockPos by remember(resumeTick) {
        mutableStateOf(prefs.getString("photos_clock_pos", "bottom-center") ?: "bottom-center")
    }
    var uris by remember(resumeTick) {
        val raw = prefs.getString("slideshow_photo_uris", "") ?: ""
        mutableStateOf(if (raw.isEmpty()) emptyList() else raw.split("|"))
    }
    var bitmaps by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    var snackbar by remember { mutableStateOf<String?>(null) }

    val count = uris.size
    val intervalText = "Every ${intervalLabel(interval.toLongOrNull() ?: 60000L)}"

    LaunchedEffect(snackbar) {
        if (snackbar != null) {
            delay(2200)
            snackbar = null
        }
    }

    // Decode thumbnails off the main thread whenever the set changes.
    LaunchedEffect(uris) {
        bitmaps = withContext(Dispatchers.IO) {
            uris.mapNotNull { u ->
                loadThumb(ctx, Uri.parse(u))?.let { bitmap -> u to bitmap }
            }.toMap()
        }
    }

    fun persist(next: List<String>) {
        uris = next
        prefs.edit().putString("slideshow_photo_uris", next.joinToString("|")).apply()
    }

    val addPhotos = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { picked ->
        if (picked.isNotEmpty()) {
            picked.forEach { uri ->
                try {
                    ctx.contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (e: Exception) {
                    // Some providers don't offer persistable grants — the
                    // slideshow still works while the grant lasts.
                }
            }
            val next = uris + picked.map { it.toString() }.filterNot { it in uris }
            persist(next)
            snackbar = "${next.size} photos selected"
        }
    }

    Box(Modifier.fillMaxSize().background(Dock.Bg)) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxSize()
                .widthIn(max = 412.dp)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // ---- Header ----
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircleIconButton("arrow_back", iconColor = Dock.Ink) { nav.popBackStack() }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Photos", style = DockType.headlineLg, color = Dock.Ink)
                    Text(
                        "$count photo${if (count == 1) "" else "s"} selected · $intervalText",
                        style = DockType.bodySm,
                        color = Dock.Mid,
                        maxLines = 1,
                    )
                }
            }

            // ---- Master switch ----
            SectionPanel {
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
                        Text("Photos slideshow", style = DockType.titleMd, color = Dock.Ink)
                        Text(
                            "$count photo${if (count == 1) "" else "s"} selected",
                            style = DockType.bodySm,
                            color = Dock.Mid,
                        )
                    }
                    DockSwitch(on = enabled) { value ->
                        enabled = value
                        prefs.edit().putBoolean("slideshow_enabled", value).apply()
                        snackbar = if (value) "Photos slideshow enabled" else "Photos slideshow disabled"
                    }
                }
            }

            // ---- Interval ----
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LabelCaps("Interval")
                    Text(intervalText, style = DockType.bodySm, color = Dock.AccentInk)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(999.dp))
                        .background(Dock.Sunk)
                        .border(1.dp, Dock.Rule, RoundedCornerShape(999.dp))
                        .padding(4.dp),
                ) {
                    INTERVALS.forEach { (value, label) ->
                        val active = value == interval
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 40.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (active) Dock.Accent else Dock.Sunk)
                                .clickable {
                                    interval = value
                                    prefs.edit().putString("slideshow_interval", value).apply()
                                    snackbar = "Interval set: $intervalText"
                                },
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

            // ---- Clock on photos ----
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LabelCaps("Clock on photos")
                    Text(
                        if (!clockOn || clockPos == "off") "Off"
                        else clockPos.replace('-', ' ').replaceFirstChar { it.uppercase() },
                        style = DockType.bodySm,
                        color = Dock.AccentInk,
                    )
                }
                SectionPanel {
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
                            Text("Show clock", style = DockType.titleMd, color = Dock.Ink)
                            Text(
                                "A small clock over the photo slideshow",
                                style = DockType.bodySm,
                                color = Dock.Mid,
                            )
                        }
                        DockSwitch(on = clockOn) { value ->
                            clockOn = value
                            prefs.edit().putBoolean("photos_clock_enabled", value).apply()
                            snackbar = if (value) "Clock on photos enabled" else "Clock on photos disabled"
                        }
                    }
                }
                listOf("top" to "Top", "bottom" to "Bottom").forEach { (rowKey, rowLabel) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            rowLabel,
                            style = DockType.bodySm,
                            color = Dock.Mid,
                            modifier = Modifier.width(56.dp),
                        )
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf("left" to "Left", "center" to "Center", "right" to "Right").forEach { (hKey, hLabel) ->
                                val id = "$rowKey-$hKey"
                                val active = clockOn && clockPos == id
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 40.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(if (active) Dock.Accent else Dock.Sunk)
                                        .border(1.dp, Dock.Rule, RoundedCornerShape(999.dp))
                                        .clickable {
                                            clockOn = true
                                            clockPos = id
                                            prefs.edit()
                                                .putBoolean("photos_clock_enabled", true)
                                                .putString("photos_clock_pos", id)
                                                .apply()
                                            snackbar = "Clock: $rowLabel $hLabel".lowercase()
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        hLabel,
                                        style = DockType.labelMd,
                                        color = if (active) Dock.OnAccent else Dock.Mid,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // ---- Selected photos ----
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LabelCaps("Selected photos")
                    if (count > 0) {
                        Box(
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .clickable {
                                    persist(emptyList())
                                    snackbar = "All photos cleared"
                                }
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("Clear all", style = DockType.labelMd, color = Dock.AccentInk)
                        }
                    }
                }

                if (count == 0) {
                    // Empty state
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(Card12)
                            .background(Dock.Panel)
                            .border(1.dp, Dock.Rule, Card12)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SymbolsIcon("add_photo_alternate", size = 36.dp, color = Dock.Mid)
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                "No photos yet — add some",
                                style = DockType.titleMd,
                                color = Dock.Ink,
                            )
                            Text(
                                "Pick photos from your device for the charging slideshow.",
                                style = DockType.bodySm,
                                color = Dock.Mid,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        Row(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Dock.Accent)
                                .clickable { addPhotos.launch(arrayOf("image/*")) }
                                .padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SymbolsIcon("add", size = 18.dp, color = Dock.OnAccent)
                            Text("Add photos", style = DockType.labelMd, color = Dock.OnAccent)
                        }
                    }
                } else {
                    uris.chunked(3).forEach { rowUris ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowUris.forEach { uriStr ->
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Dock.Sunk)
                                        .border(1.dp, Dock.Rule, RoundedCornerShape(4.dp)),
                                ) {
                                    val bmp = bitmaps[uriStr]
                                    if (bmp != null) {
                                        AndroidView(
                                            factory = { context ->
                                                ImageView(context).apply {
                                                    scaleType = ImageView.ScaleType.CENTER_CROP
                                                }
                                            },
                                            update = { view -> view.setImageBitmap(bmp) },
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .size(28.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(Dock.Sunk)
                                            .border(1.dp, Dock.Rule2, RoundedCornerShape(999.dp))
                                            .clickable {
                                                val next = uris - uriStr
                                                persist(next)
                                                snackbar = "${next.size} photos selected"
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        SymbolsIcon("close", size = 16.dp, color = Dock.Ink)
                                    }
                                }
                            }
                            repeat(3 - rowUris.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                    // Add cell
                    Row {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Dock.Panel)
                                .border(1.dp, Dock.Rule2, RoundedCornerShape(4.dp))
                                .clickable { addPhotos.launch(arrayOf("image/*")) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                SymbolsIcon("add", size = 24.dp, color = Dock.AccentInk)
                                Text("Add", style = DockType.labelMd, color = Dock.AccentInk)
                            }
                        }
                        Spacer(Modifier.weight(2f))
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
}

/** Panel card wrapper shared by the Photos screen. */
@Composable
private fun SectionPanel(content: @Composable () -> Unit) {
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
