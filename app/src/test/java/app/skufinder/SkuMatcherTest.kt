package app.skufinder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkuMatcherTest {
    private var y = 0f

    /** Builds a line whose words sit side by side, like ML Kit returns them. */
    private fun line(text: String, x: Float = 0f): OcrLine {
        val top = y; y += 60f
        var cx = x
        val els = text.split(" ").filter { it.isNotEmpty() }.map {
            val e = OcrElement(it, Box(cx, top, cx + it.length * 20f, top + 40f)); cx += it.length * 20f + 20f; e
        }
        return OcrLine(text, Box(x, top, cx, top + 40f), els)
    }

    // The sample carton from the photo.
    private fun carton() = listOf(
        line("pointer"),
        line("SC NO : MB22-001-2025107"),
        line("ITEM NO: INK-30-BU"),
        line("QTY: 20 DOZ"),
        line("G.W.: 10.3 KGS"),
        line("N.W.: 9.6 KGS"),
        line("MEAS : 38.5X23X33 CM"),
        line("HECHO EN P.R.C."),
    )

    private fun exact(lines: List<OcrLine>, vararg t: String) =
        SkuMatcher.findHits(lines, t.toList()).filter { it.kind == MatchKind.EXACT }

    @Test fun findsSkuOnSampleCartonWithQty() {
        val h = exact(carton(), "INK-30-BU")
        assertEquals(1, h.size)
        assertEquals("20 DOZ", h[0].qty)
    }

    @Test fun typedWithoutDashesOrLowercase() {
        assertEquals(1, exact(carton(), "ink30bu").size)
        assertEquals(1, exact(carton(), "INK 30 BU").size)
    }

    @Test fun lookalikesMatch() {
        val ocr = listOf(line("ITEM NO: 1NK-3O-8U"), line("QTY: 20 DOZ"))
        assertEquals(1, exact(ocr, "INK-30-BU").size)
    }

    @Test fun ocrSplitsCodeAcrossWords() {
        val ocr = listOf(line("ITEM NO: INK- 30-BU"))
        assertEquals(1, exact(ocr, "INK-30-BU").size)
        val ocr2 = listOf(line("ITEM NO: INK - 30 - BU"))
        assertEquals(1, exact(ocr2, "INK-30-BU").size)
    }

    @Test fun labelGluedToCode() {
        assertEquals(1, exact(listOf(line("ITEMNO:INK-30-BU")), "INK-30-BU").size)
        assertEquals(1, exact(listOf(line("NOINK-30-BU")), "INK-30-BU").size)
    }

    @Test fun shorterCodeDoesNotMatchInsideLongerCode() {
        assertTrue(exact(carton(), "INK-30").isEmpty())
        assertTrue(exact(listOf(line("INK-30- BU")), "INK-30").isEmpty())
        assertTrue(exact(carton(), "30-BU").isEmpty())
        assertTrue(exact(carton(), "MB22-001").isEmpty())
    }

    @Test fun otherCodesOnTheBoxStillMatchWhenAsked() {
        assertEquals(1, exact(carton(), "MB22-001-2025107").size)
    }

    @Test fun differentSkuDoesNotMatch() {
        assertTrue(exact(carton(), "INK-30-RD").isEmpty())
        assertTrue(exact(carton(), "INK-31-BU").isEmpty())
    }

    @Test fun nearMatchIsSeparate() {
        val hits = SkuMatcher.findHits(carton(), listOf("INK-30-BL", "INK-30-BU"))
        assertEquals(MatchKind.EXACT, hits.first { it.target == "INK-30-BU" }.kind)
        assertEquals(MatchKind.NEAR, hits.first { it.target == "INK-30-BL" }.kind)
    }

    @Test fun qtyValueInSeparateBlock() {
        y = 0f
        val label = line("QTY:")
        y -= 60f
        val value = line("20 DOZ", x = 300f)
        val sku = line("INK-30-BU")
        val h = exact(listOf(sku, label, value), "INK-30-BU")
        assertEquals("20 DOZ", h[0].qty)
    }

    @Test fun noQtyOnCarton() {
        val h = exact(listOf(line("ITEM: ABC-1234")), "ABC1234")
        assertEquals(1, h.size)
        assertNull(h[0].qty)
    }

    @Test fun picksQtyNearestTheMatch() {
        val far = listOf(line("ITEM NO: AAA-111"), line("QTY: 5 PCS"))
        y += 600f
        val near = listOf(line("ITEM NO: BBB-222"), line("QTY: 12 SETS"))
        assertEquals("12 SETS", exact(far + near, "BBB-222")[0].qty)
        assertEquals("5 PCS", exact(far + near, "AAA-111")[0].qty)
    }

    // ---- Partial matching ----

    private fun partial(lines: List<OcrLine>, t: String) =
        SkuMatcher.findHits(lines, listOf(t)).filter { it.kind == MatchKind.PARTIAL }

    @Test fun partialPiecesOfSampleSkuMatch() {
        for (q in listOf("30-BU", "30BU", "INK30", "INK", "INK-30", "ink 30", "30bu")) {
            val h = partial(carton(), q)
            assertEquals("expected a partial hit for $q", 1, h.size)
            assertEquals("INK-30-BU", h[0].seenText)
            assertEquals("20 DOZ", h[0].qty)
        }
    }

    @Test fun fullCodeIsExactNotPartial() {
        val hits = SkuMatcher.findHits(carton(), listOf("INK-30-BU"))
        assertEquals(listOf(MatchKind.EXACT), hits.map { it.kind })
    }

    @Test fun partialMustSitOnSegmentBoundaries() {
        assertTrue(partial(carton(), "NK30").isEmpty())
        assertTrue(partial(carton(), "K30B").isEmpty())
        assertTrue(partial(listOf(line("PINK PAPER 500")), "INK").isEmpty())
    }

    @Test fun partialWorksWhenOcrSplitsTheCode() {
        val h = partial(listOf(line("ITEM NO: INK - 30 - BU")), "30BU")
        assertEquals(1, h.size)
        assertEquals("INK-30-BU", h[0].seenText.replace(" ", ""))
    }

    @Test fun partialWithGluedLabel() {
        assertEquals(1, partial(listOf(line("NOINK-30-BU")), "INK").size)
    }

    @Test fun partialToleratesLookalikes() {
        assertEquals(1, partial(listOf(line("ITEM NO: 1NK-3O-8U")), "30BU").size)
    }

    @Test fun twoCharPiecesAreTooShort() {
        assertTrue(SkuMatcher.findHits(carton(), listOf("BU", "30")).isEmpty())
    }

    @Test fun otherPartialDoesNotMatch() {
        assertTrue(partial(carton(), "30RD").isEmpty())
        assertTrue(partial(carton(), "INK31").isEmpty())
    }

    @Test fun oneEdit() {
        assertTrue(SkuMatcher.withinOneEdit("ABCDE", "ABCDE"))
        assertTrue(SkuMatcher.withinOneEdit("ABCDE", "ABXDE"))
        assertTrue(SkuMatcher.withinOneEdit("ABCDE", "ABDE"))
        assertTrue(!SkuMatcher.withinOneEdit("ABCDE", "AXCDY"))
    }
}
