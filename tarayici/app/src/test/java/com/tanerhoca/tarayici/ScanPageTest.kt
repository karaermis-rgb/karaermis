package com.tanerhoca.tarayici

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ScanPageTest {
    @Test
    fun fullFrameStaysFullAfterRotation() {
        assertArrayEquals(ScanPage.FULL, ScanPage.rotateCorners90(ScanPage.FULL), 1e-6f)
    }

    @Test
    fun fourRotationsAreIdentity() {
        val c = floatArrayOf(0.1f, 0.2f, 0.8f, 0.15f, 0.9f, 0.85f, 0.05f, 0.9f)
        var r = c
        repeat(4) { r = ScanPage.rotateCorners90(r) }
        assertArrayEquals(c, r, 1e-6f)
    }

    @Test
    fun rotationMovesTopLeftRegionToTopRight() {
        // Sol üstteki küçük kare, 90° saat yönünde dönünce sağ üste gelmeli: x' = 1 - y, y' = x
        val c = floatArrayOf(0.1f, 0.1f, 0.3f, 0.1f, 0.3f, 0.2f, 0.1f, 0.2f)
        val r = ScanPage.rotateCorners90(c)
        // Yeni sol-üst = eski sol-alt (0.1, 0.2) -> (0.8, 0.1)
        assertArrayEquals(floatArrayOf(0.8f, 0.1f, 0.9f, 0.1f, 0.9f, 0.3f, 0.8f, 0.3f), r, 1e-6f)
    }

    private fun page(c: FloatArray) = ScanPage(1, "x.jpg", c, 0, PageFilter.ORIGINAL, false)

    @Test
    fun bookLyingSidewaysSplitsTopBottomAndTurnsLeft() {
        // Dikey 3:4 kare, kitap yatık: üst yarı = sayfa 1, 90° sola çevrilince sol yarı olur.
        val halves = ScanPage.splitBook(page(ScanPage.FULL.copyOf()), 3f / 4f)
        assertEquals(2, halves.size)
        assertEquals(270, halves[0].rotation)
        assertArrayEquals(floatArrayOf(0f, 0f, 0.5f, 0f, 0.5f, 1f, 0f, 1f), halves[0].corners, 1e-6f)
        assertArrayEquals(floatArrayOf(0.5f, 0f, 1f, 0f, 1f, 1f, 0.5f, 1f), halves[1].corners, 1e-6f)
        assertEquals("x.jpg", halves[1].original)
    }

    @Test
    fun uprightWideBookSplitsLeftRight() {
        // Geniş (yatay) görüntüde dik kitap: sol/sağ yarı, döndürme yok.
        val halves = ScanPage.splitBook(page(ScanPage.FULL.copyOf()), 4f / 3f)
        assertEquals(0, halves[0].rotation)
        assertArrayEquals(floatArrayOf(0f, 0f, 0.5f, 0f, 0.5f, 1f, 0f, 1f), halves[0].corners, 1e-6f)
        assertArrayEquals(floatArrayOf(0.5f, 0f, 1f, 0f, 1f, 1f, 0.5f, 1f), halves[1].corners, 1e-6f)
    }
}
