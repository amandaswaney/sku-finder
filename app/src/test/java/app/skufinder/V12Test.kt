package app.skufinder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V12Test {
    private var y = 0f

    private fun line(text: String, x: Float = 0f): OcrLine {
        val top = y; y += 60f
        var cx = x
        val els = text.split(" ").filter { it.isNotEmpty() }.map {
            val e = OcrElement(it, Box(cx, top, cx + it.length * 20f, top + 40f)); cx += it.length * 20f + 20f; e
        }
        return OcrLine(text, Box(x, top, cx, top + 40f), els)
    }

    @Test fun partialReturnsEveryDistinctCodeInView() {
        val ocr = listOf(line("ITEM NO: INK-30-BU"), line("ITEM NO: INK-30-RD"), line("ITEM NO: INK-30-BU"))
        val hits = SkuMatcher.findHits(ocr, listOf("INK"))
        assertEquals(listOf("INK-30-BU", "INK-30-RD"), hits.map { it.seenText })
        assertTrue(hits.all { it.kind == MatchKind.PARTIAL })
    }

    @Test fun itemNoLineRanksFirst() {
        val ocr = listOf(line("SC NO: MB22-001-2025107"), line("ITEM NO: AB-001-X"))
        val hits = SkuMatcher.findHits(ocr, listOf("001"))
        assertEquals("AB-001-X", hits.first().seenText)
        assertTrue(hits.first().labelled)
        assertFalse(hits.last().labelled)
    }

    @Test fun qtyFromNeighbouringCartonIsIgnored() {
        val sku = line("ITEM NO: ABC-1234")
        y += 2000f // the next carton's label, far below
        val other = line("QTY: 99 PCS")
        val h = SkuMatcher.findHits(listOf(sku, other), listOf("ABC-1234"))
        assertEquals(1, h.size)
        assertNull(h[0].qty)
    }

    @Test fun zoomPresetsFollowTheLenses() {
        assertEquals(listOf(1f, 2f, 3.5f, 7f), ZoomPresets.build(listOf(3.5f), 120f))       // e.g. 3.5x periscope
        assertEquals(listOf(1f, 2f, 3f, 5f, 10f), ZoomPresets.build(listOf(3f, 5f), 100f))  // 3x + 5x lenses
        assertEquals(listOf(1f, 2f, 4f), ZoomPresets.build(emptyList(), 10f))               // telephoto hidden
        assertEquals(listOf(1f, 2f), ZoomPresets.build(emptyList(), 2f))
        assertEquals(listOf(1f), ZoomPresets.build(emptyList(), 1f))
    }

    @Test fun versionCompare() {
        assertTrue(Updater.isNewer("v1.3.0", "1.2.0"))
        assertTrue(Updater.isNewer("v1.2.1", "1.2.0-debug"))
        assertFalse(Updater.isNewer("v1.2.0", "1.2.0"))
        assertFalse(Updater.isNewer("v1.1.9", "1.2.0"))
        assertTrue(Updater.isNewer("v2", "1.9.9"))
    }
}
