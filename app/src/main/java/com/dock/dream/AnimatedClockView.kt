package com.dock.dream

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.exp
import kotlin.math.sin

/**
 * The six bundled bubble fonts (SIL OFL, in `assets/fonts/`, licenses in
 * `assets/fonts/LICENSES/`), loaded exactly once from assets — never inside
 * [AnimatedClockView.onDraw].
 */
object BubbleFaces {
    lateinit var faces: List<Typeface>

    fun init(ctx: Context) {
        if (::faces.isInitialized) return
        faces = listOf("chango", "sniglet", "titanone", "gorditas", "lilitaone", "modak")
            .map { Typeface.createFromAsset(ctx.assets, "fonts/$it.ttf") }
    }
}

/**
 * One digit slot's look for the BUBBLE style. The look is stored per SLOT
 * (H1, H2, M1, M2) and re-rolled only when that slot's digit changes, so an
 * unchanged digit never flickers.
 *
 * Step 1: fixed values (face = slot, neutral geometry) so the style can be
 * reviewed on device; randomisation lands in a later step.
 */
class DigitLook(face: Int) {
    var face: Int = face
    var size = 1f    // fraction of the base text size
    var sx = 1f      // horizontal stretch
    var skew = 0f    // horizontal skew
    var tilt = 0f    // degrees
    var dy = 0f      // vertical offset as a fraction of base
    var amp = 10f    // wobble amplitude in degrees (later step)
    var delayMs = 0f // wobble start delay in ms (later step)
}

/**
 * Custom-drawn clock with per-second ticking, a short time-change animation,
 * shake-reactive physics, and a set of visual "clock styles".
 *
 * Motion sources, all self-contained and lifecycle-safe:
 *  - Idle animations (neon hue cycle, gradient sweep) — [ValueAnimator], ~30fps
 *    throttled, INFINITE, cancelled in [stop]/[onDetachedFromWindow].
 *  - Shake — [onShake] runs a brief decaying-spring [ValueAnimator]; every style
 *    wobbles via [shakeOffset]. Transient (~1.1s) then settles, so it costs
 *    nothing at rest.
 *
 * Callers MUST call [stop] before discarding/replacing the view; the detach
 * hook is a safety net so animators never outlive the view on rotation.
 */
class AnimatedClockView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    enum class ClockStyle {
        DEFAULT, NEON, MONO, GRADIENT, OUTLINE, BUBBLE
    }

    var clockStyle: ClockStyle = ClockStyle.DEFAULT
        set(value) {
            if (field == value) return
            field = value
            invalidateGlowCache()
            restartIdleAnimationIfRunning()
            requestLayout()
            invalidate()
        }

    /**
     * When true (OLED / night-dim active) bright effects are toned down and
     * idle motion slowed, so the styles cooperate with a darkened screen.
     */
    var dimmed: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            restartIdleAnimationIfRunning()
            invalidate()
        }

    var clockColor: Int = Color.parseColor("#c3c2b7")
        set(value) {
            field = value
            paint.color = value
            invalidateGlowCache()
            invalidate()
        }

    var clockSize: Float = 120f
        set(value) {
            if (field == value) return
            field = value
            paint.textSize = value
            // Spacing is a percent of the size, so it has to follow a size
            // change (the Main page re-derives the size from the canvas rect
            // on every layout, and a stale absolute spacing would then be
            // measured against the wrong base).
            digitSpacingPx = value * digitSpacingPercent / 100f
            invalidateGlowCache()
            requestLayout()
            invalidate()
        }

    /**
     * Glyph zoom for the BUBBLE style: its run is laid out from the box
     * itself (not from clockSize), so the size slider zooms it through this
     * field instead. 1 = fitted to the box, >1 = bigger than the box.
     */
    var bubbleZoom: Float = 1f
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /**
     * Spacing between glyphs as a percent of the clock size — the form the
     * settings store it in ([clock_digit_spacing]). Writing it re-derives the
     * pixel spacing from the current size.
     */
    var digitSpacingPercent: Int = 0
        set(value) {
            field = value
            digitSpacingPx = clockSize * value / 100f
        }

    var clockTypeface: Typeface? = null
        set(value) {
            field = value
            invalidateGlowCache()
            invalidate()
        }

    /** Per-digit colors for BUBBLE style (5 entries: H1, H2, :, M1, M2). */
    var bubbleDigitColors: IntArray? = null

    /**
     * Per-digit colour layer (5 entries: H1, H2, :, M1, M2) read from
     * `clock_digit_colors`. Applies to EVERY style, mirroring the settings
     * preview: when set, each glyph is drawn with its own colour and the
     * style's single-colour / gradient / glow rendering is skipped for the
     * glyphs (the style still drives typeface, weight and tracking).
     */
    var digitColors: IntArray? = null

    /**
     * Per-digit shape scales (width x height as fractions, 5 elements x 2:
     * h1, h2, colon, m1, m2), read from `digit_shape_map` /
     * `digit_shape_uniform`. null = no scaling. Applied around each glyph's
     * own centre, matching the settings preview's `graphicsLayer` scaling.
     */
    var digitShapes: FloatArray? = null

    /** Custom mixture of 2+ colors for GRADIENT style. When null or <2 entries, uses [clockColor]-derived gradient. */
    var gradientColors: IntArray? = null

    var animEnabled: Boolean = true

    /** 24-hour (HH:mm) vs 12-hour (h:mm) time format. */
    var is24Hour: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            timeFormat = SimpleDateFormat(if (value) "HH:mm" else "h:mm", Locale.getDefault())
            displayText = timeFormat.format(Calendar.getInstance().time)
            invalidateGlowCache()
            requestLayout()
            invalidate()
        }

    /**
     * Measure the current time at various sizes and return the largest that
     * fits within [availableWidth]. Called by DockDreamService after layout so
     * the clock never overflows its container (orientation-responsive).
     */
    fun computeFittingTextSize(availableWidth: Int): Float {
        // BUBBLE lays its run out at 4.6 * base wide (see onMeasure), so the
        // fitting size is exact instead of a text-measure approximation.
        if (clockStyle == ClockStyle.BUBBLE) {
            return minOf(clockSize, availableWidth / 4.6f)
        }
        val text = if (displayText.isNotEmpty()) displayText else if (is24Hour) "88:88" else "8:88"
        val target = availableWidth.toFloat()
        var lo = 8f
        var hi = clockSize
        while (hi - lo > 1f) {
            val mid = (lo + hi) / 2f
            paint.textSize = mid
            if (paint.measureText(text) <= target) lo = mid else hi = mid
        }
        paint.textSize = clockSize // restore
        return lo
    }

    /**
     * The largest text size that fits a [w] x [h] box for the CURRENT style —
     * the size the Main page derives from the clock's canvas rect, so the
     * rect is the only size control left (the settings sliders are gone).
     *
     * The search mirrors [onMeasure]'s own budget: the style's glow/padding
     * allowance has to fit inside the box along with the glyphs, otherwise the
     * clock would be drawn outside the rect Edit dock shows.
     */
    fun fitToBox(w: Int, h: Int): Float {
        if (w <= 0 || h <= 0) return clockSize
        // BUBBLE derives its base from the view's box directly (drawBubble).
        if (clockStyle == ClockStyle.BUBBLE) return minOf(w / 4.6f, h * 0.55f)
        val text = if (displayText.isNotEmpty()) displayText else if (is24Hour) "88:88" else "8:88"
        val savedSize = paint.textSize
        val savedTypeface = paint.typeface
        paint.typeface = effectiveTypeface()
        var lo = 8f
        var hi = (maxOf(w, h) * 2f).coerceAtLeast(64f)
        while (hi - lo > 1f) {
            val mid = (lo + hi) / 2f
            paint.textSize = mid
            val extra = when (clockStyle) {
                ClockStyle.NEON -> mid * 0.5f
                ClockStyle.GRADIENT -> mid * 0.1f
                ClockStyle.OUTLINE -> mid * 0.08f
                else -> 0f
            }
            val fm = paint.fontMetrics
            val fits = paint.measureText(text) + extra * 2f <= w &&
                (fm.bottom - fm.top) + extra * 2f <= h
            if (fits) lo = mid else hi = mid
        }
        paint.textSize = savedSize
        paint.typeface = savedTypeface
        return lo
    }

    private val density = resources.displayMetrics.density

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = clockColor
        textSize = clockSize
        textAlign = Paint.Align.CENTER
    }

    /** Paint used to composite the cached neon glow bitmap (tinted per frame). */
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /** Paint for the BUBBLE style's colon dots. */
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /**
     * Paint for the BUBBLE glyphs: flat fill only (R9-1 — no stroke, no
     * outline, no shadow anywhere on a digit).
     *  Colour is applied per glyph from the app's own colour settings.
     */
    private val digitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        strokeJoin = Paint.Join.ROUND
    }

    private val tb = Rect()
    /** (top+bottom)/2 of the current displayText ink: vertical centring offset. */
    private var inkMid = 0f

    /** One look per digit slot (H1, H2, M1, M2); re-rolled on plug/unplug. */
    private val bfLooks = arrayOf(DigitLook(0), DigitLook(1), DigitLook(2), DigitLook(3))

    private val lookRandom = java.util.Random()

    /**
     * Gives each of the four bubble digits a new face and a new geometry
     * (size, stretch, skew, tilt, vertical offset). Called once when the
     * clock is created and again whenever the charger is plugged or
     * unplugged (R16), so the bubble clock never looks the same twice in a
     * row. Each digit picks a different face from the previous roll.
     */
    fun rerollBubbleLooks() {
        val faces = BubbleFaces.faces.size
        if (faces == 0) return
        for (i in bfLooks.indices) {
            val prev = bfLooks[i].face
            var face = lookRandom.nextInt(faces)
            if (faces > 1 && face == prev) {
                face = (prev + 1 + lookRandom.nextInt(faces - 1)) % faces
            }
            bfLooks[i] = DigitLook(face).apply {
                // Ranges kept small: bigger spreads made the fat bubble glyphs
                // collide with the next digit (seen on device).
                size = 0.93f + lookRandom.nextFloat() * 0.10f   // 0.93..1.03
                sx = 0.93f + lookRandom.nextFloat() * 0.13f     // 0.93..1.06
                skew = (lookRandom.nextFloat() - 0.5f) * 0.08f  // -0.04..0.04
                tilt = (lookRandom.nextFloat() - 0.5f) * 5f     // -2.5..2.5 degrees
                dy = (lookRandom.nextFloat() - 0.5f) * 0.04f    // -0.02..0.02
            }
        }
        invalidate()
    }

    // Reusable per-run buffers so onDraw allocates nothing.
    private val bfChars = CharArray(4)
    private val bfSlots = IntArray(4)
    private val bfWidths = FloatArray(4)
    private val bfInks = FloatArray(4)

    init {
        BubbleFaces.init(context)
        // First roll: every dream start gets its own arrangement.
        rerollBubbleLooks()
    }

    private var displayText = ""
    private var prevText = ""

    // Time-change animation state
    private var animFraction = 1f
    private var animator: ValueAnimator? = null

    // Idle animation state
    private var isRunning = false
    private val idleAnimators = mutableListOf<ValueAnimator>()
    private var neonHue = 0f
    private var gradientPhase = 0f
    private val gradientMatrix = Matrix()

    // Shake state (transient, user-triggered)
    private var shakeAnimator: ValueAnimator? = null
    private var shakeFraction = 1f // 1 = settled / no shake
    private var shakeDirX = 0f
    private var shakeDirY = 0f

    // Digit controls mirrored from the settings preview (set by the dream).
    /** Extra space between glyphs in px; 0 keeps the natural advance. */
    var digitSpacingPx: Float = 0f

    /** "light" | "normal" | "bold" — see [effectiveTypeface]. */
    var digitWeight: String = "normal"

    /**
     * Called on every frame of a shake with the whole-clock offset in px, so
     * sibling views (date, battery readout) can wobble with the digits instead
     * of staying frozen while everything else moves.
     */
    var onShakeFrame: ((dx: Float, dy: Float) -> Unit)? = null

    // Neon glow cache (regenerated only when the rendered glyphs change — ~1/min)
    private var glowBitmap: Bitmap? = null
    private var glowCacheKey: String? = null

    // 30fps redraw throttle for the idle ValueAnimators
    private var lastIdleInvalidateMs = 0L

    private var timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

    private val handler = Handler(Looper.getMainLooper())
    private val tickRunnable = object : Runnable {
        override fun run() {
            val now = Calendar.getInstance()
            val newText = timeFormat.format(now.time)
            if (newText != displayText) {
                prevText = displayText
                displayText = newText
                invalidateGlowCache()
                // BUBBLE is intentionally static — no minute-change animation.
                if (animEnabled && clockStyle != ClockStyle.BUBBLE) animateChange()
            }
            invalidate()
            val delay = 1000L - System.currentTimeMillis() % 1000L
            handler.postDelayed(this, delay)
        }
    }

    private fun animateChange() {
        animFraction = 0f
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                animFraction = it.animatedFraction
                invalidate()
            }
            start()
        }
    }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    fun start() {
        isRunning = true
        tickRunnable.run()
        startIdleAnimation()
    }

    fun stop() {
        isRunning = false
        handler.removeCallbacks(tickRunnable)
        animator?.cancel()
        shakeAnimator?.cancel()
        shakeFraction = 1f
        // A cancelled shake must not leave the date/battery views parked
        // off-centre.
        onShakeFrame?.invoke(0f, 0f)
        stopIdleAnimation()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stop()
        glowBitmap?.recycle()
        glowBitmap = null
        glowCacheKey = null
    }

    // ------------------------------------------------------------------
    // Shake physics
    // ------------------------------------------------------------------

    /**
     * Trigger a shake wobble in the given (normalized) direction. Runs a brief
     * decaying spring; repeated calls restart it so continuous shaking keeps the
     * clock jiggling. Cheap and self-terminating — nothing animates at rest.
     */
    fun onShake(dirX: Float, dirY: Float) {
        shakeDirX = dirX.coerceIn(-1f, 1f)
        shakeDirY = dirY.coerceIn(-1f, 1f)
        shakeAnimator?.cancel()
        shakeFraction = 0f
        shakeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1600L
            interpolator = LinearInterpolator()
            addUpdateListener {
                shakeFraction = it.animatedFraction
                // Siblings (date, battery) follow the same offset so the whole
                // readout wobbles, not just the digits.
                val off = shakeOffset(0f, clockSize * 0.06f)
                onShakeFrame?.invoke(off.first, off.second)
                invalidate()
            }
            start()
        }
    }

    /** Current springy offset for an element at [phase], scaled by [amp] px. */
    private fun shakeOffset(phase: Float, amp: Float): Pair<Float, Float> {
        if (shakeFraction >= 1f) return 0f to 0f
        // Softer decay than before: the old curve had the wobble down to ~5%
        // of its amplitude by the midpoint, which is why a shake read as "the
        // date moves and the digits do not" (R11-3).
        val decay = exp(-1.9f * shakeFraction)
        val osc = sin(shakeFraction * 26f + phase) * decay
        return Pair(shakeDirX * osc * amp, shakeDirY * osc * amp)
    }

    /**
     * Amplitude scale for a glyph's slot, so position decides both when a
     * digit starts moving (phase) and how far it goes: the leading hour digit
     * travels most, the trailing minute least (R11-3).
     */
    private fun ampFor(index: Int): Float = when (index) {
        0 -> 1.15f
        1 -> 0.95f
        2 -> 1.05f
        3 -> 0.8f
        else -> 0.9f
    }

    // ------------------------------------------------------------------
    // Idle animations
    // ------------------------------------------------------------------

    private fun restartIdleAnimationIfRunning() {
        if (isRunning) startIdleAnimation()
    }

    private fun startIdleAnimation() {
        stopIdleAnimation()
        if (!isRunning) return
        when (clockStyle) {
            ClockStyle.NEON -> startNeonHueCycle()
            ClockStyle.GRADIENT -> startGradientSweep()
            // BUBBLE / Classic / Mono / Outline are intentionally static.
            else -> {}
        }
    }

    private fun stopIdleAnimation() {
        idleAnimators.forEach { it.cancel() }
        idleAnimators.clear()
    }

    private fun startNeonHueCycle() {
        val anim = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = if (dimmed) 16000L else 9000L
            repeatMode = ValueAnimator.RESTART
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                neonHue = it.animatedValue as Float
                throttledIdleInvalidate()
            }
            start()
        }
        idleAnimators.add(anim)
    }

    private fun startGradientSweep() {
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (dimmed) 7000L else 4000L
            repeatMode = ValueAnimator.RESTART
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                gradientPhase = it.animatedValue as Float
                throttledIdleInvalidate()
            }
            start()
        }
        idleAnimators.add(anim)
    }

    private fun throttledIdleInvalidate() {
        val now = System.currentTimeMillis()
        if (now - lastIdleInvalidateMs >= 33L) {
            lastIdleInvalidateMs = now
            invalidate()
        }
    }

    // ------------------------------------------------------------------
    // Measurement
    // ------------------------------------------------------------------

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // BUBBLE derives its base size from the view's own box:
        // base = min(width/4.6, height*0.55), so measuring 4.6 * base wide and
        // base / 0.55 tall makes that expression recover exactly this base.
        if (clockStyle == ClockStyle.BUBBLE) {
            val base = clockSize
            setMeasuredDimension(
                resolveSize((4.6f * base).toInt() + paddingLeft + paddingRight, widthMeasureSpec),
                resolveSize((base / 0.55f).toInt() + paddingTop + paddingBottom, heightMeasureSpec),
            )
            return
        }
        paint.typeface = effectiveTypeface()
        paint.textSize = clockSize
        paint.style = Paint.Style.FILL
        paint.strokeWidth = 0f
        val textWidth = paint.measureText("00:00")
        val textHeight = paint.fontMetrics.let { it.bottom - it.top }
        val extra = when (clockStyle) {
            ClockStyle.NEON -> clockSize * 0.5f
            ClockStyle.BUBBLE -> clockSize * 0.28f
            ClockStyle.GRADIENT -> clockSize * 0.1f
            ClockStyle.OUTLINE -> clockSize * 0.08f
            else -> 0f
        }
        val w = (textWidth + extra * 2).toInt() + paddingLeft + paddingRight
        val h = (textHeight + extra * 2).toInt() + paddingTop + paddingBottom
        setMeasuredDimension(
            resolveSize(w, widthMeasureSpec),
            resolveSize(h, heightMeasureSpec)
        )
    }

    // ------------------------------------------------------------------
    // Drawing
    // ------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (displayText.isEmpty()) return

        val cx = width / 2f
        val cy = height / 2f

        // Reset shared paint state every frame so styles never bleed together.
        paint.color = clockColor
        paint.textSize = clockSize
        paint.typeface = effectiveTypeface()
        paint.style = Paint.Style.FILL
        paint.strokeWidth = 0f
        paint.strokeJoin = Paint.Join.MITER
        paint.strokeCap = Paint.Cap.BUTT
        paint.shader = null
        paint.maskFilter = null
        paint.clearShadowLayer()
        paint.alpha = 255
        paint.textAlign = Paint.Align.CENTER

        // Centre the GLYPH INK, not the font's ascent/descent band: fonts
        // (especially custom display faces) have very different descenders and
        // cap heights, so the metrics-based baseline left the digits visibly
        // off-centre in the box, by a different amount per font and per box
        // size. Horizontal too: the ink block, not the advance width, is what
        // the eye centres.
        val inkAdv = paint.measureText(displayText)
        paint.getTextBounds(displayText, 0, displayText.length, tb)
        inkMid = (tb.top + tb.bottom) / 2f
        val textY = cy - inkMid
        val cxInk = cx + inkAdv / 2f - (tb.left + tb.right) / 2f

        // Per-digit colour layer wins over the style colour for every style,
        // exactly like the settings preview (5 glyphs, 24h only — the preview
        // falls back to the style colour in 12h, and so does this). The style
        // still decides HOW the glyphs are drawn, otherwise every non-bubble
        // style collapsed into the same plain fill (R6-6).
        val cols = digitColors
        if (cols != null && cols.size >= 5 && clockStyle != ClockStyle.BUBBLE &&
            displayText.length == 5
        ) {
            when (clockStyle) {
                ClockStyle.NEON -> drawNeonGlow(canvas, textY)
                ClockStyle.GRADIENT -> applyRunGradient(cols)
                ClockStyle.OUTLINE -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = clockSize * 0.05f
                    paint.strokeJoin = Paint.Join.ROUND
                    paint.strokeCap = Paint.Cap.ROUND
                }
                else -> Unit
            }
            drawPerDigit(canvas, cxInk, textY, cols)
            return
        }

        when (clockStyle) {
            ClockStyle.DEFAULT -> drawPlain(canvas, cxInk, textY)
            ClockStyle.MONO -> drawPlain(canvas, cxInk, textY)
            ClockStyle.NEON -> drawNeon(canvas, cxInk, textY)
            ClockStyle.GRADIENT -> drawGradient(canvas, cxInk, cy, textY)
            ClockStyle.OUTLINE -> drawOutline(canvas, cxInk, textY)
            ClockStyle.BUBBLE -> drawBubble(canvas)
        }
    }

    /**
     * Blurred neon underlay. The glyphs themselves are drawn on top by the
     * caller, so the glow reads as a real tube rather than a fat stroke.
     */
    private fun drawNeonGlow(canvas: Canvas, textY: Float) {
        ensureGlowBitmap(textY)
        val glow = glowBitmap ?: return
        val sv = if (dimmed) 0.55f else 1f
        val glowColor = Color.HSVToColor(floatArrayOf(neonHue, 1f, sv))
        glowPaint.colorFilter = PorterDuffColorFilter(glowColor, PorterDuff.Mode.SRC_IN)
        glowPaint.alpha = if (dimmed) 90 else 200
        canvas.drawBitmap(glow, 0f, 0f, glowPaint)
    }

    /**
     * Gradient fill across the run, built from the per-digit colours so the
     * gradient style still honours them, with the same mirrored palette and
     * animated phase sweep the style-only path uses.
     */
    private fun applyRunGradient(cols: IntArray) {
        val band = clockSize * 2f
        val mirrored = mirrorPalette(cols)
        val positions = FloatArray(mirrored.size) { i -> i.toFloat() / (mirrored.size - 1) }
        val shader = LinearGradient(0f, 0f, band, 0f, mirrored, positions, Shader.TileMode.MIRROR)
        gradientMatrix.reset()
        gradientMatrix.setTranslate(gradientPhase * band, 0f)
        shader.setLocalMatrix(gradientMatrix)
        paint.shader = shader
    }

    /** Palette mirrored back on itself so the phase shift loops seamlessly. */
    private fun mirrorPalette(base: IntArray): IntArray {
        val mirrored = IntArray(base.size * 2 - 1)
        for (i in base.indices) mirrored[i] = base[i]
        for (i in 1 until base.size) mirrored[base.size - 1 + i] = base[base.size - 1 - i]
        return mirrored
    }

    private fun drawPlain(canvas: Canvas, cx: Float, textY: Float) {
        drawTextWithAnim(canvas, cx, textY)
    }

    private fun drawNeon(canvas: Canvas, cx: Float, textY: Float) {
        ensureGlowBitmap(textY)
        val glow = glowBitmap
        if (glow != null) {
            val sv = if (dimmed) 0.55f else 1f
            val glowColor = Color.HSVToColor(floatArrayOf(neonHue, 1f, sv))
            glowPaint.colorFilter = PorterDuffColorFilter(glowColor, PorterDuff.Mode.SRC_IN)
            glowPaint.alpha = if (dimmed) 90 else 200
            canvas.drawBitmap(glow, 0f, 0f, glowPaint)
        }
        paint.color = clockColor
        drawTextWithAnim(canvas, cx, textY)
    }

    private fun drawGradient(canvas: Canvas, cx: Float, cy: Float, textY: Float) {
        val band = clockSize * 2f
        val gc = gradientColors
        // Build a palette that mirrors back on itself so the animated phase
        // shift loops seamlessly, regardless of how many stops are configured.
        val basePalette: IntArray = if (gc != null && gc.size >= 2) {
            gc
        } else {
            val highlight = if (dimmed) lighten(clockColor, 0.3f) else Color.WHITE
            intArrayOf(clockColor, highlight)
        }
        val mirrored = IntArray(basePalette.size * 2 - 1)
        for (i in basePalette.indices) mirrored[i] = basePalette[i]
        for (i in 1 until basePalette.size) mirrored[basePalette.size - 1 + i] = basePalette[basePalette.size - 1 - i]
        val positions = FloatArray(mirrored.size) { i -> i.toFloat() / (mirrored.size - 1) }
        val shader = LinearGradient(
            0f, 0f, band, 0f,
            mirrored,
            positions,
            Shader.TileMode.MIRROR
        )
        gradientMatrix.reset()
        gradientMatrix.setTranslate(gradientPhase * band, 0f)
        shader.setLocalMatrix(gradientMatrix)
        paint.shader = shader
        drawTextWithAnim(canvas, cx, textY)
        paint.shader = null
    }

    private fun drawOutline(canvas: Canvas, cx: Float, textY: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = clockSize * 0.05f
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeCap = Paint.Cap.ROUND
        drawTextWithAnim(canvas, cx, textY)
        paint.style = Paint.Style.FILL
    }

    /**
     * BUBBLE: the wall-clock look. Fat bubbly numerals drawn with one of six
     * bundled faces per slot, a loose centered row (HH : MM) and a two-dot
     * colon. The size comes from the view's own box — min(width/4.6,
     * height*0.55) — rather than text metrics, so every surface renders the
     * same layout. Colours come from the app's own settings: the per-digit
     * layer when it is on, otherwise the style/uniform/theme colour. No
     * background is drawn — the page behind the view stays in charge.
     */
    private fun drawBubble(canvas: Canvas) {
        val cy = height / 2f
        // The existing minute-change crossfade, reused: the outgoing time
        // fades out quadratically while the incoming one fades in (the style
        // is static by default — see tickRunnable — so this rarely runs).
        if (animEnabled && animFraction < 1f && prevText.isNotEmpty()) {
            val outA = ((1f - animFraction) * (1f - animFraction) * 255f).toInt()
            val inA = (animFraction * 255f).toInt()
            drawBubbleRun(canvas, prevText, outA, cy)
            drawBubbleRun(canvas, displayText, inA, cy)
        } else {
            drawBubbleRun(canvas, displayText, 255, cy)
        }
    }

    /** Draws one HH:mm run using the shared, allocation-free buffers. */
    private fun drawBubbleRun(canvas: Canvas, text: String, alpha: Int, cy: Float) {
        val colonAt = text.indexOf(':')
        if (colonAt < 0) return
        val hourStr = text.substring(0, colonAt)
        val minStr = text.substring(colonAt + 1)

        // Fill the slot buffers: hour digits map onto slots 0/1 (a single
        // 12-hour digit uses the ones slot), minutes onto 2/3.
        var n = 0
        for (i in hourStr.indices) {
            bfChars[n] = hourStr[i]
            bfSlots[n] = if (hourStr.length == 2) i else 1
            n++
        }
        val hourDigits = n
        for (i in minStr.indices) {
            bfChars[n] = minStr[i]
            bfSlots[n] = 2 + i
            n++
        }
        if (n == 0) return

        // Colour: the per-digit layer wins when it is on, exactly like every
        // other style; otherwise the style/uniform/theme colour (clockColor).
        val cols = digitColors ?: bubbleDigitColors
        val perDigit = cols != null && cols.size >= 5

        var base = minOf(width / 4.6f, height * 0.55f) * bubbleZoom
        var sumW = 0f
        for (i in 0 until n) {
            val look = bfLooks[bfSlots[i]]
            // Measure with the SAME typeface the glyph is drawn with: the
            // weight control can make it bold, and measuring the regular cut
            // produced widths narrower than the drawn glyph (digits touched).
            digitPaint.typeface = bubbleFace(look.face)
            digitPaint.textSize = base * look.size
            // The bubble fonts' ink can overhang their advance width (the fat
            // strokes spill outside the measured advance), so lay the glyphs
            // out on the wider of the two plus a pad: otherwise adjacent
            // digits touch once a random roll picks a wide face/stretch.
            digitPaint.getTextBounds(bfChars[i].toString(), 0, 1, tb)
            val inkW = tb.width() * look.sx
            val advW = digitPaint.measureText(bfChars[i].toString()) * look.sx
            bfWidths[i] = maxOf(inkW, advW) + base * 0.06f
            bfInks[i] = inkW
            sumW += bfWidths[i]
        }
        // R10-2: the spacing control is a percentage of the clock size, and
        // these glyphs are laid out at `base`, so scale it the same way.
        var gap = base * 0.06f + digitSpacingPx * (base / clockSize.coerceAtLeast(1f))
        var colonW = base * 0.35f
        // Gaps sit BETWEEN the items only: n digits -> n gaps (before the
        // colon, after it and between the digits). The loop below consumes
        // exactly these; it used to add one more trailing gap, so the run
        // overflowed the width it was centred in and sat right of centre.
        var total = sumW + colonW + n * gap
        // wrap_content gives the view the box it asked for, but a parent with
        // an EXACTLY width (or an unusually wide run) can be narrower: shrink
        // proportionally instead of overflowing.
        // Only shrink to the width when fitting (zoom <= 1): above 100% the
        // run is meant to be bigger than its box and overflows both sides.
        if (total > width && bubbleZoom <= 1f) {
            val k = width / total
            base *= k
            for (i in 0 until n) bfWidths[i] *= k
            gap *= k
            colonW *= k
            total = width.toFloat()
        }

        // Exact ink centring: each glyph's ink is centred in its (wider) slot,
        // so the run's ink edges sit inside the slot edges by a padding that
        // differs for the first and last glyph. Shift x0 by that half
        // difference so the INK block — not the slot boxes — is centred.
        val leftPad = (bfWidths[0] - bfInks[0]) / 2f
        val rightPad = (bfWidths[n - 1] - bfInks[n - 1]) / 2f
        var x = (width - total + rightPad - leftPad) / 2f
        for (i in 0 until n) {
            val slot = bfSlots[i]
            // Colour index differs from the look slot: colours are
            // [h1, h2, colon, m1, m2] (5 entries) while the looks are
            // [h1, h2, m1, m2] (4 entries, no colon). Minute digit i uses
            // look slot 2+i but colour index 3+i — using the look slot
            // painted the first minute digit with the colon colour.
            val colorIdx = if (i < hourDigits) slot else slot + 1
            val color = if (perDigit && cols != null) cols[colorIdx] else clockColor
            val look = bfLooks[slot]
            // R10-6/R11-3: every glyph gets its own spring phase AND its own
            // amplitude, both derived from its position in the run — without
            // this the bubble run stayed glued to the canvas while only the
            // date wobbled.
            val (sdx, sdy) = shakeOffset(phaseFor(slot), clockSize * 0.06f * ampFor(slot))
            drawBubbleGlyph(
                canvas, bfChars[i].toString(), look, color,
                x + bfWidths[i] / 2f + sdx, cy + sdy, base, alpha,
            )
            x += bfWidths[i]
            if (i + 1 == hourDigits) {
                x += gap
                val (cdx, cdy) = shakeOffset(phaseFor(2), clockSize * 0.06f * ampFor(2))
                dotPaint.color = if (perDigit && cols != null) cols[2] else clockColor
                dotPaint.alpha = alpha
                canvas.drawCircle(x + colonW / 2f + cdx, cy - base * 0.18f + cdy, base * 0.065f, dotPaint)
                canvas.drawCircle(x + colonW / 2f + cdx, cy + base * 0.18f + cdy, base * 0.065f, dotPaint)
                x += colonW
            }
            if (i + 1 < n) x += gap
        }
    }

    /**
     * The bundled face for a slot. The bubble glyphs come from six display
     * fonts with one cut each and they are already very fat, so the weight
     * control cannot fake-bold them: the system's synthetic bold thickens the
     * strokes until the counters of 2/3/4/5/6/8/9/0 close up and the digits
     * read as solid blobs. The face is used as cut for every weight.
     */
    private fun bubbleFace(index: Int): Typeface =
        BubbleFaces.faces.getOrElse(index) { BubbleFaces.faces[0] }

    /** Draws one glyph centred on (cx, cy) with its own look, colour and alpha. */
    private fun drawBubbleGlyph(
        canvas: Canvas, ch: String, look: DigitLook, color: Int,
        cx: Float, cy: Float, base: Float, alpha: Int,
    ) {
        digitPaint.typeface = bubbleFace(look.face)
        digitPaint.textSize = base * look.size
        digitPaint.strokeWidth = 0f
        digitPaint.color = color
        digitPaint.alpha = alpha
        digitPaint.getTextBounds(ch, 0, 1, tb)
        canvas.save()
        canvas.translate(cx, cy + look.dy * base)
        canvas.rotate(look.tilt)
        canvas.scale(look.sx, 1f)
        canvas.skew(look.skew, 0f)
        canvas.drawText(ch, -tb.exactCenterX(), -tb.exactCenterY(), digitPaint)
        canvas.restore()
    }

    /**
     * Draws [displayText] with the active paint plus a whole-clock shake offset.
     * During a minute change, the old time fades out while the new one fades in
     * with a soft scale-up pop (cleaner than a slide).
     */
    private fun drawTextWithAnim(canvas: Canvas, cx: Float, textY: Float) {
        val (sxo, syo) = shakeOffset(0f, clockSize * 0.06f)
        val baseX = cx + sxo
        val baseY = textY + syo

        // Letter-spacing path: the run has to be laid out glyph by glyph, so
        // it gets its own drawer (with the same crossfade as the plain path).
        if (digitSpacingPx != 0f) {
            if (animEnabled && animFraction < 1f && prevText.isNotEmpty()) {
                drawSpacedRun(canvas, baseX, baseY, prevText, (1f - animFraction) * (1f - animFraction), 1f)
                drawSpacedRun(canvas, baseX, baseY, displayText, animFraction, 0.82f + 0.18f * animFraction)
            } else {
                drawSpacedRun(canvas, baseX, baseY, displayText, 1f, 1f)
            }
            return
        }

        if (animEnabled && animFraction < 1f && prevText.isNotEmpty()) {
            val oldAlpha = paint.alpha
            // Outgoing: fade out (quadratic so it clears quickly).
            val outA = (1f - animFraction) * (1f - animFraction)
            paint.alpha = (oldAlpha * outA).coerceIn(0f, 255f).toInt()
            canvas.drawText(prevText, baseX, baseY, paint)
            // Incoming: fade + scale-up pop.
            val scale = 0.82f + 0.18f * animFraction
            val pivotY = baseY + inkMid
            canvas.save()
            canvas.scale(scale, scale, baseX, pivotY)
            paint.alpha = (oldAlpha * animFraction).coerceIn(0f, 255f).toInt()
            canvas.drawText(displayText, baseX, baseY, paint)
            canvas.restore()
            paint.alpha = oldAlpha
        } else {
            canvas.drawText(displayText, baseX, baseY, paint)
        }
    }

    /**
     * Draws [text] glyph by glyph with the spacing control applied, keeping
     * the crossfade/scale transition of [drawTextWithAnim].
     */
    private fun drawSpacedRun(
        canvas: Canvas, baseX: Float, baseY: Float,
        text: String, alpha: Float, scale: Float,
    ) {
        paint.textAlign = Paint.Align.LEFT
        if (scale != 1f) {
            canvas.save()
            canvas.scale(scale, scale, baseX, baseY + inkMid)
        }
        val sp = digitSpacingPx
        val widths = FloatArray(text.length) { i -> paint.measureText(text[i].toString()) }
        var x = baseX - (widths.sum() + sp * (text.length - 1)) / 2f
        val a = (alpha * 255f).coerceIn(0f, 255f).toInt()
        val oldAlpha = paint.alpha
        for (i in text.indices) {
            paint.alpha = a
            canvas.drawText(text[i].toString(), x, baseY, paint)
            x += widths[i] + sp
        }
        paint.alpha = oldAlpha
        if (scale != 1f) canvas.restore()
        paint.textAlign = Paint.Align.CENTER
    }

    /** Distinct spring phase per element so glyphs do not move in lockstep. */
    private fun phaseFor(index: Int): Float = when (index) {
        0 -> 0f
        1 -> 0.8f
        2 -> 1.6f
        3 -> 2.4f
        else -> 3.2f
    }

    /**
     * Draws [draw] with this glyph's width/height scale applied around the
     * glyph's own centre (the preview scales with `graphicsLayer`, which is
     * centred on the node and does not affect the advance either).
     */
    private inline fun withGlyphScale(
        canvas: Canvas,
        x: Float,
        advance: Float,
        textY: Float,
        sx: Float,
        sy: Float,
        draw: () -> Unit,
    ) {
        if (sx == 1f && sy == 1f) {
            draw()
            return
        }
        canvas.save()
        canvas.scale(sx, sy, x + advance / 2f, textY + inkMid)
        draw()
        canvas.restore()
    }

    /** Shape scale for element [i] (0..4), or 1f/1f when unset. */
    private fun shapeFor(i: Int): Pair<Float, Float> {
        val s = digitShapes ?: return 1f to 1f
        val sx = s.getOrNull(i * 2) ?: 1f
        val sy = s.getOrNull(i * 2 + 1) ?: 1f
        return sx to sy
    }

    /**
     * Per-digit colour layer for every non-bubble style: lays the run out
     * glyph by glyph, colours each one, and keeps the crossfade + scale
     * transition that [drawTextWithAnim] applies on the single-colour path.
     *
     * The style's own effects (neon glow, gradient shader, outline stroke)
     * are skipped here — the settings preview renders the per-digit layer the
     * same way, as plain per-glyph colour, so preview and screensaver match.
     */
    private fun drawPerDigit(canvas: Canvas, cx: Float, textY: Float, cols: IntArray) {
        val baseX = cx
        val baseY = textY

        fun drawRun(text: String, colors: IntArray?, alpha: Float, scale: Float) {
            paint.textAlign = Paint.Align.LEFT
            if (scale != 1f) {
                canvas.save()
                canvas.scale(scale, scale, baseX, baseY + inkMid)
            }
            val sp = digitSpacingPx
            val widths = FloatArray(text.length) { i -> paint.measureText(text[i].toString()) }
            var x = baseX - (widths.sum() + sp * (text.length - 1)) / 2f
            val a = (alpha * 255f).coerceIn(0f, 255f).toInt()
            for (i in text.indices) {
                paint.color = colors?.getOrNull(i) ?: clockColor
                paint.alpha = a
                val advance = widths[i]
                val (sx, sy) = shapeFor(i)
                // Every glyph springs on its own phase, so all elements
                // wobble independently instead of the run sliding as one
                // block (R4-1: "all of them wobble correctly").
                val (dx, dy) = shakeOffset(phaseFor(i), clockSize * 0.06f * ampFor(i))
                val gx = x + dx
                val gy = baseY + dy
                withGlyphScale(canvas, gx, advance, gy, sx, sy) {
                    canvas.drawText(text[i].toString(), gx, gy, paint)
                }
                x += advance + sp
            }
            if (scale != 1f) canvas.restore()
            paint.textAlign = Paint.Align.CENTER
            paint.alpha = 255
        }

        if (animEnabled && animFraction < 1f && prevText.isNotEmpty()) {
            drawRun(prevText, null, (1f - animFraction) * (1f - animFraction), 1f)
            drawRun(displayText, cols, animFraction, 0.82f + 0.18f * animFraction)
        } else {
            drawRun(displayText, cols, 1f, 1f)
        }
    }

    // ------------------------------------------------------------------
    // Neon glow cache
    // ------------------------------------------------------------------

    private fun invalidateGlowCache() {
        glowCacheKey = null
    }

    /**
     * Renders a blurred white silhouette of the current time into an offscreen
     * bitmap (heavy [BlurMaskFilter] work done once per glyph change, ~1/min);
     * recolored cheaply per frame via a color filter for the hue cycle. Chosen
     * over RenderEffect because RenderEffect blurs the whole view (crisp digits
     * included) — we want the blur strictly behind sharp text; also works < API 31.
     */
    private fun ensureGlowBitmap(textY: Float) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val key = "$displayText|$clockSize|$w|$h|${effectiveTypeface()}"
        if (key == glowCacheKey && glowBitmap != null) return

        glowBitmap?.recycle()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val gp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = clockSize
            typeface = effectiveTypeface()
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            maskFilter = BlurMaskFilter(clockSize * 0.22f, BlurMaskFilter.Blur.NORMAL)
        }
        c.drawText(displayText, w / 2f, textY, gp)
        glowBitmap = bmp
        glowCacheKey = key
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /** Some styles dictate their own font family regardless of the user pick. */
    private fun effectiveTypeface(): Typeface {
        val base = clockTypeface ?: Typeface.DEFAULT
        // User weight first: "light" cannot be expressed as a style flag on an
        // arbitrary family, so it falls back to the platform light face when no
        // custom font is loaded.
        val weighted = when (digitWeight) {
            "bold" -> Typeface.create(base, Typeface.BOLD)
            "light" -> if (clockTypeface != null) {
                Typeface.create(base, Typeface.NORMAL)
            } else {
                Typeface.create("sans-serif-light", Typeface.NORMAL)
            }
            else -> Typeface.create(base, Typeface.NORMAL)
        }
        return when (clockStyle) {
            ClockStyle.NEON -> Typeface.create("sans-serif-thin", Typeface.NORMAL)
            ClockStyle.MONO -> Typeface.MONOSPACE
            // These two are bold by design, but "light" still wins so the
            // control is never a no-op.
            ClockStyle.GRADIENT ->
                if (digitWeight == "light") weighted else Typeface.create(weighted, Typeface.BOLD)
            ClockStyle.BUBBLE ->
                if (digitWeight == "light") weighted else Typeface.create(weighted, Typeface.BOLD)
            else -> weighted
        }
    }

    private fun lighten(color: Int, amount: Float): Int {
        val r = (Color.red(color) + (255 - Color.red(color)) * amount).toInt().coerceIn(0, 255)
        val g = (Color.green(color) + (255 - Color.green(color)) * amount).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) + (255 - Color.blue(color)) * amount).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }
}
