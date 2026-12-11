package com.tanerhoca.tarayici

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MiniPdfTest {
    private fun page(name: String, w: Int, h: Int) =
        MiniPdf.Page(javaClass.classLoader!!.getResourceAsStream(name).readBytes(), w, h)

    @Test
    fun writesValidPdf() {
        val pages = listOf(page("portrait.jpg", 620, 877), page("landscape.jpg", 877, 620))
        val outDir = File(System.getProperty("pdfOutDir") ?: "build").apply { mkdirs() }
        for (a4 in listOf(true, false)) {
            val f = File(outDir, if (a4) "test_a4.pdf" else "test_image.pdf")
            f.outputStream().use { MiniPdf.write(it, pages, a4) }
            assertTrue(f.length() > 0)
        }
    }
}
