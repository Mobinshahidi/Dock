package com.dock.ui

import android.Manifest
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.BatteryManager
import android.provider.Settings as AndroidSettings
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import androidx.preference.PreferenceManager
import com.dock.R
import com.dock.settings.NightMode
import com.dock.update.UpdateChecker
import com.dock.ui.theme.Dock
import com.dock.ui.theme.DockType
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Home — the redesign's dashboard: live preview hero, setup status, quick
 * toggles, conditional update banner, navigation cards. Byte-for-byte from
 * the Stitch screen "Home — Dock Settings".
 */
@Composable
fun HomeScreen(nav: NavController) {
    val ctx = LocalContext.current
    val prefs = remember { PreferenceManager.getDefaultSharedPreferences(ctx) }
    // Local alias so bare getString(...) works inside this composable.
    val getString: (Int) -> String = ctx::getString
    // Re-read everything pref-backed when returning from system screensaver
    // setup or classic settings — no more "close and reopen the app".
    val resumeTick = rememberResumeTick()

    val nightDim = remember(resumeTick) { mutableStateOf(prefs.getBoolean(getString(R.string.pref_key_night_dim), true)) }
    val oled = remember(resumeTick) { mutableStateOf(prefs.getBoolean(getString(R.string.pref_key_oled_mode), false)) }
    val swipe = remember(resumeTick) { mutableStateOf(prefs.getBoolean("swipe_enabled", true)) }
    var snackbarMsg by remember { mutableStateOf<String?>(null) }

    val version = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }
            .getOrNull() ?: ""
    }
    val batteryPct = remember(resumeTick) {
        val sticky = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        if (level >= 0 && scale > 0) level * 100 / scale else -1
    }
    val screensaverActive = remember(resumeTick) {
        val components = AndroidSettings.Secure.getString(
            ctx.contentResolver, "screensaver_components"
        ) ?: ""
        components.contains(ctx.packageName)
    }

    // Ticks every second so the hero clock is actually live.
    val now = remember { mutableStateOf(Calendar.getInstance().timeInMillis) }
    LaunchedEffect(Unit) {
        while (true) {
            now.value = System.currentTimeMillis()
            delay(1000)
        }
    }
    val is24h = prefs.getBoolean(getString(R.string.pref_key_clock_24h), true)
    val timeText = remember(now.value, is24h) {
        SimpleDateFormat(if (is24h) "HH:mm" else "hh:mm a", Locale.getDefault())
            .format(Date(now.value))
    }
    val dateText = remember(now.value) {
        SimpleDateFormat("EEE · MMM d", Locale.getDefault())
            .format(Date(now.value)).uppercase(Locale.getDefault())
    }

    val style = prefs.getString(getString(R.string.pref_key_clock_style), "default") ?: "default"
    val position = prefs.getString(getString(R.string.pref_key_clock_position), "left") ?: "left"
    val fontSize = prefs.getInt(getString(R.string.pref_key_clock_font_size), 100)
    val styleLabel = styleLabel(style)
    val positionLabel = positionLabel(position)

    val updateRelease by produceState<UpdateChecker.Release?>(initialValue = null) {
        val cachedTag = prefs.getString("update_latest_tag", null)
        val cachedApk = prefs.getString("update_latest_apk", null)
        val current = UpdateChecker.currentVersion(ctx)
        if (cachedTag != null && cachedApk != null && UpdateChecker.isNewer(cachedTag, current)) {
            value = UpdateChecker.Release(
                cachedTag, cachedApk,
                prefs.getString("update_latest_notes", "") ?: "", ""
            )
        }
        val last = prefs.getLong("update_last_check_ms", 0L)
        if (prefs.getBoolean("update_auto_check", true) &&
            System.currentTimeMillis() - last > UPDATE_CHECK_INTERVAL_MS
        ) {
            prefs.edit().putLong("update_last_check_ms", System.currentTimeMillis()).apply()
            UpdateChecker.check { result ->
                result.onSuccess { rel ->
                    prefs.edit()
                        .putString("update_latest_tag", rel.tag)
                        .putString("update_latest_apk", rel.apkUrl)
                        .putString("update_latest_notes", rel.notes)
                        .apply()
                    if (UpdateChecker.isNewer(rel.tag, UpdateChecker.currentVersion(ctx))) {
                        value = rel
                    }
                }
            }
        }
    }

    LaunchedEffect(snackbarMsg) {
        if (snackbarMsg != null) {
            delay(2200)
            snackbarMsg = null
        }
    }

    fun toggle(state: MutableState<Boolean>, key: String?, label: String) {
        state.value = !state.value
        if (key != null) prefs.edit().putBoolean(key, state.value).apply()
        snackbarMsg = "$label " + if (state.value) "enabled" else "disabled"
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Dock", style = DockType.headlineLg, color = Dock.Ink)
                    Spacer(Modifier.width(8.dp))
                    Text("v$version", style = DockType.monoSm, color = Dock.Mid)
                }
                // Update-notification permission (POST_NOTIFICATIONS, asked at
                // runtime on Android 13+). Classic settings moved to the footer.
                val notifLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    snackbarMsg = if (granted) "Update notifications enabled"
                    else "Notifications stay off"
                }
                CircleIconButton("notifications") {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        snackbarMsg = "Update notifications enabled"
                    }
                }
            }

            // ---- Hero live preview ----
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LabelCaps("Live preview")
                    Text(
                        "$styleLabel · $positionLabel · $fontSize%",
                        style = DockType.bodySm,
                        color = Dock.Mid,
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 176.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (oled.value) Dock.Oled else Dock.Panel)
                        .border(1.dp, Dock.Rule2, RoundedCornerShape(12.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            SymbolsIcon("bedtime", size = 16.dp, color = Dock.AccentInk)
                            Text(
                                if (oled.value) "OLED true-black preview" else "Dream preview",
                                style = DockType.bodySm,
                                color = Dock.Mid,
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            SymbolsIcon("battery_charging_full", size = 16.dp, color = Dock.AccentInk)
                            Text(
                                if (batteryPct >= 0) "$batteryPct%" else "--",
                                style = DockType.bodySm,
                                color = Dock.AccentInk,
                            )
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // Same renderer as the Clock screen and the screensaver,
                        // so the hero shows the real style, colours and shape (R6-7).
                        ClockFace(prefs, sizeSp = 40f, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(4.dp))
                        Text(dateText, style = DockType.bodySm, color = Dock.Mid)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(width = 24.dp, height = 4.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Dock.Accent)
                        )
                        Box(
                            Modifier
                                .size(4.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Dock.Rule2)
                        )
                        Box(
                            Modifier
                                .size(4.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Dock.Rule2)
                        )
                    }
                }
            }

            // ---- Status strip ----
            StatusStrip(active = screensaverActive) {
                val intent = try {
                    Intent(AndroidSettings.ACTION_DREAM_SETTINGS)
                } catch (e: Exception) {
                    Intent(AndroidSettings.ACTION_SETTINGS)
                }
                runCatching { ctx.startActivity(intent) }
                    .onFailure { snackbarMsg = "Couldn't open screen saver settings" }
            }

            // ---- Quick toggles ----
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LabelCaps("Quick toggles")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickToggle(
                        icon = "brightness_4",
                        label = "Night dim",
                        on = nightDim.value,
                        modifier = Modifier.weight(1f),
                    ) { toggle(nightDim, getString(R.string.pref_key_night_dim), "Night dim") }
                    QuickToggle(
                        icon = "contrast",
                        label = "OLED black",
                        on = oled.value,
                        modifier = Modifier.weight(1f),
                    ) { toggle(oled, getString(R.string.pref_key_oled_mode), "OLED black") }
                    QuickToggle(
                        icon = "swipe",
                        label = "Swipe pages",
                        on = swipe.value,
                        modifier = Modifier.weight(1f),
                    ) { toggle(swipe, "swipe_enabled", "Swipe pages") }
                }

                // ---- App theme (R5-5) ----
                // NightMode reads the classic "App theme" pref on every launch
                // and pins the process to it, so a stored "dark" kept the whole
                // app dark with no way back once the classic settings were
                // retired. The choice lives here now.
                val appTheme = remember(resumeTick) {
                    mutableStateOf(
                        prefs.getString(getString(R.string.pref_key_app_theme), "system") ?: "system"
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "App theme",
                        style = DockType.bodyMd,
                        color = Dock.Ink,
                        modifier = Modifier.weight(1f),
                    )
                    listOf(
                        "system" to "System",
                        "light" to "Light",
                        "dark" to "Dark",
                    ).forEach { (value, label) ->
                        val active = appTheme.value == value
                        Box(
                            Modifier
                                .heightIn(min = 36.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (active) Dock.Accent else Dock.Sunk)
                                .border(
                                    1.dp,
                                    if (active) Dock.Accent else Dock.Rule,
                                    RoundedCornerShape(999.dp),
                                )
                                .clickable {
                                    if (!active) {
                                        appTheme.value = value
                                        prefs.edit()
                                            .putString(getString(R.string.pref_key_app_theme), value)
                                            .apply()
                                        NightMode.apply(ctx)
                                        snackbarMsg = "App theme: $label"
                                    }
                                }
                                .padding(horizontal = 12.dp),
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

            // ---- Update banner (conditional) ----
            updateRelease?.let { rel ->
                UpdateBanner(rel.tag.removePrefix("v")) { nav.navigate(Screen.System.route) }
            }

            // ---- Configure ----
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LabelCaps("Configure")
                NavCard(
                    icon = "drag_indicator",
                    title = "Edit dock",
                    subtitle = "Move, resize and add widgets freely — what you set here is the screensaver",
                ) { nav.navigate("editor") }
                NavCard(
                    icon = "view_carousel",
                    title = "Pages",
                    subtitle = run {
                        val count = PagesPrefs.widgetCount(prefs)
                        buildList {
                            add(if (swipe.value) "Swipe ON" else "Swipe OFF")
                            add("$count widget page${if (count > 1) "s" else ""}")
                            if (PagesPrefs.clockEnabled(prefs)) add("Clock")
                            if (PagesPrefs.photosEnabled(prefs)) add("Photos")
                        }.joinToString(" · ")
                    },
                ) { nav.navigate(Screen.Pages.route) }
                NavCard(
                    icon = "schedule",
                    title = "Clock",
                    subtitle = "$styleLabel · $positionLabel · Per-digit colors & shape",
                ) { nav.navigate(Screen.Clock.route) }
                NavCard(
                    icon = "photo_library",
                    title = "Photos",
                    subtitle = photosSummary(prefs),
                ) { nav.navigate(Screen.Photos.route) }
                NavCard(
                    icon = "widgets",
                    title = "Widget pages",
                    subtitle = run {
                        val count = PagesPrefs.widgetCount(prefs)
                        buildList {
                            add("$count widget page${if (count > 1) "s" else ""}")
                            if (PagesPrefs.clockEnabled(prefs)) add("Clock")
                            if (PagesPrefs.photosEnabled(prefs)) add("Photos")
                        }.joinToString(" · ")
                    },
                ) { nav.navigate("page_detail/${PagesPrefs.firstWidgetId(prefs)}") }
                NavCard(
                    icon = "tune",
                    title = "System",
                    subtitle = systemSummary(prefs, getString),
                ) { nav.navigate(Screen.System.route) }
            }
        }

        DockSnackbar(
            message = snackbarMsg,
            onDismiss = { snackbarMsg = null },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 16.dp)
                .widthIn(max = 380.dp),
        )
    }
}

private fun photosSummary(prefs: android.content.SharedPreferences): String {
    val uris = prefs.getString("slideshow_photo_uris", "") ?: ""
    val count = if (uris.isEmpty()) 0 else uris.split("|").size
    val interval = (prefs.getString("slideshow_interval", "60000") ?: "60000").toLongOrNull() ?: 60000L
    val every = intervalLabel(interval)
    return if (count == 0) "No photos yet · Every $every"
    else "$count photos selected · Every $every"
}

private fun systemSummary(
    prefs: android.content.SharedPreferences,
    getString: (Int) -> String,
): String {
    val theme = prefs.getString(getString(R.string.pref_key_app_theme), "system") ?: "system"
    val themeLabel = when (theme) {
        "light" -> "Light"
        "dark" -> "Dark"
        else -> "System"
    }
    val start = prefs.getString(getString(R.string.pref_key_night_dim_start), "22") ?: "22"
    val end = prefs.getString(getString(R.string.pref_key_night_dim_end), "7") ?: "7"
    return "%s · Night dim %02d:00 → %02d:00".format(themeLabel, start.toIntOrNull() ?: 22, end.toIntOrNull() ?: 7)
}

internal const val UPDATE_CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
