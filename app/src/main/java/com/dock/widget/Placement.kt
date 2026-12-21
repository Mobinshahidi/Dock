package com.dock.widget

/**
 * Normalized widget rectangle: x/y/w/h as fractions of the canvas, so the
 * same numbers describe a page in either orientation before they are turned
 * into pixels.
 */
data class NRect(var x: Float = 0f, var y: Float = 0f, var w: Float = 1f, var h: Float = 1f) {
    val right: Float get() = x + w
    val bottom: Float get() = y + h

    fun copyOf(): NRect = NRect(x, y, w, h)
}

/**
 * The placement invariant (R11-1), as pure functions:
 *
 *   for every bound slot — 0 <= x, y and x+w <= 1, y+h <= 1, w,h >= min,
 *   and no two rects intersect.
 *
 * It has to hold at every visible moment (first frame, layout, move, resize,
 * drop, add, remove, orientation switch, rotation, page switch, dream start)
 * and for what is stored in prefs, so the same three functions are used to
 * sanitize on read, to resolve a layout, and to refuse an invalid commit.
 *
 * Nothing here touches Android: the widget layout can be validated in tests
 * and from a debug log without a device.
 */
object Placement {

    /**
     * Tolerance for "is this really an overlap": rects are stored with 4
     * decimals and float addition of two 4-decimal values can land a hair
     * past the edge it should touch (0.0369 + 0.3475 vs 0.3844), which used
     * to trip resolve on a layout that was actually flush and move widgets
     * that nobody touched. Half a pixel on a 1080 canvas.
     */
    private const val EPS = 0.0005f

    /** Strict intersection: two rects that merely touch are NOT overlapping. */
    fun intersects(a: NRect, b: NRect): Boolean =
        a.x < b.right - EPS && a.right > b.x + EPS &&
            a.y < b.bottom - EPS && a.bottom > b.y + EPS

    /**
     * Clamp into the canvas and enforce the minimum size. Deterministic and
     * idempotent: sanitizing twice changes nothing the second time.
     */
    fun sanitize(r: NRect, minW: Float, minH: Float): NRect {
        val maxW = 1f.coerceAtLeast(minW)
        val maxH = 1f.coerceAtLeast(minH)
        val w = r.w.coerceIn(0f, maxW).coerceAtLeast(minW.coerceAtMost(maxW))
        val h = r.h.coerceIn(0f, maxH).coerceAtLeast(minH.coerceAtMost(maxH))
        val x = r.x.coerceIn(0f, (1f - w).coerceAtLeast(0f))
        val y = r.y.coerceIn(0f, (1f - h).coerceAtLeast(0f))
        return NRect(x, y, w, h)
    }

    /** Every way a layout can break the invariant, in slot order. */
    fun violations(rects: List<NRect?>, minW: Float, minH: Float): List<String> {
        val out = ArrayList<String>()
        val live = ArrayList<Pair<Int, NRect>>()
        rects.forEachIndexed { i, r ->
            if (r == null) return@forEachIndexed
            if (r.x < -0.0001f || r.y < -0.0001f) out += "slot $i escapes top/left"
            if (r.right > 1.0001f || r.bottom > 1.0001f) out += "slot $i escapes bottom/right"
            if (r.w < minW - 0.0001f || r.h < minH - 0.0001f) out += "slot $i smaller than min"
            live += i to r
        }
        for (a in 0 until live.size) {
            for (b in a + 1 until live.size) {
                if (intersects(live[a].second, live[b].second)) {
                    out += "slots ${live[a].first}/${live[b].first} overlap"
                }
            }
        }
        return out
    }

    fun isValid(rects: List<NRect?>, minW: Float, minH: Float): Boolean =
        violations(rects, minW, minH).isEmpty()

    /**
     * Closest position to [r] that keeps [r]'s size, stays inside the canvas
     * and does not intersect any other rect, or null when the canvas is too
     * full to fit it. Candidates are the canvas edges and every sibling's
     * edges (flush against, aligned with), so the search is small and
     * deterministic.
     */
    private fun freeSpot(rects: List<NRect?>, self: Int, r: NRect): NRect? {
        val xs = LinkedHashSet<Float>()
        val ys = LinkedHashSet<Float>()
        xs += 0f
        xs += 1f - r.w
        ys += 0f
        ys += 1f - r.h
        for (i in rects.indices) {
            if (i == self) continue
            val o = rects[i] ?: continue
            xs += o.x
            xs += o.right
            xs += o.x - r.w
            xs += o.right - r.w
            ys += o.y
            ys += o.bottom
            ys += o.y - r.h
            ys += o.bottom - r.h
        }
        var best: NRect? = null
        var bestDist = Float.MAX_VALUE
        for (x0 in xs) {
            for (y0 in ys) {
                if (x0 < -0.0001f || y0 < -0.0001f) continue
                if (x0 + r.w > 1.0001f || y0 + r.h > 1.0001f) continue
                val x = x0.coerceIn(0f, (1f - r.w).coerceAtLeast(0f))
                val y = y0.coerceIn(0f, (1f - r.h).coerceAtLeast(0f))
                val cand = NRect(x, y, r.w, r.h)
                var hits = false
                for (j in rects.indices) {
                    if (j == self) continue
                    val o = rects[j] ?: continue
                    if (intersects(cand, o)) {
                        hits = true
                        break
                    }
                }
                if (hits) continue
                val d = kotlin.math.abs(cand.x - r.x) + kotlin.math.abs(cand.y - r.y)
                if (d < bestDist) {
                    bestDist = d
                    best = cand
                }
            }
        }
        return best
    }

    /**
     * Return a layout that satisfies the invariant, moving as little as
     * possible:
     *
     *  1. every rect is sanitized (bounds + minimum size);
     *  2. an overlapping pair is separated: the later rect is moved to the
     *     nearest free spot at its size, failing that the earlier one is;
     *  3. when no free spot exists at that size (three widgets on a full
     *     canvas), the later rect is shrunk a step and the search repeats,
     *     so the new widget ends up in the free strip rather than on top of
     *     a sibling. It never gives up while a smaller size still fits.
     *
     * Deterministic: the same input always produces the same output, so a
     * layout cannot oscillate between two states across reloads.
     */
    fun resolve(rects: List<NRect?>, minW: Float, minH: Float): List<NRect?> {
        val out = rects.map { it?.let { r -> sanitize(r, minW, minH) } }.toMutableList()
        val indices = out.indices.filter { out[it] != null }

        repeat(64) {
            var a = -1
            var b = -1
            outer@ for (ia in indices) {
                for (ib in indices) {
                    if (ib <= ia) continue
                    val ra = out[ia] ?: continue
                    val rb = out[ib] ?: continue
                    if (intersects(ra, rb)) {
                        a = ia
                        b = ib
                        break@outer
                    }
                }
            }
            if (a < 0) return out

            // 1. move the later rect to a free spot at its size.
            val rb = out[b] ?: return out
            freeSpot(out, b, rb)?.let {
                out[b] = it
                return@repeat
            }
            // 2. move the earlier rect instead.
            val ra = out[a] ?: return out
            freeSpot(out, a, ra)?.let {
                out[a] = it
                return@repeat
            }
            // 3. no room at these sizes: shrink the later rect a step and
            //    retry (a smaller version may fit the free strip). Once the
            //    later one is at its minimum, make room by shrinking the
            //    earlier one instead.
            if (rb.w <= minW + 0.0001f && rb.h <= minH + 0.0001f) {
                val ra2 = out[a] ?: return out
                if (ra2.w <= minW + 0.0001f && ra2.h <= minH + 0.0001f) return out
                out[a] = sanitize(
                    NRect(ra2.x, ra2.y, ra2.w * 0.85f, ra2.h * 0.85f),
                    minW,
                    minH,
                )
                return@repeat
            }
            out[b] = sanitize(
                NRect(rb.x, rb.y, rb.w * 0.85f, rb.h * 0.85f),
                minW,
                minH,
            )
        }
        return out
    }
}
