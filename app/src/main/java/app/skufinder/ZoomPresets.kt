package app.skufinder

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Zoom buttons that match the phone's real lenses, like the stock camera: 1x, 2x (a clean crop of the main
 * sensor), each telephoto lens the phone lets apps use, and double the longest telephoto.
 * E.g. a 3.5x telephoto gives 1x, 2x, 3.5x, 7x; 3x + 5x lenses give 1x, 2x, 3x, 5x, 10x.
 */
object ZoomPresets {
    fun build(lensRatios: List<Float>, maxZoom: Float): List<Float> {
        val out = ArrayList<Float>()
        fun add(r: Float) {
            val v = (r * 10).roundToInt() / 10f
            if (v <= maxZoom + 0.01f && out.none { abs(it - v) < 0.3f }) out += v
        }
        add(1f)
        add(2f)
        val teles = lensRatios.filter { it >= 1.4f }.sorted()
        teles.forEach { add(it) }
        val longest = teles.lastOrNull()
        if (longest != null) {
            if (longest * 2 <= 12f) add(longest * 2)
        } else if (maxZoom >= 4f) {
            add(4f) // no telephoto exposed to apps: a modest crop still reads small print
        }
        return out.sorted()
    }

    fun label(r: Float): String = if (r == r.toInt().toFloat()) "${r.toInt()}x" else "${r}x"
}
