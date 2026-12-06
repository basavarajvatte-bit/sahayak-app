package com.sahayak.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfLogicTest {
    @Test fun zoomSteps() {
        assertEquals(1.5f, PdfLogic.zoomIn(1.0f))
        assertEquals(3.0f, PdfLogic.zoomIn(3.0f))
        assertEquals(1.0f, PdfLogic.zoomOut(1.5f))
        assertEquals(1.0f, PdfLogic.zoomOut(1.0f))
        assertEquals(2.0f, PdfLogic.doubleTapZoom(1.0f))
        assertEquals(1.0f, PdfLogic.doubleTapZoom(2.0f))
        assertEquals(1.0f, PdfLogic.doubleTapZoom(1.5f))
    }

    @Test fun labelsAndTitles() {
        assertEquals("Page 3 / 12", PdfLogic.pageLabel(3, 12))
        assertEquals("Page 12 / 12", PdfLogic.pageLabel(20, 12))
        assertEquals("", PdfLogic.pageLabel(1, 0))
        assertEquals("Bill march", PdfLogic.title("Bill march.pdf"))
        assertEquals("report", PdfLogic.title("/x/y/report.PDF"))
        assertEquals("PDF", PdfLogic.title(null))
    }

    @Test fun bitmapKeepsShapeAndLimit() {
        val (w, h) = PdfLogic.bitmapSize(1000, 1f, 595, 842)
        assertEquals(1000, w)
        assertEquals(1415, h)
        val (bw, bh) = PdfLogic.bitmapSize(1080, 3f, 595, 842)
        assertTrue(bw.toLong() * bh <= 12_000_000)
        assertEquals(842.0 / 595, bh.toDouble() / bw, 0.01)
    }

    @Test fun findIgnoresCaseAndSpaces() {
        val pages = listOf("Total amount Rs 500", "nothing here", "TOTAL  bill and total")
        val m = PdfLogic.find(pages, "  total ")
        assertEquals(listOf(0, 2, 2), m.map { it.page })
        assertEquals(0, m[0].start)
        assertEquals(5, m[0].end)
        assertEquals(2, PdfLogic.find(pages, "Rs 500").size + PdfLogic.find(pages, "bill").size)
        assertTrue(PdfLogic.find(pages, "").isEmpty())
        assertEquals("Nahi mila", PdfLogic.resultLabel(0, 0))
        assertEquals("3 / 17", PdfLogic.resultLabel(2, 17))
    }

    @Test fun progressAndResume() {
        assertEquals(0, PdfLogic.percent(5, 0))
        assertEquals(50, PdfLogic.percent(50, 100))
        assertEquals(100, PdfLogic.percent(300, 100))
        assertTrue(PdfLogic.isHeavy(500_000_000L, 1000))
        assertTrue(!PdfLogic.isHeavy(5_000_000L, 1000))
        assertTrue(!PdfLogic.isHeavy(10L, 0))
        assertEquals("a.pdf#99", PdfLogic.resumeKey("a.pdf", 99))
        assertEquals(12 to 2.0f, PdfLogic.unpackResume(PdfLogic.packResume(12, 2.0f)))
        assertEquals(null, PdfLogic.unpackResume("kharab"))
        assertEquals(null, PdfLogic.unpackResume(null))
        assertEquals(null, PdfLogic.unpackResume("-1|1.0"))
        assertEquals(null, PdfLogic.unpackResume("3|99"))
    }

    @Test fun splitRangesAreEvenAndComplete() {
        // 100 pages, 4 parts -> 25 har ek
        assertEquals(listOf(1..25, 26..50, 51..75, 76..100), PdfLogic.splitRanges(1, 100, 4))
        // 10 pages, 3 parts -> 4, 3, 3 (bachi hui page pehle part me)
        assertEquals(listOf(1..4, 5..7, 8..10), PdfLogic.splitRanges(1, 10, 3))
        // beech ka hissa: page 11 se 20, 2 parts
        assertEquals(listOf(11..15, 16..20), PdfLogic.splitRanges(11, 20, 2))
        // ek hi part = poora hissa
        assertEquals(listOf(5..9), PdfLogic.splitRanges(5, 9, 1))
        // har page alag
        assertEquals(listOf(1..1, 2..2, 3..3), PdfLogic.splitRanges(1, 3, 3))
        // galat input
        assertTrue(PdfLogic.splitRanges(1, 3, 4).isEmpty())
        assertTrue(PdfLogic.splitRanges(5, 2, 1).isEmpty())
        assertTrue(PdfLogic.splitRanges(1, 3, 0).isEmpty())
        // koi page chhute ya dohre nahi
        val r = PdfLogic.splitRanges(3, 97, 7)
        assertEquals((3..97).toList(), r.flatMap { it.toList() })
    }

    @Test fun splitCheckMessages() {
        assertEquals(null, PdfLogic.splitCheck(1, 100, 2, 100))
        assertEquals(null, PdfLogic.splitCheck(1, 1, 1, 1))
        assertTrue(PdfLogic.splitCheck(1, 10, 2, 0)!!.contains("PDF kholo"))
        assertTrue(PdfLogic.splitCheck(null, 10, 2, 10) != null)
        assertTrue(PdfLogic.splitCheck(1, null, 2, 10) != null)
        assertTrue(PdfLogic.splitCheck(1, 10, null, 10) != null)
        assertTrue(PdfLogic.splitCheck(0, 10, 2, 10) != null)
        assertTrue(PdfLogic.splitCheck(1, 11, 2, 10) != null)
        assertTrue(PdfLogic.splitCheck(8, 3, 2, 10) != null)
        assertTrue(PdfLogic.splitCheck(1, 10, 0, 10) != null)
        assertTrue(PdfLogic.splitCheck(4, 6, 4, 10) != null)
        assertEquals(null, PdfLogic.splitCheck(4, 6, 3, 10))
    }

    @Test fun splitNamesAndPreview() {
        assertEquals("Bill march - part 2 of 3 (pages 34-66).pdf", PdfLogic.partName("Bill march", 2, 3, 34, 66))
        assertEquals("a_b - part 1 of 1 (pages 1-5).pdf", PdfLogic.partName("a/b", 1, 1, 1, 5))
        assertEquals("PDF - part 1 of 2 (pages 1-2).pdf", PdfLogic.partName("  ", 1, 2, 1, 2))
        assertEquals("Part 1: 1-50, Part 2: 51-100", PdfLogic.splitPreview(PdfLogic.splitRanges(1, 100, 2)))
        assertEquals("Part 1: 1-1, Part 2: 2-2, Part 3: 3-3, Part 4: 4-4 … (kul 6 parts)", PdfLogic.splitPreview(PdfLogic.splitRanges(1, 6, 6)))
        assertEquals("", PdfLogic.splitPreview(emptyList()))
        // bahut lamba naam chhota ho jaye
        assertTrue(PdfLogic.partName("x".repeat(300), 1, 2, 1, 9).length < 130)
        assertEquals("IOException: disk full", PdfLogic.why(java.io.IOException("disk full")))
        assertEquals("IOException: ", PdfLogic.why(java.io.IOException()))
    }

    @Test fun boxesJoinOneLine() {
        val b = PdfLogic.Box(0.1f, 0.1f, 0.12f, 0.12f)
        val c = PdfLogic.Box(0.12f, 0.1f, 0.14f, 0.12f)
        val next = PdfLogic.Box(0.1f, 0.2f, 0.12f, 0.22f)
        val out = PdfLogic.boxes(listOf(b, c, null, next), 0, 4)
        assertEquals(2, out.size)
        assertEquals(PdfLogic.Box(0.1f, 0.1f, 0.14f, 0.12f), out[0])
        assertEquals(next, out[1])
    }
}
