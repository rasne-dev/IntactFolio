package dev.rasne.intactfolio.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfEngineTest {

    @Test
    fun computeMedianRgb_returnsWhiteOnEmptyInput() {
        val (r, g, b) = PdfEngine.computeMedianRgb(IntArray(0))
        assertEquals(1f, r, 0.001f)
        assertEquals(1f, g, 0.001f)
        assertEquals(1f, b, 0.001f)
    }

    @Test
    fun computeMedianRgb_ignoresDarkOutlierPixelsAndRecoversTintedBackground() {
        val cream = (0xFF shl 24) or (250 shl 16) or (240 shl 8) or 220
        val blackOutlier = (0xFF shl 24)
        val pixels = intArrayOf(
            cream, cream, cream, cream, cream,
            blackOutlier, blackOutlier
        )

        val (r, g, b) = PdfEngine.computeMedianRgb(pixels)
        assertEquals(250f / 255f, r, 0.005f)
        assertEquals(240f / 255f, g, 0.005f)
        assertEquals(220f / 255f, b, 0.005f)
    }
}
