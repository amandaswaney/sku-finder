package app.skufinder

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Rectangle in preview (view) pixel coordinates. Plain class so the matcher is unit-testable on the JVM. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val cx get() = (left + right) / 2f
    val cy get() = (top + bottom) / 2f
    val height get() = bottom - top
    fun union(o: Box) = Box(min(left, o.left), min(top, o.top), max(right, o.right), max(bottom, o.bottom))
}

data class OcrElement(val text: String, val box: Box?)
data class OcrLine(val text: String, val box: Box?, val elements: List<OcrElement>, val confidence: Float = 1f)

enum class MatchKind { EXACT, NEAR }

data class MatchHit(
    val target: String,       // the SKU as the user typed it
    val kind: MatchKind,
    val seenText: String,     // what the camera actually read
    val box: Box?,
    val qty: String?,
)

object SkuNormalizer {
    /** Characters OCR commonly confuses; both sides are folded to the same canonical char. */
    private val lookalikes = mapOf(
        'O' to '0', 'Q' to '0',
        'I' to '1', 'L' to '1',
        'S' to '5', 'B' to '8', 'Z' to '2',
    )

    /** Uppercase letters and digits only: drops dashes of any kind, spaces, dots and other punctuation. */
    fun strict(s: String): String = buildString {
        for (c in s.uppercase()) {
            val ch = if (c == '|') 'I' else c
            if (ch in 'A'..'Z' || ch in '0'..'9') append(ch)
        }
    }

    /** [strict] plus look-alike folding, used for comparisons. */
    fun fuzzy(s: String): String = strict(s).map { lookalikes[it] ?: it }.joinToString("")
}

object SkuMatcher {
    const val MIN_LENGTH = 4
    const val NEAR_MIN_LENGTH = 6

    // These split tokens outright. Dashes, dots, slashes and underscores do not: they are part of a code,
    // so "INK-30" can never match inside "INK-30-BU".
    private val hardSeparators = Regex("[\\s:;,()\\[\\]#=*]+")
    private val softChars = setOf('-', '–', '—', '‐', '‑', '.', '/', '_', '\\', '~')

    // Labels OCR sometimes glues onto the code, e.g. "NO:INK-30-BU" read as "NOINK30BU".
    private val labelPrefixes = listOf(
        "ITEMNO", "ITEM", "NO", "SKU", "ART", "ARTNO", "ARTICLE", "MODEL", "MODELNO", "STYLE",
        "STYLENO", "REF", "CODE", "PN", "PARTNO", "CAT", "CATNO",
    ).map { SkuNormalizer.fuzzy(it) }.sortedByDescending { it.length }

    private data class Token(val raw: String, val fuzzy: String, val box: Box?, var softBefore: Boolean = false, var softAfter: Boolean = false)

    private fun tokenize(line: OcrLine): List<Token> {
        val elements = line.elements.ifEmpty { listOf(OcrElement(line.text, line.box)) }
        val tokens = ArrayList<Token>()
        for (el in elements) {
            el.text.split(hardSeparators).filter { it.isNotEmpty() }.forEach { piece ->
                tokens += Token(piece, SkuNormalizer.fuzzy(piece), el.box)
            }
        }
        // A boundary is "soft" when a dash/dot touches it: the code continues across it.
        for (i in 0 until tokens.size - 1) {
            val a = tokens[i].raw
            val b = tokens[i + 1].raw
            if (a.last() in softChars || b.first() in softChars) {
                tokens[i].softAfter = true
                tokens[i + 1].softBefore = true
            }
        }
        return tokens.filter { it.fuzzy.isNotEmpty() || it.softBefore || it.softAfter }
    }

    /** Finds every target in all recognised text. [targets] are the SKUs as typed. */
    fun findHits(lines: List<OcrLine>, targets: List<String>): List<MatchHit> {
        val wanted = targets.map { it to SkuNormalizer.fuzzy(it) }.filter { it.second.length >= MIN_LENGTH }
        if (wanted.isEmpty()) return emptyList()
        val maxLen = wanted.maxOf { it.second.length } + 6
        val exact = LinkedHashMap<String, MatchHit>()
        val near = LinkedHashMap<String, MatchHit>()

        for (line in lines) {
            val tokens = tokenize(line)
            for (i in tokens.indices) {
                if (tokens[i].softBefore) continue
                val sb = StringBuilder()
                val raw = StringBuilder()
                var box: Box? = null
                for (j in i until min(tokens.size, i + 6)) {
                    val t = tokens[j]
                    sb.append(t.fuzzy)
                    if (raw.isNotEmpty()) raw.append(' ')
                    raw.append(t.raw)
                    box = when {
                        box == null -> t.box
                        t.box == null -> box
                        else -> box.union(t.box)
                    }
                    if (sb.length > maxLen) break
                    if (t.softAfter) continue // code continues; not a valid end
                    val span = sb.toString()
                    for ((target, tf) in wanted) {
                        if (target in exact) continue
                        if (span == tf || (i == j && stripLabel(span) == tf)) {
                            exact[target] = MatchHit(target, MatchKind.EXACT, raw.toString(), box, null)
                        } else if (target !in near && tf.length >= NEAR_MIN_LENGTH &&
                            abs(span.length - tf.length) <= 1 && withinOneEdit(span, tf)
                        ) {
                            near[target] = MatchHit(target, MatchKind.NEAR, raw.toString(), box, null)
                        }
                    }
                }
            }
        }
        val result = exact.values.map { it.copy(qty = findQty(lines, it.box)) }.toMutableList()
        near.values.filter { it.target !in exact }.forEach { result += it }
        return result
    }

    private fun stripLabel(span: String): String? {
        for (p in labelPrefixes) if (span.length > p.length && span.startsWith(p)) return span.substring(p.length)
        return null
    }

    /** True when a and b differ by at most one substitution, insertion or deletion. */
    fun withinOneEdit(a: String, b: String): Boolean {
        if (abs(a.length - b.length) > 1) return false
        var i = 0
        var j = 0
        var edits = 0
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) { i++; j++; continue }
            if (++edits > 1) return false
            when {
                a.length > b.length -> i++
                a.length < b.length -> j++
                else -> { i++; j++ }
            }
        }
        edits += (a.length - i) + (b.length - j)
        return edits <= 1
    }

    // "QTY", "Q'TY", "QUANTITY", plus the common misread "OTY".
    private val qtyLabel = Regex("(?<![A-Z])(?:[QO0][\\s'.]?T[\\s'.]?Y|QUANTITY|QUANTITE|CANTIDAD|CANT)(?![A-Z])[\\s.:#=]*(.*)")

    /** Reads the quantity printed nearest to [near] (the matched SKU), e.g. "20 DOZ". */
    fun findQty(lines: List<OcrLine>, near: Box?): String? {
        data class Cand(val value: String, val box: Box?)
        val cands = ArrayList<Cand>()
        for (line in lines) {
            val m = qtyLabel.find(line.text.uppercase()) ?: continue
            var value = m.groupValues[1].trim()
            if (!value.any { it.isDigit() }) {
                // Value printed as a separate block to the right of the label.
                val lb = line.box ?: continue
                val right = lines.filter { o ->
                    val b = o.box
                    o !== line && b != null && b.left >= lb.left + (lb.right - lb.left) * 0.5f &&
                        abs(b.cy - lb.cy) < lb.height * 0.7f
                }.sortedBy { it.box!!.left }
                value = (value + " " + right.joinToString(" ") { it.text }).trim()
            }
            if (value.any { it.isDigit() }) cands += Cand(clean(value), line.box)
        }
        if (cands.isEmpty()) return null
        if (near == null) return cands.first().value
        return cands.minBy { c -> c.box?.let { hypot(it.cx - near.cx, it.cy - near.cy) } ?: Float.MAX_VALUE }.value
    }

    private fun clean(v: String): String {
        val s = v.trim().trimStart(':', '.', '-', ' ').replace(Regex("\\s+"), " ")
        return if (s.length > 24) s.substring(0, 24).trim() + "…" else s
    }
}
