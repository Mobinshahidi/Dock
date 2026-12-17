package com.mobinshahidi.dock.dream

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.content.res.Resources
import android.net.Uri
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.service.dreams.DreamService
import android.view.LayoutInflater
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.preference.PreferenceManager
import androidx.viewpager2.widget.ViewPager2
import com.mobinshahidi.dock.R
import com.mobinshahidi.dock.dream.pages.ClockPage
import com.mobinshahidi.dock.dream.pages.DreamPage
import com.mobinshahidi.dock.dream.pages.PhotosPage
import com.mobinshahidi.dock.dream.pages.ViewListAdapter
import com.mobinshahidi.dock.ui.PagesPrefs
import com.mobinshahidi.dock.ui.DIGIT_ELS
import com.mobinshahidi.dock.ui.parseDigitColors
import com.mobinshahidi.dock.ui.parseShapeMap
import com.mobinshahidi.dock.dream.pages.WidgetsPage
import com.mobinshahidi.dock.slideshow.PhotoSlideshowManager
import com.mobinshahidi.dock.widget.WidgetHostManager
import java.util.Calendar
import kotlin.math.sqrt

/**
 * Dock dream service — the charging screensaver.
 *
 * Three full-screen pages swiped sideways: Widgets, Photos, Clock.
 * The dream is interactive so swipes reach the pages; a double-tap on the
 * Photos or Clock page wakes the device.
 *
 * The system handles auto-launch when charging (user selects Dock
 * in Settings → Display → Screen saver → While charging).
 *
 * Interactive paging idea ported from sharkusmanch/perch (fork of Dock).
 */
class DockDreamService : DreamService() {

    private lateinit var prefs: SharedPreferences

    private var root: DreamRootLayout? = null
    private var pager: ViewPager2? = null
    private var pages: List<DreamPage> = emptyList()
    private var clockPage: ClockPage? = null
    // Positions in the built sequence (-1 when the page is excluded).
    private var widgetsPageIndex = 0
    private var clockPageIndex = -1
    private var dreaming = false

    // Battery overlay (lives on the root, above the pager, so it does not move with swipes)
    private lateinit var batteryStatus: TextView

    // Clock views — live on the Clock page
    private lateinit var clockContainer: LinearLayout
    private lateinit var clockDisplay: AnimatedClockView
    private lateinit var dateDisplay: android.widget.TextClock

    // Battery receiver
    private var batteryReceiver: BroadcastReceiver? = null

    // Resources for the orientation actually being displayed (the dream can be
    // built against a forced orientation, so base dimens must come from here,
    // not the possibly-mismatched default resources).
    private lateinit var displayResources: Resources

    // Shake / accelerometer
    private var sensorManager: SensorManager? = null
    private var lastShakeTriggerMs = 0L

    private val shakeListener = object : SensorEventListener {
        private val SHAKE_THRESHOLD = 12f
        override fun onSensorChanged(event: SensorEvent) {
            if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return
            val x = event.values[0]
            val y = event.values[1]
            val z = event.values[2]
            val gForce = sqrt(x * x + y * y + z * z) - SensorManager.GRAVITY_EARTH
            if (gForce <= SHAKE_THRESHOLD) return
            // Debounce so a single shake fires one spring, but sustained shaking
            // keeps re-triggering (onShake restarts the wobble each time).
            val now = System.currentTimeMillis()
            if (now - lastShakeTriggerMs < 250) return
            lastShakeTriggerMs = now
            // Only worth wobbling when the clock page is the one showing.
            if (pager?.currentItem == clockPageIndex && ::clockDisplay.isInitialized) {
                val g = SensorManager.GRAVITY_EARTH
                clockDisplay.onShake(x / g, y / g)
            }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    // Managers (lazy — Service context not valid during construction)
    private lateinit var slideshowManager: PhotoSlideshowManager
    private lateinit var widgetHostManager: WidgetHostManager

    private val pageCallback = object : ViewPager2.OnPageChangeCallback() {
        private var current = -1

        override fun onPageSelected(position: Int) {
            if (position == current) return
            pages.getOrNull(current)?.pause()
            pages.getOrNull(position)?.resume()
            current = position
            prefs.edit().putInt(KEY_LAST_PAGE, position).apply()
        }

        fun reset() {
            current = -1
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Interactive so swipes reach the pager; exit is a double-tap
        // (see DreamRootLayout) on the Photos / Clock pages.
        setInteractive(true)
        setFullscreen(true)
        setScreenBright(false)
        applySystemUiFlags()

        prefs = PreferenceManager.getDefaultSharedPreferences(this)
        buildContent(currentPhysicalOrientation())
    }

    /**
     * Called when the device orientation changes while the dream is
     * running (e.g. user rotates the phone). Tears down the pages and
     * rebuilds them for the new orientation.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)

        // The system can deliver this before onAttachedToWindow() has ever
        // run (initial dream-window launch), or after the dream window has
        // gone. There is nothing to rebuild then.
        if (root == null || window == null) return

        if (dreaming) stopPages()
        // newConfig is the system's authoritative orientation for this
        // genuine rotation event — no need to re-derive via windowManager.
        buildContent(newConfig.orientation)
        if (dreaming) {
            pages.forEach { it.attach() }
            loadModuleStates()
            applyClockPosition()
            applyClockCustomization()
            registerBatteryReceiver()
            startPages()
        }
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        dreaming = true
        // Managers need their views before the module toggles run.
        pages.forEach { it.attach() }
        loadModuleStates()
        applyClockPosition()
        applyClockCustomization()
        registerSensor()
        registerBatteryReceiver()
        startDimScheduler()
        startPages()
    }

    override fun onDreamingStopped() {
        super.onDreamingStopped()
        dreaming = false
        stopPages()
        unregisterSensor()
        unregisterBatteryReceiver()
        stopDimScheduler()
    }

    /** Hide system bars for an immersive dream experience. */
    private fun applySystemUiFlags() {
        val decor = window?.decorView ?: return
        decor.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            )
        // The legacy flags are not always honoured by the DreamActivity
        // wrapper: the status bar stayed up and its alarm indicator drew over
        // the screensaver (R4-3, the small clock icon top-right). Ask for the
        // bars to be hidden explicitly as well.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            window?.setDecorFitsSystemWindows(false)
            val types = android.view.WindowInsets.Type.statusBars() or
                android.view.WindowInsets.Type.navigationBars()
            window?.insetsController?.apply {
                hide(types)
                systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }

    /**
     * Detects the physical display rotation directly.  The system
     * DreamActivity wrapper can report a stale/fixed orientation
     * that doesn't match how the device is actually held.
     */
    private fun currentPhysicalOrientation(): Int {
        val display = (getSystemService(WINDOW_SERVICE) as? WindowManager)?.defaultDisplay
            ?: return resources.configuration.orientation
        return when (display.rotation) {
            Surface.ROTATION_90, Surface.ROTATION_270 -> Configuration.ORIENTATION_LANDSCAPE
            else -> Configuration.ORIENTATION_PORTRAIT
        }
    }

    /**
     * Inflates the root (pager + battery overlay) and builds the three pages
     * against the layout matching [forceOrientation] (or the physical one).
     */
    private fun buildContent(forceOrientation: Int? = null) {
        val actualOrientation = forceOrientation ?: currentPhysicalOrientation()
        val displayContext = if (resources.configuration.orientation != actualOrientation) {
            val config = Configuration(resources.configuration).apply {
                orientation = actualOrientation
            }
            createConfigurationContext(config)
        } else {
            this
        }
        displayResources = displayContext.resources
        val view = LayoutInflater.from(displayContext).inflate(R.layout.dream_dock, null)
        setContentView(view)

        root = findViewById(R.id.dream_root)
        val pager = findViewById<ViewPager2>(R.id.dream_pager)
        this.pager = pager
        batteryStatus = findViewById(R.id.battery_status)

        val isLandscape = actualOrientation == Configuration.ORIENTATION_LANDSCAPE

        // Sequence comes from the Pages settings: order + include flags decide
        // which of the three real page types the dream shows. Only the first
        // widget page renders for now — extra widget pages land with the
        // dream phase.
        val order = PagesPrefs.order(prefs)
        val built = ArrayList<DreamPage>(order.size)
        order.forEach { id ->
            when (id) {
                PagesPrefs.ID_CLOCK ->
                    if (PagesPrefs.clockEnabled(prefs)) built.add(ClockPage(displayContext))
                PagesPrefs.ID_PHOTOS ->
                    if (PagesPrefs.photosEnabled(prefs) &&
                        prefs.getBoolean("slideshow_enabled", true)
                    ) built.add(PhotosPage(displayContext))
                // Every widget page renders with its own bindings and layout
                // (R5-6); the singleton host manager rebinds to whichever
                // page is actually on screen.
                else -> built.add(
                    WidgetsPage(displayContext, isLandscape, PagesPrefs.pageNumOf(id)),
                )
            }
        }
        if (built.isEmpty()) built.add(WidgetsPage(displayContext, isLandscape))
        pages = built
        widgetsPageIndex = built.indexOfFirst { it is WidgetsPage }
        clockPageIndex = built.indexOfFirst { it is ClockPage }
        clockPage = built.getOrNull(clockPageIndex) as? ClockPage
        clockPage?.let {
            clockContainer = it.clockContainer
            clockDisplay = it.clockDisplay
            dateDisplay = it.dateDisplay
        }

        slideshowManager = PhotoSlideshowManager.getInstance(this)
        widgetHostManager = WidgetHostManager.getInstance(this)

        pager.adapter = ViewListAdapter(built.map { it.view })
        // Keep every page alive so a swipe never rebuilds widgets or photos.
        pager.offscreenPageLimit = (built.size - 1).coerceAtLeast(1)

        // Widgets handle their own taps, so the exit gesture is left off that page.
        root?.onDoubleTap = { if (pager.currentItem != widgetsPageIndex) wakeUp() }

        applyBackgroundColor()
        applyBrightnessOverride()
    }

    private fun startPages() {
        val pager = pager ?: return
        if (pages.isEmpty()) return
        // Swipe master switch from the Pages settings: it gates whether the
        // user can move between pages, never which page the screensaver opens
        // on — that is the landing ("Main screen") choice, which used to be
        // ignored while swipe was on.
        pager.isUserInputEnabled = PagesPrefs.swipeEnabled(prefs)
        val target = landingIndex().coerceAtLeast(0)
        pager.setCurrentItem(target, false)
        pageCallback.reset()
        pager.registerOnPageChangeCallback(pageCallback)
        // Registering does not report the page already showing.
        pageCallback.onPageSelected(target)
    }

    /**
     * Maps the landing-page pref id onto the built page list, and refuses to
     * open on a page that would render nothing: with the per-orientation
     * widget toggle off, the widgets page is blank in that orientation, which
     * is how the screensaver ended up showing a black screen.
     */
    private fun landingIndex(): Int {
        val wanted = when (PagesPrefs.landingPageId(prefs)) {
            PagesPrefs.ID_CLOCK -> pages.indexOfFirst { it is ClockPage }
            PagesPrefs.ID_PHOTOS -> pages.indexOfFirst { it is PhotosPage }
            else -> pages.indexOfFirst { it is WidgetsPage }
        }
        if (wanted >= 0 && pageRenders(wanted)) return wanted
        val clock = pages.indexOfFirst { it is ClockPage }
        return if (clock >= 0 && pageRenders(clock)) clock else wanted.coerceAtLeast(0)
    }

    /** False when the widgets page would draw nothing in the current orientation. */
    private fun pageRenders(index: Int): Boolean {
        if (pages.getOrNull(index) !is WidgetsPage) return true
        val landscape = currentPhysicalOrientation() == Configuration.ORIENTATION_LANDSCAPE
        val key = if (landscape) "widget_show_landscape" else "widget_show_portrait"
        val allowed = prefs.getBoolean(key, true)
        if (!allowed) {
            Log.d(TAG, "landing: widgets page hidden in this orientation, falling back")
        }
        return allowed
    }

    private fun stopPages() {
        pager?.unregisterOnPageChangeCallback(pageCallback)
        pageCallback.reset()
        pages.forEach {
            it.pause()
            it.detach()
        }
    }

    // ------------------------------------------------------------------
    // Clock customization
    // ------------------------------------------------------------------

    private fun applyClockPosition() {
        if (!::clockDisplay.isInitialized) return
        val position = prefs.getString(
            getString(R.string.pref_key_clock_position), "left"
        ) ?: "left"
        val params = clockContainer.layoutParams as? ConstraintLayout.LayoutParams
        when (position) {
            "left" -> {
                params?.horizontalBias = 0.15f
                clockContainer.gravity = android.view.Gravity.START
            }
            "center" -> {
                params?.horizontalBias = 0.5f
                clockContainer.gravity = android.view.Gravity.CENTER_HORIZONTAL
            }
            "right" -> {
                params?.horizontalBias = 0.85f
                clockContainer.gravity = android.view.Gravity.END
            }
        }
        if (params != null) clockContainer.layoutParams = params
    }

    /** Parses `#rrggbb` / `#aarrggbb` to a colour int, or null when unusable. */
    private fun colorOrNull(hex: String?): Int? {
        if (hex.isNullOrBlank()) return null
        return try { Color.parseColor(hex.trim()) } catch (e: Exception) { null }
    }

    private fun applyClockCustomization() {
        if (!::clockDisplay.isInitialized) return
        val clockPercent = prefs.getInt(getString(R.string.pref_key_clock_font_size), 100)
        val fontOption = prefs.getString(getString(R.string.pref_key_clock_font), "default") ?: "default"
        val animEnabled = prefs.getBoolean(getString(R.string.pref_key_transition_animation), true) &&
            !prefs.getBoolean("battery_saver_preset", true)

        val baseClockSize = displayResources.getDimension(R.dimen.clock_text_size)
        clockDisplay.clockSize = baseClockSize * clockPercent / 100f

        // Digit spacing (percent of the clock size) and weight, mirroring the
        // Typography controls in the settings preview (R4-4 / R4-5).
        val spacingPct = prefs.getInt("clock_digit_spacing", 0)
        clockDisplay.digitSpacingPx = clockDisplay.clockSize * spacingPct / 100f
        clockDisplay.digitWeight = prefs.getString("clock_digit_weight", "normal") ?: "normal"

        // The date and the battery readout are separate views from the digits,
        // so they would otherwise stay frozen while everything else springs.
        clockDisplay.onShakeFrame = { dx, dy ->
            if (::dateDisplay.isInitialized) {
                dateDisplay.translationX = dx
                dateDisplay.translationY = dy
            }
            if (::batteryStatus.isInitialized) {
                batteryStatus.translationX = dx
                batteryStatus.translationY = dy
            }
        }

        // Date size: responsive to orientation (dimens differ per layout) and
        // scaled by the user's date-size preference.
        val datePercent = prefs.getInt(getString(R.string.pref_key_date_font_size), 100)
        val baseDatePx = displayResources.getDimension(R.dimen.date_text_size)
        dateDisplay.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, baseDatePx * datePercent / 100f)

        // Responsive: cap clockSize so it never overflows the clockContainer.
        // Post a one-shot measurement after layout pass.
        clockDisplay.post {
            val availW = clockContainer.width -
                clockContainer.paddingLeft - clockContainer.paddingRight
            if (availW > 0) {
                clockDisplay.clockSize = clockDisplay.clockSize.coerceAtMost(
                    clockDisplay.computeFittingTextSize(availW)
                )
            }
        }

        clockDisplay.clockTypeface = when (fontOption) {
            "serif" -> Typeface.SERIF
            "monospace" -> Typeface.MONOSPACE
            "sans-serif-light" -> Typeface.create("sans-serif-light", Typeface.NORMAL)
            "sans-serif-thin" -> Typeface.create("sans-serif-thin", Typeface.NORMAL)
            "custom" -> {
                val fontFile = prefs.getString(getString(R.string.pref_key_clock_font_file), null)
                if (fontFile != null) try { Typeface.createFromFile(fontFile) } catch (e: Exception) { Typeface.DEFAULT }
                else Typeface.DEFAULT
            }
            else -> Typeface.DEFAULT
        }
        clockDisplay.animEnabled = animEnabled
        clockDisplay.is24Hour = prefs.getBoolean(getString(R.string.pref_key_clock_24h), true)

        // Dim bright styles (neon/gradient) and slow idle motion when the
        // screen is darkened, so they cooperate with OLED / night-dim mode.
        val oled = prefs.getBoolean(getString(R.string.pref_key_oled_mode), false)
        clockDisplay.dimmed = oled || isNightDimActive()

        // Selected visual style. Set after dimmed so the idle animation that
        // (re)starts with the style already reflects the dimmed intensity.
        val style = prefs.getString(getString(R.string.pref_key_clock_style), "default") ?: "default"
        clockDisplay.clockStyle = when (style) {
            "bubble" -> AnimatedClockView.ClockStyle.BUBBLE
            "neon" -> AnimatedClockView.ClockStyle.NEON
            "mono" -> AnimatedClockView.ClockStyle.MONO
            "gradient" -> AnimatedClockView.ClockStyle.GRADIENT
            "outline" -> AnimatedClockView.ClockStyle.OUTLINE
            else -> AnimatedClockView.ClockStyle.DEFAULT
        }

        // Per-style color. Use the style-specific key; fall back to universal.
        val styleColorKey = when (style) {
            "bubble" -> getString(R.string.pref_key_clock_color_bubble)
            "neon" -> getString(R.string.pref_key_clock_color_neon)
            "gradient" -> getString(R.string.pref_key_clock_color_gradient)
            "mono" -> getString(R.string.pref_key_clock_color_mono)
            "outline" -> getString(R.string.pref_key_clock_color_outline)
            else -> getString(R.string.pref_key_clock_color_normal)
        }
        val colorHex = prefs.getString(styleColorKey, null)
            ?: prefs.getString(getString(R.string.pref_key_clock_color), "#c3c2b7")
            ?: "#c3c2b7"
        try {
            clockDisplay.clockColor = Color.parseColor(colorHex)
        } catch (e: Exception) {}

        // Date and battery each have their own independent color, falling back
        // to the clock's color (not the other way around) when unset.
        val dateHex = prefs.getString(getString(R.string.pref_key_date_color), null) ?: colorHex
        try { dateDisplay.setTextColor(Color.parseColor(dateHex)) } catch (e: Exception) {}

        val batteryHex = prefs.getString(getString(R.string.pref_key_battery_color), null) ?: colorHex
        try { batteryStatus.setTextColor(Color.parseColor(batteryHex)) } catch (e: Exception) {}

        // Per-digit colour layer: the same keys the settings preview reads
        // (clock_digit_colors + clock_digit_color_mode). The old code read
        // clock_color_bubble here and split it on commas — that key holds a
        // single style hex, so the screensaver never showed per-digit colours.
        val digitMode = prefs.getString("clock_digit_color_mode", "per_digit") ?: "per_digit"
        val digitMap = parseDigitColors(prefs.getString("clock_digit_colors", null))
        val perDigit = if (digitMode == "per_digit") {
            DIGIT_ELS.mapNotNull { el -> colorOrNull(digitMap[el.id]) }
                .takeIf { it.size == DIGIT_ELS.size }
        } else {
            null
        }
        clockDisplay.digitColors = perDigit?.toIntArray()
        // The bubble style draws its own per-glyph path; feed it the same values.
        clockDisplay.bubbleDigitColors = perDigit?.toIntArray()

        // Uniform mode: one colour for every glyph, overriding the style colour
        // exactly like the preview does.
        if (digitMode == "uniform") {
            colorOrNull(prefs.getString("clock_color_uniform", null))?.let {
                clockDisplay.clockColor = it
            }
        }

        // Per-digit shape (width x height %) — the same keys the settings
        // preview reads. The dream never applied them, so shape edits only
        // ever showed up inside the app.
        val shapeMode = prefs.getString("digit_size_mode", "per_digit") ?: "per_digit"
        val uniformShape = prefs.getInt("digit_shape_uniform", 100)
        val shapeMap = parseShapeMap(prefs)
        clockDisplay.digitShapes = FloatArray(DIGIT_ELS.size * 2).also { arr ->
            DIGIT_ELS.forEachIndexed { i, el ->
                val (w, h) = if (shapeMode == "per_digit") {
                    shapeMap[el.id] ?: (100 to 100)
                } else {
                    uniformShape to uniformShape
                }
                arr[i * 2] = w / 100f
                arr[i * 2 + 1] = h / 100f
            }
        }

        // Gradient style colors — comma-separated hex list of 2+ colors
        val gradStr = prefs.getString(getString(R.string.pref_key_clock_color_gradient), null)
        if (gradStr != null) {
            try {
                val parts = gradStr.split(",").map { Color.parseColor(it.trim()) }
                clockDisplay.gradientColors = if (parts.size >= 2) parts.toIntArray() else null
            } catch (_: Exception) {
                clockDisplay.gradientColors = null
            }
        } else {
            clockDisplay.gradientColors = null
        }
    }

    /**
     * Whether the user's night-dim window is currently active. Handles windows
     * that wrap past midnight (e.g. 22:00 → 07:00). The night-dim toggle and
     * start/end hour prefs are shared with the redesigned settings.
     */
    private fun isNightDimActive(): Boolean {
        if (!prefs.getBoolean(getString(R.string.pref_key_night_dim), true)) return false
        val start = prefs.getString(getString(R.string.pref_key_night_dim_start), "22")?.toIntOrNull() ?: 22
        val end = prefs.getString(getString(R.string.pref_key_night_dim_end), "7")?.toIntOrNull() ?: 7
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return if (start <= end) hour in start until end else (hour >= start || hour < end)
    }

    // ------------------------------------------------------------------
    // Module state management
    // ------------------------------------------------------------------

    private fun loadModuleStates() {
        val slideshowEnabled = prefs.getBoolean(
            getString(R.string.pref_key_slideshow_enabled), true
        )
        val widgetsEnabled = prefs.getBoolean(
            getString(R.string.pref_key_widgets_enabled), true
        )
        val showDate = prefs.getBoolean(
            getString(R.string.pref_key_show_date), true
        )
        val batteryEnabled = prefs.getBoolean(
            getString(R.string.pref_key_battery_enabled), true
        )

        // Date visibility (absent when the Clock page is excluded)
        if (::dateDisplay.isInitialized) {
            dateDisplay.visibility = if (showDate) View.VISIBLE else View.GONE
        }

        // Battery visibility
        batteryStatus.visibility = if (batteryEnabled) View.VISIBLE else View.GONE
        if (batteryEnabled) {
            val batteryPct = prefs.getInt(getString(R.string.pref_key_battery_font_size), 100)
            batteryStatus.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP,
                12f * batteryPct / 100f)
        }

        // Slideshow (the page starts it when it becomes visible)
        slideshowManager.setEnabled(slideshowEnabled)
        if (slideshowEnabled) {
            loadPersistedPhotoUris()
        }

        // Widgets
        widgetHostManager.setEnabled(widgetsEnabled)
    }

    // ------------------------------------------------------------------
    // Battery receiver
    // ------------------------------------------------------------------

    private fun registerBatteryReceiver() {
        unregisterBatteryReceiver()
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        batteryReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                val pct = if (level >= 0 && scale > 0) (level * 100 / scale) else -1
                if (pct >= 0) {
                    batteryStatus.text = "$pct%"
                }
            }
        }
        registerReceiver(batteryReceiver, filter)
    }

    private fun unregisterBatteryReceiver() {
        batteryReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) {}
            batteryReceiver = null
        }
    }

    // ------------------------------------------------------------------
    // Shake / accelerometer sensor
    // ------------------------------------------------------------------

    private fun registerSensor() {
        // Shake-to-wobble is opt-in via shake_wobble. The battery-saver preset
        // used to gate this too, and because that pref defaults to on it left
        // shake_wobble=true doing nothing at all — the user asked for the
        // wobble, so the sensor follows that switch alone (R4-1).
        if (!prefs.getBoolean("shake_wobble", false)) return
        sensorManager = getSystemService(SENSOR_SERVICE) as? SensorManager
        sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { accel ->
            // UI delay: fast enough to catch a shake impulse, still light on power
            // (the wobble animation itself is driven by the view, not the sensor).
            sensorManager?.registerListener(shakeListener, accel, SensorManager.SENSOR_DELAY_UI)
        }
    }

    private fun unregisterSensor() {
        sensorManager?.also {
            try { it.unregisterListener(shakeListener) } catch (_: Exception) {}
            sensorManager = null
        }
    }

    // ------------------------------------------------------------------
    // Slideshow persistence
    // ------------------------------------------------------------------

    /**
     * Load persisted photo URIs from SharedPreferences.
     * Stored as pipe-separated URI strings.
     */
    private fun loadPersistedPhotoUris() {
        val uriString = prefs.getString("slideshow_photo_uris", "") ?: ""
        if (uriString.isNotEmpty()) {
            val uris = uriString.split("|").map { Uri.parse(it) }
            if (uris.isNotEmpty()) {
                slideshowManager.setPhotoUris(uris)
            }
        }
    }

    /** Persist photo URIs (called from the Photos settings screen). */
    internal fun persistPhotoUris(uris: List<Uri>) {
        val uriString = uris.map { it.toString() }.joinToString("|")
        prefs.edit().putString("slideshow_photo_uris", uriString).apply()
        // Reload in slideshow manager
        slideshowManager.setPhotoUris(uris)
        if (slideshowManager.isEnabled()) {
            slideshowManager.start()
        }
    }

    // ------------------------------------------------------------------
    // Display helpers
    // ------------------------------------------------------------------

    private fun applyBackgroundColor() {
        val useOled = prefs.getBoolean(getString(R.string.pref_key_oled_mode), false)
        val color = if (useOled) Color.BLACK else getColor(R.color.bg_dark)
        root?.setBackgroundColor(color)
    }

    private fun applyBrightnessOverride() {
        val lp = window?.attributes ?: return
        val eff = effectiveBrightness()
        lp.screenBrightness =
            if (eff in 0f..1f) eff else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window?.attributes = lp
    }

    /**
     * Resolved screen brightness combining the manual override with night
     * auto-dim. During the night window the screen is forced very dim (and
     * never brighter than a manual override, if one is set). Returns -1 to mean
     * "leave the system default".
     */
    private fun effectiveBrightness(): Float {
        val override = prefs.getFloat(getString(R.string.pref_key_brightness), -1f)
        val night = isNightDimActive()
        val nightLevel = 0.06f
        val base = when {
            night && override in 0f..1f -> minOf(override, nightLevel)
            night -> nightLevel
            override in 0f..1f -> override
            else -> -1f
        }
        // Battery-saver preset caps everything at 10% — including the
        // "leave system default" case (checklist: "Cap brightness at 10%").
        if (prefs.getBoolean("battery_saver_preset", true)) {
            return minOf(if (base < 0f) 1f else base, 0.10f)
        }
        return base
    }

    // ------------------------------------------------------------------
    // Night auto-dim scheduler
    // ------------------------------------------------------------------

    // The dream runs for hours, so the night window can begin or end mid-dream.
    // Re-evaluate brightness + the clock's dimmed styling once a minute.
    private val dimHandler = Handler(Looper.getMainLooper())
    private val dimRunnable = object : Runnable {
        override fun run() {
            if (!::prefs.isInitialized) return
            applyBrightnessOverride()
            if (::clockDisplay.isInitialized) {
                clockDisplay.dimmed =
                    prefs.getBoolean(getString(R.string.pref_key_oled_mode), false) || isNightDimActive()
            }
            dimHandler.postDelayed(this, 60_000L)
        }
    }

    private fun startDimScheduler() {
        dimHandler.removeCallbacks(dimRunnable)
        dimHandler.postDelayed(dimRunnable, 60_000L)
    }

    private fun stopDimScheduler() {
        dimHandler.removeCallbacks(dimRunnable)
    }

    private companion object {
        const val KEY_LAST_PAGE = "dream_last_page"
        const val TAG = "DockDream"
    }
}
