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

    /** Strict intersection: two rects that merely touch are NOT overlapping. */
    fun intersects(a: NRect, b: NRect): Boolean =
        a.x < b.right && a.right > b.x && a.y < b.bottom && a.bottom > b.y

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
     * Return a layout that satisfies the invariant, moving as little as
     * possible:
     *
     *  1. every rect is sanitized (bounds + minimum size);
     *  2. overlapping pairs are separated along the cheapest axis that keeps
     *     the moved rect inside the canvas;
     *  3. if nothing fits — only possible when the canvas really is too small
     *     for the minimum sizes — the offending rect is shrunk toward its
     *     minimum until it does, and its position re-clamped.
     *
     * Deterministic: the same input always produces the same output, so a
     * layout cannot oscillate between two states across reloads.
     */
    fun resolve(rects: List<NRect?>, minW: Float, minH: Float): List<NRect?> {
        val out = rects.map { it?.let { r -> sanitize(r, minW, minH) } }.toMutableList()
        val indices = out.indices.filter { out[it] != null }

        repeat(24) {
            var fixed = false
            outer@ for (a in indices.indices) {
                for (b in a + 1 until indices.size) {
                    val ia = indices[a]
                    val ib = indices[b]
                    val ra = out[ia] ?: continue
                    val rb = out[ib] ?: continue
                    if (!intersects(ra, rb)) continue

                    // Cheapest move that clears this sibling and stays inside.
                    val pushes = listOf(
                        (ra.right - rb.x) to 0f,
                        (ra.x - rb.right) to 0f,
                        0f to (ra.bottom - rb.y),
                        0f to (ra.y - rb.bottom),
                    )
                    val chosen = pushes
                        .filter { (dx, dy) ->
                            val nx = rb.x + dx
                            val ny = rb.y + dy
                            nx >= 0f && ny >= 0f &&
                                nx + rb.w <= 1f && ny + rb.h <= 1f
                        }
                        .minByOrNull { (dx, dy) -> kotlin.math.abs(dx) + kotlin.math.abs(dy) }

                    if (chosen != null) {
                        out[ib] = NRect(rb.x + chosen.first, rb.y + chosen.second, rb.w, rb.h)
                        fixed = true
                        continue@outer
                    }

                    // No room to move: shrink toward the minimum instead.
                    if (rb.w > minW + 0.0001f || rb.h > minH + 0.0001f) {
                        val nw = (rb.w * 0.85f).coerceAtLeast(minW)
                        val nh = (rb.h * 0.85f).coerceAtLeast(minH)
                        out[ib] = sanitize(NRect(rb.x, rb.y, nw, nh), minW, minH)
                        fixed = true
                        continue@outer
                    }
                }
            }
            if (!fixed) return@repeat
        }
        return out
    }
}
