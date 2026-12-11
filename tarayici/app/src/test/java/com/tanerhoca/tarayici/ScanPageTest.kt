package com.tanerhoca.tarayici

import org.junit.Assert.assertArrayEquals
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
}
