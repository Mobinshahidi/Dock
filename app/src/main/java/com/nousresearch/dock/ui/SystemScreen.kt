package com.nousresearch.dock.ui

import android.app.Activity
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import androidx.preference.PreferenceManager
import com.nousresearch.dock.R
import com.nousresearch.dock.settings.SettingsActivity
import com.nousresearch.dock.ui.theme.Dock
import com.nousresearch.dock.ui.theme.DockType
import com.nousresearch.dock.update.UpdateChecker
import kotlinx.coroutines.delay
import java.io.File

private val Card12 = RoundedCornerShape(12.dp)

private sealed interface UpdateState {
    data object Checking : UpdateState
    data class Available(val release: UpdateChecker.Release) : UpdateState
    data object UpToDate : UpdateState
    data object Offline : UpdateState
}

private val BATTERY_CHECKLIST = listOf(
    "Minute-only clock updates",
    "Freeze minute transition animations",
    "Pause photo slideshow",
    "Cap brightness at 10%",
    "Disable shake accelerometer sensor",
)

private const val ADB_COMMAND = "adb shell settings put secure screensaver_enabled 1"

/**
 * System — appearance, display (OLED, night dim, brightness), battery-saver
 * preset, auto-start guide, updates with changelog dialog, about & privacy.
 * Byte-for-byte from the Stitch "System" screen (+ dialogs from the sheet).
 */
@Composable
fun SystemScreen(nav: NavController) {
    val ctx = LocalContext.current
    val prefs = remember { PreferenceManager.getDefaultSharedPreferences(ctx) }
    val resumeTick = rememberResumeTick()
    val getString: (Int) -> String = ctx::getString

    var theme by remember(resumeTick) {
        mutableStateOf(prefs.getString(getString(R.string.pref_key_app_theme), "system") ?: "system")
    }
    var oled by remember(resumeTick) {
        mutableStateOf(prefs.getBoolean(getString(R.string.pref_key_oled_mode), false))
    }
    var nightDim by remember(resumeTick) {
        mutableStateOf(prefs.getBoolean(getString(R.string.pref_key_night_dim), true))
    }
    var dimStart by remember(resumeTick) {
        mutableStateOf(prefs.getString(getString(R.string.pref_key_night_dim_start), "22") ?: "22")
    }
    var dimEnd by remember(resumeTick) {
        mutableStateOf(prefs.getString(getString(R.string.pref_key_night_dim_end), "7") ?: "7")
    }
    var brightnessPct by remember(resumeTick) {
        val raw = prefs.getFloat(getString(R.string.pref_key_brightness), -1f)
        mutableStateOf(if (raw in 0f..1f) (raw * 100).toInt() else null)
    }
    var batteryPreset by remember(resumeTick) { mutableStateOf(prefs.getBoolean("battery_saver_preset", true)) }
    var autoCheck by remember(resumeTick) { mutableStateOf(prefs.getBoolean("update_auto_check", true)) }

    var updateState by remember { mutableStateOf<UpdateState>(UpdateState.Checking) }
    var retryTick by remember { mutableStateOf(0) }
    var changelogRelease by remember { mutableStateOf<UpdateChecker.Release?>(null) }
    var downloadPct by remember { mutableStateOf(-1) }
    var showAutostart by remember { mutableStateOf(false) }
    var snackbar by remember { mutableStateOf<String?>(null) }

    val version = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }
            .getOrNull() ?: ""
    }

    LaunchedEffect(snackbar) {
        if (snackbar != null) {
            delay(2200)
            snackbar = null
        }
    }

    // ---- Update check (cached first, throttled network when auto-check is on) ----
    LaunchedEffect(autoCheck, resumeTick, retryTick) {
        val current = UpdateChecker.currentVersion(ctx)
        val cachedTag = prefs.getString("update_latest_tag", null)
        val cachedApk = prefs.getString("update_latest_apk", null)
        val cachedNewer = cachedTag != null && cachedApk != null &&
            UpdateChecker.isNewer(cachedTag, current)
        if (cachedNewer) {
            updateState = UpdateState.Available(
                UpdateChecker.Release(
                    cachedTag!!, cachedApk!!,
                    prefs.getString("update_latest_notes", "") ?: "", "",
                )
            )
        }
        if (!autoCheck) {
            if (!cachedNewer) updateState = UpdateState.UpToDate
            return@LaunchedEffect
        }
        updateState = UpdateState.Checking
        val last = prefs.getLong("update_last_check_ms", 0L)
        if (System.currentTimeMillis() - last > UPDATE_CHECK_INTERVAL_MS) {
            prefs.edit().putLong("update_last_check_ms", System.currentTimeMillis()).apply()
            UpdateChecker.check { result ->
                result.onSuccess { rel ->
                    prefs.edit()
                        .putString("update_latest_tag", rel.tag)
                        .putString("update_latest_apk", rel.apkUrl)
                        .putString("update_latest_notes", rel.notes)
                        .apply()
                    updateState = if (UpdateChecker.isNewer(rel.tag, current)) {
                        UpdateState.Available(rel)
                    } else UpdateState.UpToDate
                }
                result.onFailure {
                    updateState = if (cachedNewer) updateState else UpdateState.Offline
                }
            }
        } else if (!cachedNewer) {
            updateState = UpdateState.UpToDate
        }
    }

    fun toast(msg: String) { snackbar = msg }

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
                    Text("System", style = DockType.headlineLg, color = Dock.Ink)
                    Text(
                        "${themeLabel(theme)} · " +
                            (if (nightDim) "Night dim ${dimStart}:00 → ${dimEnd}:00" else "Night dim off"),
                        style = DockType.bodySm,
                        color = Dock.Mid,
                        maxLines = 1,
                    )
                }
            }

            // ---- Appearance ----
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LabelCaps("Appearance")
                    Text(themeLabel(theme), style = DockType.bodySm, color = Dock.AccentInk)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(999.dp))
                        .background(Dock.Sunk)
                        .border(1.dp, Dock.Rule, RoundedCornerShape(999.dp))
                        .padding(4.dp),
                ) {
                    listOf("system" to "System", "light" to "Light", "dark" to "Dark").forEach { (value, label) ->
                        val active = value == theme
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 40.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (active) Dock.Accent else Dock.Sunk)
                                .clickable {
                                    theme = value
                                    prefs.edit()
                                        .putString(getString(R.string.pref_key_app_theme), value)
                                        .apply()
                                    SettingsActivity.applyPersistedNightMode(ctx)
                                    toast("Theme: $label")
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

            // ---- Display ----
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LabelCaps("Display")
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Card12)
                        .background(Dock.Panel)
                        .border(1.dp, Dock.Rule, Card12)
                        .padding(horizontal = 16.dp),
                ) {
                    // OLED
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("OLED true-black", style = DockType.titleMd, color = Dock.Ink)
                            Text(
                                if (oled) "On · True black #000000" else "Off · Charcoal #1e1e1d",
                                style = DockType.bodySm,
                                color = Dock.Mid,
                            )
                        }
                        DockSwitch(on = oled) { value ->
                            oled = value
                            prefs.edit()
                                .putBoolean(getString(R.string.pref_key_oled_mode), value)
                                .apply()
                            toast("OLED true-black " + (if (value) "enabled" else "disabled"))
                        }
                    }
                    Box(Modifier.fillMaxWidth().heightIn(min = 1.dp).background(Dock.Rule))

                    // Night dim
                    Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Night dim", style = DockType.titleMd, color = Dock.Ink)
                                Text(
                                    (if (nightDim) "Active" else "Off") + " · $dimStart:00 → $dimEnd:00",
                                    style = DockType.bodySm,
                                    color = Dock.Mid,
                                )
                            }
                            DockSwitch(on = nightDim) { value ->
                                nightDim = value
                                prefs.edit()
                                    .putBoolean(getString(R.string.pref_key_night_dim), value)
                                    .apply()
                                toast("Night dim " + (if (value) "enabled" else "disabled"))
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            HourPill("Start $dimStart:00") { hour ->
                                val value = String.format(java.util.Locale.US, "%02d", hour)
                                dimStart = value
                                prefs.edit()
                                    .putString(getString(R.string.pref_key_night_dim_start), value)
                                    .apply()
                                toast("Start hour: $value:00")
                            }
                            Text("→", style = DockType.bodySm, color = Dock.Mid)
                            HourPill("End $dimEnd:00") { hour ->
                                val value = String.format(java.util.Locale.US, "%02d", hour)
                                dimEnd = value
                                prefs.edit()
                                    .putString(getString(R.string.pref_key_night_dim_end), value)
                                    .apply()
                                toast("End hour: $value:00")
                            }
                        }
                    }
                    Box(Modifier.fillMaxWidth().heightIn(min = 1.dp).background(Dock.Rule))

                    // Brightness override
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Brightness override", style = DockType.titleMd, color = Dock.Ink)
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    brightnessPct?.let { "$it%" } ?: "Auto",
                                    style = DockType.bodyMd,
                                    color = Dock.AccentInk,
                                )
                                Box(
                                    modifier = Modifier
                                        .heightIn(min = 32.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Dock.Sunk)
                                        .border(1.dp, Dock.Rule, RoundedCornerShape(999.dp))
                                        .clickable {
                                            brightnessPct = null
                                            prefs.edit()
                                                .putFloat(getString(R.string.pref_key_brightness), -1f)
                                                .apply()
                                            toast("Brightness set to Auto")
                                        }
                                        .padding(horizontal = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("Auto", style = DockType.labelMd, color = Dock.Mid)
                                }
                            }
                        }
                        Slider(
                            value = (brightnessPct ?: 50).toFloat(),
                            onValueChange = { brightnessPct = it.toInt() },
                            onValueChangeFinished = {
                                prefs.edit()
                                    .putFloat(
                                        getString(R.string.pref_key_brightness),
                                        (brightnessPct ?: 50) / 100f,
                                    )
                                    .apply()
                            },
                            valueRange = 5f..100f,
                            colors = SliderDefaults.colors(
                                thumbColor = Dock.Accent,
                                activeTrackColor = Dock.Accent,
                                inactiveTrackColor = Dock.Sunk,
                            ),
                        )
                    }
                }
            }

            // ---- Battery ----
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LabelCaps("Battery")
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Card12)
                        .background(Dock.Panel)
                        .border(1.dp, Dock.Rule, Card12)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Battery-saver preset", style = DockType.titleMd, color = Dock.Ink)
                            Text(
                                if (batteryPreset) "Active · Applies while charging overnight"
                                else "Off · Full experience",
                                style = DockType.bodySm,
                                color = Dock.AccentInk,
                            )
                        }
                        DockSwitch(on = batteryPreset) { value ->
                            batteryPreset = value
                            prefs.edit().putBoolean("battery_saver_preset", value).apply()
                            toast("Battery-saver preset " + (if (value) "enabled" else "disabled"))
                        }
                    }
                    if (batteryPreset) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .background(Dock.Sunk)
                                .border(1.dp, Dock.Rule, RoundedCornerShape(4.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            BATTERY_CHECKLIST.forEach { item ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    SymbolsIcon("check", size = 16.dp, color = Dock.AccentInk)
                                    Text(item, style = DockType.bodySm, color = Dock.Mid)
                                }
                            }
                        }
                    }
                }
            }

            // ---- Setup ----
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LabelCaps("Setup")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Card12)
                        .background(Dock.Panel)
                        .border(1.dp, Dock.Rule, Card12)
                        .clickable { showAutostart = true }
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SymbolsIcon("terminal", size = 22.dp, color = Dock.AccentInk)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Auto-start guide", style = DockType.titleMd, color = Dock.Ink)
                        Text(
                            "4 steps + copy-able ADB commands",
                            style = DockType.bodySm,
                            color = Dock.Mid,
                        )
                    }
                    SymbolsIcon("chevron_right", size = 20.dp, color = Dock.Faint)
                }
            }

            // ---- Updates ----
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LabelCaps("Updates")
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Card12)
                        .background(Dock.Panel)
                        .border(1.dp, Dock.Rule, Card12),
                ) {
                    when (val state = updateState) {
                        is UpdateState.Checking -> Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Checking GitHub Releases…", style = DockType.titleMd, color = Dock.Ink)
                                Text("Current: Dock $version", style = DockType.bodySm, color = Dock.Mid)
                            }
                            SpinningIcon()
                        }

                        is UpdateState.Available -> Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    changelogRelease = state.release
                                    downloadPct = -1
                                }
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    "Dock ${state.release.tag} available",
                                    style = DockType.titleMd,
                                    color = Dock.Ink,
                                )
                                Text(
                                    "Tap to review release notes & update",
                                    style = DockType.bodySm,
                                    color = Dock.AccentInk,
                                )
                            }
                            SymbolsIcon("system_update", size = 20.dp, color = Dock.AccentInk)
                        }

                        is UpdateState.UpToDate -> Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("You're up to date", style = DockType.titleMd, color = Dock.Ink)
                                Text("Current: Dock $version", style = DockType.bodySm, color = Dock.Mid)
                            }
                            SymbolsIcon("check_circle", size = 20.dp, color = Dock.AccentInk)
                        }

                        is UpdateState.Offline -> Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    "Offline — couldn't check updates",
                                    style = DockType.titleMd,
                                    color = Dock.Ink,
                                )
                                Text(
                                    "No network connection",
                                    style = DockType.bodySm,
                                    color = Dock.AccentInk,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Dock.Sunk)
                                    .border(1.dp, Dock.Rule2, RoundedCornerShape(999.dp))
                                    .clickable { retryTick++ }
                                    .padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("Retry", style = DockType.labelMd, color = Dock.Ink)
                            }
                        }
                    }
                    Box(Modifier.fillMaxWidth().heightIn(min = 1.dp).background(Dock.Rule))
                    // Auto-check switch
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Auto-check for updates", style = DockType.titleMd, color = Dock.Ink)
                            Text(
                                "Checks GitHub when Settings opens, at most once a day. " +
                                    "Sends nothing but the request itself.",
                                style = DockType.bodySm,
                                color = Dock.Mid,
                            )
                        }
                        DockSwitch(on = autoCheck) { value ->
                            autoCheck = value
                            prefs.edit().putBoolean("update_auto_check", value).apply()
                            toast("Auto-check " + (if (value) "enabled" else "disabled"))
                        }
                    }
                }
            }

            // ---- About ----
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LabelCaps("About")
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Card12)
                        .background(Dock.Panel)
                        .border(1.dp, Dock.Rule, Card12)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Dock", style = DockType.titleMd, color = Dock.Ink)
                        Text(
                            "v$version · Apache 2.0",
                            style = DockType.monoSm,
                            color = Dock.AccentInk,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(Dock.AccentSoft)
                            .border(1.dp, Dock.Accent, RoundedCornerShape(4.dp))
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SymbolsIcon("verified_user", size = 18.dp, color = Dock.AccentInk)
                        Text(
                            "One network call: the update check. No analytics, no identifiers, no tracking.",
                            style = DockType.bodySm,
                            color = Dock.Ink,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .clickable {
                                val repo = getString(R.string.about_repo)
                                val intent = Intent(
                                    Intent.ACTION_VIEW,
                                    android.net.Uri.parse("https://$repo"),
                                )
                                runCatching { ctx.startActivity(intent) }
                                    .onFailure { toast("Couldn't open the repo") }
                            },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("GitHub Releases", style = DockType.bodySm, color = Dock.Mid)
                        Text(
                            getString(R.string.about_repo),
                            style = DockType.monoSm,
                            color = Dock.AccentInk,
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

    // ---- Changelog dialog ----
    changelogRelease?.let { release ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { changelogRelease = null },
            containerColor = Dock.Panel,
            shape = Card12,
            confirmButton = {},
            dismissButton = {},
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "Dock ${release.tag} available",
                                style = DockType.titleLg,
                                color = Dock.Ink,
                            )
                            Text(
                                "GitHub Releases · Signed APK",
                                style = DockType.bodySm,
                                color = Dock.AccentInk,
                            )
                        }
                        SymbolsIcon("system_update", size = 22.dp, color = Dock.AccentInk)
                    }
                    Box(Modifier.fillMaxWidth().heightIn(min = 1.dp).background(Dock.Rule))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "What's new in ${release.tag}:",
                            style = DockType.bodyMd,
                            color = Dock.Ink,
                        )
                        release.notes.lines().forEach { line ->
                            if (line.isNotBlank()) {
                                Text(line, style = DockType.bodyMd, color = Dock.Mid)
                            }
                        }
                    }
                    Box(Modifier.fillMaxWidth().heightIn(min = 1.dp).background(Dock.Rule))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { changelogRelease = null }
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("Later", style = DockType.labelMd, color = Dock.AccentInk)
                        }
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Dock.Accent)
                                .clickable {
                                    if (downloadPct >= 0) return@clickable
                                    downloadPct = 0
                                    val dest = File(ctx.cacheDir, "dock-update.apk")
                                    UpdateChecker.download(
                                        release,
                                        dest,
                                        { pct -> downloadPct = pct },
                                        { result ->
                                            result.onSuccess { apk ->
                                                runCatching {
                                                    ctx.startActivity(
                                                        UpdateChecker.installIntent(ctx, apk)
                                                    )
                                                }.onFailure {
                                                    downloadPct = -1
                                                    snackbar = "Couldn't start the installer"
                                                }
                                            }
                                            result.onFailure {
                                                downloadPct = -1
                                                snackbar = "Download failed — try again"
                                            }
                                        },
                                    )
                                }
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (downloadPct in 0..99) "Update $downloadPct%" else "Update",
                                style = DockType.labelMd,
                                color = Dock.OnAccent,
                            )
                        }
                    }
                }
            },
        )
    }

    // ---- Auto-start guide dialog ----
    if (showAutostart) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showAutostart = false },
            containerColor = Dock.Panel,
            shape = Card12,
            confirmButton = {},
            dismissButton = {},
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Auto-start on charge", style = DockType.titleLg, color = Dock.Ink)
                        Text(
                            "4 steps for reliable bedside activation",
                            style = DockType.bodySm,
                            color = Dock.Mid,
                        )
                    }
                    Box(Modifier.fillMaxWidth().heightIn(min = 1.dp).background(Dock.Rule))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "1. Open Android Display → Screen saver and select Dock.",
                            "2. Set \"When to start\" to While charging.",
                            "3. Disable battery optimization for Dock.",
                            "4. Optional: grant dream permission via ADB below.",
                        ).forEach {
                            Text(it, style = DockType.bodySm, color = Dock.Ink)
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(Dock.Sunk)
                            .border(1.dp, Dock.Rule, RoundedCornerShape(4.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            ADB_COMMAND,
                            style = DockType.monoSm,
                            color = Dock.AccentInk,
                        )
                        Row(
                            modifier = Modifier
                                .align(Alignment.End)
                                .heightIn(min = 36.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Dock.Panel)
                                .border(1.dp, Dock.Rule2, RoundedCornerShape(999.dp))
                                .clickable {
                                    val clipboard =
                                        ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("ADB", ADB_COMMAND))
                                    snackbar = "ADB command copied"
                                }
                                .padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SymbolsIcon("content_copy", size = 16.dp, color = Dock.Ink)
                            Text("Copy ADB", style = DockType.labelMd, color = Dock.Ink)
                        }
                    }
                    Box(Modifier.fillMaxWidth().heightIn(min = 1.dp).background(Dock.Rule))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Dock.Accent)
                                .clickable {
                                    showAutostart = false
                                    val intent = try {
                                        Intent(AndroidSettings.ACTION_DREAM_SETTINGS)
                                    } catch (e: Exception) {
                                        Intent(AndroidSettings.ACTION_SETTINGS)
                                    }
                                    runCatching { ctx.startActivity(intent) }
                                        .onFailure { snackbar = "Couldn't open screen saver settings" }
                                }
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("Open Settings", style = DockType.labelMd, color = Dock.OnAccent)
                        }
                    }
                }
            },
        )
    }
}

private fun themeLabel(theme: String): String = when (theme) {
    "light" -> "Light"
    "dark" -> "Dark"
    else -> "System"
}

@Composable
private fun HourPill(label: String, onPicked: (Int) -> Unit) {
    val ctx = LocalContext.current
    Box(
        modifier = Modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(Dock.Sunk)
            .border(1.dp, Dock.Rule2, RoundedCornerShape(999.dp))
            .clickable {
                val current = label.substringAfter(' ').substringBefore(':').toIntOrNull() ?: 22
                TimePickerDialog(ctx, { _, hour, _ -> onPicked(hour) }, current, 0, true).show()
            }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = DockType.bodySm, color = Dock.Ink)
    }
}

/** Slowly rotating indicator for the "checking" row. */
@Composable
private fun SpinningIcon() {
    val angle = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            angle.animateTo(angle.value + 360f, androidx.compose.animation.core.tween(1200))
        }
    }
    Box(
        Modifier
            .size(20.dp)
            .graphicsLayer { rotationZ = angle.value },
    ) {
        SymbolsIcon("progress_activity", size = 20.dp, color = Dock.AccentInk)
    }
}
