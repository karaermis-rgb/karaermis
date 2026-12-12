package com.tanerhoca.tarayici

import java.io.OutputStream
import java.util.Locale

/**
 * JPEG sayfalarından PDF üretir. JPEG verisi yeniden sıkıştırılmadan (DCTDecode) gömülür;
 * böylece dosya küçük kalır ve kalite ayarı doğrudan PDF'e yansır.
 */
object MiniPdf {
    class Page(val jpeg: ByteArray, val width: Int, val height: Int)

    /** Dikey ölçüler (pt). */
    enum class Paper(val w: Float, val h: Float) {
        A4(595.28f, 841.89f), A5(419.53f, 595.28f), LETTER(612f, 792f)
    }

    private const val A4_W = 595.28f

    fun write(out: OutputStream, pages: List<Page>, a4: Boolean) =
        write(out, pages, if (a4) Paper.A4 else null)

    /** [paper] null ise sayfa görüntü oranındadır (genişlik A4 kadar). */
    fun write(out: OutputStream, pages: List<Page>, paper: Paper?) {
        val w = CountingWriter(out)
        val offsets = mutableMapOf<Int, Long>()
        // Nesne numaraları: 1 katalog, 2 sayfalar, her sayfa için 3 nesne (sayfa, içerik, resim)
        fun pageObj(i: Int) = 3 + i * 3
        fun contentObj(i: Int) = 4 + i * 3
        fun imageObj(i: Int) = 5 + i * 3
        val objCount = 2 + pages.size * 3

        w.ascii("%PDF-1.4\n%âãÏÓ\n")

        offsets[1] = w.count
        w.ascii("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")

        offsets[2] = w.count
        val kids = pages.indices.joinToString(" ") { "${pageObj(it)} 0 R" }
        w.ascii("2 0 obj\n<< /Type /Pages /Kids [$kids] /Count ${pages.size} >>\nendobj\n")

        pages.forEachIndexed { i, pg ->
            val landscape = pg.width > pg.height
            val (pw, ph) = if (paper != null) {
                if (landscape) paper.h to paper.w else paper.w to paper.h
            } else {
                A4_W to A4_W * pg.height / pg.width
            }
            val s = minOf(pw / pg.width, ph / pg.height)
            val dw = pg.width * s
            val dh = pg.height * s
            val x = (pw - dw) / 2
            val y = (ph - dh) / 2

            offsets[pageObj(i)] = w.count
            w.ascii(
                "${pageObj(i)} 0 obj\n<< /Type /Page /Parent 2 0 R " +
                    "/MediaBox [0 0 ${f(pw)} ${f(ph)}] " +
                    "/Resources << /XObject << /Im0 ${imageObj(i)} 0 R >> >> " +
                    "/Contents ${contentObj(i)} 0 R >>\nendobj\n"
            )

            val content = "q ${f(dw)} 0 0 ${f(dh)} ${f(x)} ${f(y)} cm /Im0 Do Q"
            offsets[contentObj(i)] = w.count
            w.ascii("${contentObj(i)} 0 obj\n<< /Length ${content.length} >>\nstream\n$content\nendstream\nendobj\n")

            offsets[imageObj(i)] = w.count
            w.ascii(
                "${imageObj(i)} 0 obj\n<< /Type /XObject /Subtype /Image " +
                    "/Width ${pg.width} /Height ${pg.height} /ColorSpace /DeviceRGB " +
                    "/BitsPerComponent 8 /Filter /DCTDecode /Length ${pg.jpeg.size} >>\nstream\n"
            )
            w.bytes(pg.jpeg)
            w.ascii("\nendstream\nendobj\n")
        }

        val xref = w.count
        w.ascii("xref\n0 ${objCount + 1}\n0000000000 65535 f \n")
        for (n in 1..objCount) w.ascii("%010d 00000 n \n".format(offsets.getValue(n)))
        w.ascii("trailer\n<< /Size ${objCount + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        out.flush()
    }

    private fun f(v: Float) = String.format(Locale.US, "%.2f", v)

    private class CountingWriter(private val out: OutputStream) {
        var count = 0L
            private set

        fun ascii(s: String) = bytes(s.toByteArray(Charsets.ISO_8859_1))
        fun bytes(b: ByteArray) {
            out.write(b); count += b.size
        }
    }
}
