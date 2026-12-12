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

/**
 * EXACT: the whole printed code equals what was typed.
 * PARTIAL: what was typed is a piece of a longer printed code (e.g. "30BU" inside "INK-30-BU").
 * NEAR: one character off; shown as a hint only, never counted as found.
 */
enum class MatchKind { EXACT, PARTIAL, NEAR }

data class MatchHit(
    val target: String,       // the SKU as the user typed it
    val kind: MatchKind,
    val seenText: String,     // what the camera actually read (for PARTIAL: the full printed code)
    val box: Box?,
    val qty: String?,
    /** True when the code sits on a line labelled ITEM / SKU / ART / MODEL..., i.e. most likely the product code. */
    val labelled: Boolean = false,
) {
    /** Normalised full code, used to tell different cartons apart for open-ended partial searches. */
    val code: String get() = SkuNormalizer.fuzzy(seenText)
}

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
    /** Shortest typed SKU we search for. 3 so short pieces like "INK" work; these can match many cartons. */
    const val MIN_LENGTH = 3
    const val NEAR_MIN_LENGTH = 6
    /** Searches shorter than this get a "may match many cartons" warning. */
    const val SHORT_WARN_LENGTH = 5
    private const val QTY_REACH_LINES = 6f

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
        // Partial: every distinct code per target (one search like "INK" can hit several cartons in view),
        // product-code lines (ITEM NO etc.) first.
        val partial = ArrayList<MatchHit>()
        val pending = wanted.filter { it.first !in exact }
        if (pending.isNotEmpty()) for (line in lines) {
            findPartials(tokenize(line), pending, labelLine.containsMatchIn(line.text.uppercase()), partial)
        }
        partial.sortByDescending { it.labelled }
        val partialTargets = partial.map { it.target }.toSet()

        val result = (exact.values + partial).map { it.copy(qty = findQty(lines, it.box)) }.toMutableList()
        near.values.filter { it.target !in exact && it.target !in partialTargets }.forEach { result += it }
        return result
    }

    /**
     * Partial matching: the typed SKU is a piece of a longer printed code. The piece must start and end on a
     * segment boundary of the printed text: a dash/dot/space, the edge of a word, or a switch between letters
     * and digits. For INK-30-BU that allows "INK", "INK30", "30BU", "30-BU", "BU" (too short, though), but
     * not "NK30" or "K-30", and "INK" will not fire on the word "PINK".
     */
    private val labelLine = Regex("(?<![A-Z])(ITEM|SKU|ART|ARTICLE|MODEL|STYLE|REF|PART|CAT|PRODUCT)(?![A-Z])")

    private fun findPartials(tokens: List<Token>, wanted: List<Pair<String, String>>, labelled: Boolean, out: MutableList<MatchHit>) {
        if (tokens.isEmpty()) return
        val all = StringBuilder()
        val bounds = HashSet<Int>()
        val tokenAt = ArrayList<Int>() // token index of each char in [all]
        tokens.forEachIndexed { ti, t ->
            val start = all.length
            bounds += start
            var prevLetter: Boolean? = null
            for (c0 in t.raw.uppercase()) {
                val c = if (c0 == '|') 'I' else c0
                val letter = c in 'A'..'Z'
                if (!letter && c !in '0'..'9') { bounds += all.length; prevLetter = null; continue }
                if (prevLetter != null && prevLetter != letter) bounds += all.length
                all.append(SkuNormalizer.fuzzy(c.toString()))
                tokenAt += ti
                prevLetter = letter
            }
            // A label glued onto the code, e.g. "NOINK30BU": the end of the label counts as a boundary.
            val f = all.substring(start)
            labelPrefixes.firstOrNull { f.length > it.length && f.startsWith(it) }?.let { bounds += start + it.length }
            bounds += all.length
        }
        val text = all.toString()
        for ((target, tf) in wanted) {
            var from = 0
            while (true) {
                val at = text.indexOf(tf, from)
                if (at < 0) break
                from = at + 1
                val end = at + tf.length
                if (at !in bounds || end !in bounds) continue
                // Widen to the whole printed code the match sits in, so the user sees what was really read.
                var a = tokenAt[at]
                var b = tokenAt[end - 1]
                while (a > 0 && tokens[a].softBefore) a--
                while (b < tokens.size - 1 && tokens[b].softAfter) b++
                var box: Box? = null
                val seen = StringBuilder()
                for (k in a..b) {
                    val t = tokens[k]
                    if (seen.isNotEmpty() && !t.softBefore) seen.append(' ')
                    seen.append(t.raw)
                    box = when {
                        box == null -> t.box
                        t.box == null -> box
                        else -> box.union(t.box)
                    }
                }
                val hit = MatchHit(target, MatchKind.PARTIAL, seen.toString(), box, null, labelled)
                if (out.none { it.target == target && it.code == hit.code }) out += hit
                from = maxOf(from, end)
            }
        }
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
        // Only trust a QTY printed on the same label: within a few text-lines' height of the code, so a
        // neighbouring carton's quantity is never reported.
        val reachY = near.height * QTY_REACH_LINES
        val reachX = maxOf(near.right - near.left, near.height * 10f) * 1.5f
        return cands
            .filter { c -> c.box == null || (abs(c.box.cy - near.cy) <= reachY && abs(c.box.cx - near.cx) <= reachX) }
            .minByOrNull { c -> c.box?.let { hypot(it.cx - near.cx, it.cy - near.cy) } ?: Float.MAX_VALUE }?.value
    }

    private fun clean(v: String): String {
        val s = v.trim().trimStart(':', '.', '-', ' ').replace(Regex("\\s+"), " ")
        return if (s.length > 24) s.substring(0, 24).trim() + "…" else s
    }
}
