package com.tanerhoca.tarayici

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.File
import kotlin.math.max
import kotlin.math.min

/** Bir sayfayı orijinal fotoğraftan üretir: döndür → kırp → iyileştir → filtre. */
object PageRenderer {

    fun render(p: ScanPage, maxSide: Int): Bitmap {
        var b = ImageTools.decodeOriented(File(p.original), maxSide)
        b = ImageTools.rotate(b, p.rotation)
        if (!p.isFullFrame()) {
            val w = ImageTools.warp(b, p.corners)
            b.recycle(); b = w
        }
        if (p.enhance) b = enhance(b)
        return when (p.filter) {
            PageFilter.GRAY -> ImageTools.toGray(b)
            PageFilter.BW -> blackWhite(b)
            PageFilter.WHITEBOARD -> whiteboard(b)
            PageFilter.ORIGINAL -> b
        }
    }

    /**
     * Gölge ve sarı ışık temizleme: kâğıdın arka planı (yazısız hâli) küçük boyutta tahmin edilir,
     * görüntü bu arka plana bölünür. Sonuçta kâğıt beyazlar, yazı koyu kalır.
     */
    fun enhance(src: Bitmap): Bitmap {
        val rgba = Mat(); val rgb = Mat(); val small = Mat(); val bg = Mat(); val out = Mat()
        try {
            Utils.bitmapToMat(src, rgba)
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            val s = min(1.0, 400.0 / max(rgb.cols(), rgb.rows()))
            Imgproc.resize(rgb, small, Size(), s, s, Imgproc.INTER_AREA)
            Imgproc.dilate(small, bg, Mat.ones(7, 7, CvType.CV_8U))
            Imgproc.medianBlur(bg, bg, 21)
            Imgproc.resize(bg, bg, rgb.size(), 0.0, 0.0, Imgproc.INTER_LINEAR)
            Core.divide(rgb, bg, out, 255.0)
            Imgproc.cvtColor(out, rgba, Imgproc.COLOR_RGB2RGBA)
            val res = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(rgba, res)
            src.recycle()
            return res
        } finally {
            rgba.release(); rgb.release(); small.release(); bg.release(); out.release()
        }
    }

    /**
     * Beyaz tahta: gri zemin ve ışık yansıması beyaza çekilir (kalın kalem izleri silinmesin diye
     * arka plan daha geniş pencereyle tahmin edilir), sonra kontrast ve renk doygunluğu artırılır.
     */
    fun whiteboard(src: Bitmap): Bitmap {
        val rgba = Mat(); val rgb = Mat(); val small = Mat(); val bg = Mat(); val out = Mat(); val hsv = Mat()
        try {
            Utils.bitmapToMat(src, rgba)
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            val s = min(1.0, 400.0 / max(rgb.cols(), rgb.rows()))
            Imgproc.resize(rgb, small, Size(), s, s, Imgproc.INTER_AREA)
            Imgproc.dilate(small, bg, Mat.ones(11, 11, CvType.CV_8U))
            Imgproc.medianBlur(bg, bg, 31)
            Imgproc.resize(bg, bg, rgb.size(), 0.0, 0.0, Imgproc.INTER_LINEAR)
            Core.divide(rgb, bg, out, 255.0)
            // Düzeyler: 32 altı siyah, 230 üstü tam beyaz.
            out.convertTo(out, -1, 255.0 / (230 - 32), -32 * 255.0 / (230 - 32))
            // Kalem renklerini canlandır.
            Imgproc.cvtColor(out, hsv, Imgproc.COLOR_RGB2HSV)
            val ch = ArrayList<Mat>()
            Core.split(hsv, ch)
            ch[1].convertTo(ch[1], -1, 1.8, 0.0)
            Core.merge(ch, hsv)
            ch.forEach { it.release() }
            Imgproc.cvtColor(hsv, out, Imgproc.COLOR_HSV2RGB)
            Imgproc.cvtColor(out, rgba, Imgproc.COLOR_RGB2RGBA)
            val res = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(rgba, res)
            src.recycle()
            return res
        } finally {
            rgba.release(); rgb.release(); small.release(); bg.release(); out.release(); hsv.release()
        }
    }

    /** Fotokopi gibi saf siyah-beyaz (uyarlamalı eşikleme). */
    fun blackWhite(src: Bitmap): Bitmap {
        val rgba = Mat(); val gray = Mat(); val bw = Mat()
        try {
            Utils.bitmapToMat(src, rgba)
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
            val block = max(15, (min(gray.cols(), gray.rows()) / 30) or 1)
            Imgproc.adaptiveThreshold(
                gray, bw, 255.0, Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C, Imgproc.THRESH_BINARY, block, 12.0
            )
            Imgproc.cvtColor(bw, rgba, Imgproc.COLOR_GRAY2RGBA)
            val res = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(rgba, res)
            src.recycle()
            return res
        } finally {
            rgba.release(); gray.release(); bw.release()
        }
    }

    /** Kırpma ekranındaki "Otomatik" düğmesi için: bir resimde belgeyi arar. */
    fun detectInBitmap(b: Bitmap): FloatArray? {
        val rgba = Mat(); val gray = Mat()
        try {
            Utils.bitmapToMat(b, rgba)
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
            val s = min(1.0, 400.0 / max(gray.cols(), gray.rows()))
            Imgproc.resize(gray, gray, Size(), s, s, Imgproc.INTER_AREA)
            return DocDetector.detect(gray)
        } finally {
            rgba.release(); gray.release()
        }
    }
}
