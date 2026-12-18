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
 * One digit slot's look for the BUBBLE FONTS style. The look is stored per
 * SLOT (H1, H2, M1, M2) and re-rolled only when that slot's digit changes,
 * so an unchanged digit never flickers.
 *
 * Step 1: fixed values (face = slot, neutral geometry) so the style can be
 * reviewed on device; randomisation lands in a later step.
 */
class DigitLook(val face: Int) {
    val size = 1f    // fraction of the base text size
    val sx = 1f      // horizontal stretch
    val skew = 0f    // horizontal skew
    val tilt = 0f    // degrees
    val dy = 0f      // vertical offset as a fraction of base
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
        DEFAULT, NEON, MONO, GRADIENT, OUTLINE, BUBBLE, BUBBLE_FONTS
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
            invalidateGlowCache()
            requestLayout()
            invalidate()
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
        // BUBBLE FONTS lays its run out at 4.6 * base wide (see onMeasure), so
        // the fitting size is exact instead of a text-measure approximation.
        if (clockStyle == ClockStyle.BUBBLE_FONTS) {
            return minOf(clockSize, availableWidth / 4.6f)
        }
        val text = if (displayText.isNotEmpty()) displayText else if (is24Hour) "88:88" else "8:88"
        // BUBBLE lays digits out wider (dot gap + heavy stroke); reserve margin.
        val target = if (clockStyle == ClockStyle.BUBBLE) availableWidth * 0.80f else availableWidth.toFloat()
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

    /** Paint for the BUBBLE FONTS glyphs: flat cream, tiny fused stroke. */
    private val digitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE
        strokeJoin = Paint.Join.ROUND
        color = BUBBLE_FONT_INK
    }

    /** Paint for the BUBBLE FONTS colon dots. */
    private val bubbleFontColonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BUBBLE_FONT_INK
    }

    private val tb = Rect()

    /** Fixed looks for step 1: slot i uses face i with neutral geometry. */
    private val bfLooks = arrayOf(DigitLook(0), DigitLook(1), DigitLook(2), DigitLook(3))

    // Reusable per-run buffers so onDraw allocates nothing.
    private val bfChars = CharArray(4)
    private val bfSlots = IntArray(4)
    private val bfWidths = FloatArray(4)

    init {
        BubbleFaces.init(context)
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
            duration = 1100L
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
        val decay = exp(-3.4f * shakeFraction)
        val osc = sin(shakeFraction * 26f + phase) * decay
        return Pair(shakeDirX * osc * amp, shakeDirY * osc * amp)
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
        // BUBBLE FONTS derives its base size from the view's own box:
        // base = min(width/4.6, height*0.55), so measuring 4.6 * base wide and
        // base / 0.55 tall makes that expression recover exactly this base.
        if (clockStyle == ClockStyle.BUBBLE_FONTS) {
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

        val textY = cy - (paint.fontMetrics.ascent + paint.fontMetrics.descent) / 2f

        // Per-digit colour layer wins over the style colour for every style,
        // exactly like the settings preview (5 glyphs, 24h only — the preview
        // falls back to the style colour in 12h, and so does this). The style
        // still decides HOW the glyphs are drawn, otherwise every non-bubble
        // style collapsed into the same plain fill (R6-6).
        val cols = digitColors
        if (cols != null && cols.size >= 5 && clockStyle != ClockStyle.BUBBLE &&
            clockStyle != ClockStyle.BUBBLE_FONTS && displayText.length == 5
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
            drawPerDigit(canvas, cx, textY, cols)
            return
        }

        when (clockStyle) {
            ClockStyle.DEFAULT -> drawPlain(canvas, cx, textY)
            ClockStyle.MONO -> drawPlain(canvas, cx, textY)
            ClockStyle.NEON -> drawNeon(canvas, cx, textY)
            ClockStyle.GRADIENT -> drawGradient(canvas, cx, cy, textY)
            ClockStyle.OUTLINE -> drawOutline(canvas, cx, textY)
            ClockStyle.BUBBLE -> drawBubble(canvas, cx, cy, textY)
            ClockStyle.BUBBLE_FONTS -> drawBubbleFonts(canvas)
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
     * iOS StandBy-inspired style: very heavy, rounded numerals filled with a
     * vivid horizontal gradient (centered on the chosen clock color), with the
     * colon drawn as two soft dots. Static at rest; on shake, each element
     * (HH, mm, both dots) springs independently like bouncing bubbles.
     */
    private fun drawBubble(canvas: Canvas, cx: Float, cy: Float, textY: Float) {
        val parts = displayText.split(":")
        if (parts.size < 2) { drawPlain(canvas, cx, textY); return }
        val hh = parts[0]
        val mm = parts[1]

        // Fat rounded glyphs: bold face + a heavy round stroke fused to the fill.
        paint.style = Paint.Style.FILL_AND_STROKE
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = clockSize * bubbleStrokeScale()
        paint.textAlign = Paint.Align.LEFT

        // Per-digit colors override the gradient. Works in both 12h and 24h
        // format; drawBubblePerDigit() handles the variable-width 12h hour.
        val digitCols = digitColors ?: bubbleDigitColors
        if (digitCols != null && digitCols.size >= 5) {
            drawBubblePerDigit(canvas, cx, cy, textY, hh, mm, digitCols)
            paint.textAlign = Paint.Align.CENTER
            paint.strokeWidth = 0f
            paint.style = Paint.Style.FILL
            return
        }

        val hhW = paint.measureText(hh)
        val mmW = paint.measureText(mm)
        val dotR = clockSize * 0.085f
        val gap = dotR * 3.4f
        val sp = digitSpacingPx
        // Four inter-element slots (h1| h2| colon| m1| m2).
        val totalW = hhW + gap + mmW + sp * 4f
        val startX = cx - totalW / 2f

        val (c1, c2) = bubbleGradientColors()
        paint.shader = LinearGradient(startX, 0f, startX + totalW, 0f, c1, c2, Shader.TileMode.CLAMP)

        val wHH = shakeOffset(0f, bubbleDigitAmp())
        drawBubbleRim(canvas, hh, startX + wHH.first, textY + wHH.second, clockColor, 0, sp)
        drawSpaced(canvas, hh, startX + wHH.first, textY + wHH.second, sp)
        val wMM = shakeOffset(2.4f, bubbleDigitAmp())
        val mmX = startX + hhW + sp * 3f + gap + wMM.first
        drawBubbleRim(canvas, mm, mmX, textY + wMM.second, clockColor, 3, sp)
        drawSpaced(canvas, mm, mmX, textY + wMM.second, sp)
        paint.shader = null

        // Colon dots bounce hardest.
        val dotCx = startX + hhW + sp * 2f + gap / 2f
        dotPaint.color = bubbleDotColor()
        val wTop = shakeOffset(1.1f, bubbleDotAmp())
        val wBot = shakeOffset(3.7f, bubbleDotAmp())
        canvas.drawCircle(dotCx + wTop.first, cy - dotR * 1.5f + wTop.second, dotR, dotPaint)
        canvas.drawCircle(dotCx + wBot.first, cy + dotR * 1.5f + wBot.second, dotR, dotPaint)

        paint.style = Paint.Style.FILL
        paint.strokeWidth = 0f
        paint.textAlign = Paint.Align.CENTER
    }

    /**
     * Draw each character individually in BUBBLE style with per-digit colors.
     * [hh] may be 1 digit (12h format, hours 1-9) or 2 digits (24h format, or
     * 12h hours 10-12); the single-digit case uses the "ones" digit color (H2)
     * since there's no tens digit to color separately.
     */
    private fun drawBubblePerDigit(
        canvas: Canvas, cx: Float, cy: Float, textY: Float,
        hh: String, mm: String, cols: IntArray
    ) {
        val dotR = clockSize * 0.085f
        val gap = dotR * 3.4f
        val sp = digitSpacingPx
        val hhW = paint.measureText(hh)
        val mmW = paint.measureText(mm)
        val totalW = hhW + gap + mmW
        // Every element is pushed one slot further by the spacing control
        // (h1=0, h2=1, colon=2, m1=3, m2=4), so pull the run back by two
        // slots to keep it centred.
        val startX = cx - totalW / 2f - sp * 2f

        if (hh.length >= 2) {
            // First hour digit
            val h1 = hh.substring(0, 1)
            val d1 = shakeOffset(0f, bubbleDigitAmp())
            paint.color = cols[0]
            val h1W1 = paint.measureText(h1)
            val (s0x, s0y) = shapeFor(0)
            val x1 = startX + d1.first
            drawBubbleRim(canvas, h1, x1, textY + d1.second, cols[0], 0, 0f)
            withGlyphScale(canvas, x1, h1W1, textY + d1.second, s0x, s0y) {
                canvas.drawText(h1, x1, textY + d1.second, paint)
            }

            // Second hour digit
            val h2 = hh.substring(1)
            val h1W = paint.measureText(h1)
            val d2 = shakeOffset(0.8f, bubbleDigitAmp())
            paint.color = cols[1]
            val h2W = paint.measureText(h2)
            val (s1x, s1y) = shapeFor(1)
            val x2 = startX + h1W + sp + d2.first
            drawBubbleRim(canvas, h2, x2, textY + d2.second, cols[1], 1, 0f)
            withGlyphScale(canvas, x2, h2W, textY + d2.second, s1x, s1y) {
                canvas.drawText(h2, x2, textY + d2.second, paint)
            }
        } else {
            // Single-digit 12h hour (1-9): draw with the "ones" digit color.
            val d2 = shakeOffset(0.8f, bubbleDigitAmp())
            paint.color = cols[1]
            val hhW1 = paint.measureText(hh)
            val (s1x, s1y) = shapeFor(1)
            val xh = startX + sp + d2.first
            drawBubbleRim(canvas, hh, xh, textY + d2.second, cols[1], 1, 0f)
            withGlyphScale(canvas, xh, hhW1, textY + d2.second, s1x, s1y) {
                canvas.drawText(hh, xh, textY + d2.second, paint)
            }
        }

        // Colon dots
        val dotCx = startX + hhW + sp * 2f + gap / 2f
        dotPaint.color = cols[2]
        val dTop = shakeOffset(1.1f, bubbleDotAmp())
        val dBot = shakeOffset(3.7f, bubbleDotAmp())
        val (s2x, s2y) = shapeFor(2)
        val scaleDots = s2x != 1f || s2y != 1f
        if (scaleDots) {
            canvas.save()
            canvas.scale(s2x, s2y, dotCx, cy)
        }
        canvas.drawCircle(dotCx + dTop.first, cy - dotR * 1.5f + dTop.second, dotR, dotPaint)
        canvas.drawCircle(dotCx + dBot.first, cy + dotR * 1.5f + dBot.second, dotR, dotPaint)
        if (scaleDots) canvas.restore()

        // First minute digit
        val m1 = mm.substring(0, 1)
        val d3 = shakeOffset(2.4f, bubbleDigitAmp())
        paint.color = cols[3]
        val m1W1 = paint.measureText(m1)
        val (s3x, s3y) = shapeFor(3)
        val x3 = startX + hhW + sp * 3f + gap + d3.first
        drawBubbleRim(canvas, m1, x3, textY + d3.second, cols[3], 3, 0f)
        withGlyphScale(canvas, x3, m1W1, textY + d3.second, s3x, s3y) {
            canvas.drawText(m1, x3, textY + d3.second, paint)
        }

        // Second minute digit
        val m2 = mm.substring(1)
        val m1W = paint.measureText(m1)
        val d4 = shakeOffset(3.2f, bubbleDigitAmp())
        paint.color = cols[4]
        val m2W = paint.measureText(m2)
        val (s4x, s4y) = shapeFor(4)
        val x4 = startX + hhW + sp * 4f + gap + m1W + d4.first
        drawBubbleRim(canvas, m2, x4, textY + d4.second, cols[4], 4, 0f)
        withGlyphScale(canvas, x4, m2W, textY + d4.second, s4x, s4y) {
            canvas.drawText(m2, x4, textY + d4.second, paint)
        }

        paint.style = Paint.Style.FILL
        paint.strokeWidth = 0f
    }

    /**
     * BUBBLE FONTS: the wall-clock style. Flat cobalt background, cream fat
     * bubbly numerals (one of six bundled faces per slot), two-dot colon, and
     * a loose centered row. The size comes from the view's own box rather
     * than text metrics, so every surface renders the same layout.
     */
    private fun drawBubbleFonts(canvas: Canvas) {
        canvas.drawColor(BUBBLE_FONT_BG)
        val cy = height / 2f
        // The existing minute-change crossfade, reused: the outgoing time
        // fades out quadratically while the incoming one fades in.
        if (animEnabled && animFraction < 1f && prevText.isNotEmpty()) {
            val outA = ((1f - animFraction) * (1f - animFraction) * 255f).toInt()
            val inA = (animFraction * 255f).toInt()
            drawBubbleFontsRun(canvas, prevText, outA, cy)
            drawBubbleFontsRun(canvas, displayText, inA, cy)
        } else {
            drawBubbleFontsRun(canvas, displayText, 255, cy)
        }
    }

    /** Draws one HH:mm run using the shared, allocation-free buffers. */
    private fun drawBubbleFontsRun(canvas: Canvas, text: String, alpha: Int, cy: Float) {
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

        var base = minOf(width / 4.6f, height * 0.55f)
        var sumW = 0f
        for (i in 0 until n) {
            val look = bfLooks[bfSlots[i]]
            digitPaint.typeface = BubbleFaces.faces[look.face]
            digitPaint.textSize = base * look.size
            bfWidths[i] = digitPaint.measureText(bfChars[i].toString()) * look.sx
            sumW += bfWidths[i]
        }
        var gap = base * 0.06f
        var colonW = base * 0.35f
        var total = sumW + colonW + n * gap
        // wrap_content gives the view the box it asked for, but a parent with
        // an EXACTLY width (or an unusually wide run) can be narrower: shrink
        // proportionally instead of overflowing.
        if (total > width) {
            val k = width / total
            base *= k
            for (i in 0 until n) bfWidths[i] *= k
            gap *= k
            colonW *= k
            total = width.toFloat()
        }

        var x = (width - total) / 2f
        for (i in 0 until n) {
            val look = bfLooks[bfSlots[i]]
            drawBubbleFontGlyph(canvas, bfChars[i].toString(), look, x + bfWidths[i] / 2f, cy, base, alpha)
            x += bfWidths[i] + gap
            if (i + 1 == hourDigits) {
                bubbleFontColonPaint.alpha = alpha
                canvas.drawCircle(x + colonW / 2f, cy - base * 0.18f, base * 0.065f, bubbleFontColonPaint)
                canvas.drawCircle(x + colonW / 2f, cy + base * 0.18f, base * 0.065f, bubbleFontColonPaint)
                x += colonW + gap
            }
        }
    }

    /** Draws one glyph centred on (cx, cy) with its own look and alpha. */
    private fun drawBubbleFontGlyph(
        canvas: Canvas, ch: String, look: DigitLook,
        cx: Float, cy: Float, base: Float, alpha: Int,
    ) {
        digitPaint.typeface = BubbleFaces.faces[look.face]
        digitPaint.textSize = base * look.size
        digitPaint.strokeWidth = base * look.size * 0.015f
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

    /** Draws [text] left-aligned from [x], adding [sp] px between glyphs. */
    private fun drawSpaced(canvas: Canvas, text: String, x: Float, y: Float, sp: Float) {
        if (sp == 0f) {
            canvas.drawText(text, x, y, paint)
            return
        }
        var cursor = x
        for (ch in text) {
            val glyph = ch.toString()
            canvas.drawText(glyph, cursor, y, paint)
            cursor += paint.measureText(glyph) + sp
        }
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
            val pivotY = baseY - clockSize * 0.33f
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
            canvas.scale(scale, scale, baseX, baseY - clockSize * 0.33f)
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
        val fm = paint.fontMetrics
        canvas.save()
        canvas.scale(sx, sy, x + advance / 2f, textY + (fm.ascent + fm.descent) / 2f)
        draw()
        canvas.restore()
    }

    /**
     * Stroke fused into the fill that makes BUBBLE read as fat rounded
     * numerals. The budget is tight: the stroke is centred on the glyph
     * outline, so it eats the counter (the hole in 0/4/6/8/9) exactly as much
     * as it fattens the stroke, and his custom font (JetBrains Mono, dotted
     * zero) only has ~36px of counter per side at clockSize 447px. Measured
     * offline with that TTF at 447px: 0.18 (what he had) and 0.14 leave no
     * gap at all — a solid disc — while 0.05 leaves ~13px and 0.035 ~20px.
     * So the stroke only rounds the shape; the weight comes from
     * Typeface.BOLD, which is what the Digit weight control drives.
     */
    private fun bubbleStrokeScale(): Float = when (digitWeight) {
        "light" -> 0.02f
        "bold" -> 0.05f
        else -> 0.035f
    }

    /** BUBBLE springs harder than every other style (R4-5: "more wobble"). */
    private fun bubbleDigitAmp(): Float = clockSize * 0.10f

    /** The colon dots bounce hardest of all. */
    private fun bubbleDotAmp(): Float = clockSize * 0.17f

    /**
     * Bubble's soft edge (R7-4): a lighter, wider stroke drawn UNDER the
     * glyph so the numeral reads puffy and round instead of sitting in a
     * filled box. It grows outward from the outline, so the counter only
     * loses the inner half of it — which the glyph then covers anyway.
     */
    private fun drawBubbleRim(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        color: Int,
        startIndex: Int,
        sp: Float,
    ) {
        val savedStyle = paint.style
        val savedStroke = paint.strokeWidth
        val savedColor = paint.color
        val savedAlpha = paint.alpha
        paint.style = Paint.Style.STROKE
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeCap = Paint.Cap.ROUND
        // Alpha stays 255 on purpose: at a lower alpha the lightened tint
        // composites down to a dark halo over the black screensaver, which
        // reads as a shadow instead of the soft edge BUBBLE wants. The stroke
        // is centred, so half of it reaches into the counter — 6% of the clock
        // size keeps that inside the range where 0/4/6/8/9 stay open.
        paint.strokeWidth = clockSize * 0.06f
        paint.color = lighten(color, 0.35f)
        paint.alpha = 255
        var cursor = x
        for (i in text.indices) {
            val ch = text[i].toString()
            val advance = paint.measureText(ch)
            val (sx, sy) = shapeFor(startIndex + i)
            withGlyphScale(canvas, cursor, advance, y, sx, sy) {
                canvas.drawText(ch, cursor, y, paint)
            }
            cursor += advance + sp
        }
        paint.style = savedStyle
        paint.strokeWidth = savedStroke
        paint.color = savedColor
        paint.alpha = savedAlpha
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
                canvas.scale(scale, scale, baseX, baseY - clockSize * 0.33f)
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
                val (dx, dy) = shakeOffset(phaseFor(i), clockSize * 0.06f)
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

    private fun bubbleGradientColors(): Pair<Int, Int> {
        val hsv = FloatArray(3)
        Color.colorToHSV(clockColor, hsv)
        val s = maxOf(hsv[1], 0.72f)
        val v = if (dimmed) minOf(hsv[2], 0.6f) else maxOf(hsv[2], 0.9f)
        val h = hsv[0]
        val c1 = Color.HSVToColor(floatArrayOf((h - 28f + 360f) % 360f, s, v))
        val c2 = Color.HSVToColor(floatArrayOf((h + 28f) % 360f, s, v))
        return Pair(c1, c2)
    }

    private fun bubbleDotColor(): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(clockColor, hsv)
        return Color.HSVToColor(floatArrayOf(hsv[0], hsv[1] * 0.18f, if (dimmed) 0.55f else 0.92f))
    }

    private fun lighten(color: Int, amount: Float): Int {
        val r = (Color.red(color) + (255 - Color.red(color)) * amount).toInt().coerceIn(0, 255)
        val g = (Color.green(color) + (255 - Color.green(color)) * amount).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) + (255 - Color.blue(color)) * amount).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    companion object {
        /** BUBBLE FONTS palette — the two knobs for this style. */
        val BUBBLE_FONT_BG = 0xFF1B1FD6.toInt()   // cobalt blue face
        val BUBBLE_FONT_INK = 0xFFF2ECC6.toInt()  // cream numerals
    }
}
