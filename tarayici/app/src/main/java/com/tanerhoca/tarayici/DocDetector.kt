package com.tanerhoca.tarayici

import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Kamera karesinde belgenin dört köşesini bulur (OpenCV).
 * Önce kenar tabanlı arar; bulamazsa koyu zemin üzerindeki beyaz kâğıdı parlaklıkla arar.
 */
object DocDetector {
    private const val MIN_AREA = 0.15

    /** [gray] dik konumda gri görüntü. Sonuç: normalize köşeler (sol-üst, sağ-üst, sağ-alt, sol-alt) ya da null. */
    fun detect(gray: Mat): FloatArray? {
        val w = gray.cols()
        val h = gray.rows()
        val total = w.toDouble() * h
        val blur = Mat()
        val bin = Mat()
        val edges = Mat()
        try {
            Imgproc.GaussianBlur(gray, blur, Size(5.0, 5.0), 0.0)
            val otsu = Imgproc.threshold(blur, bin, 0.0, 255.0, Imgproc.THRESH_BINARY or Imgproc.THRESH_OTSU)

            Imgproc.Canny(blur, edges, 0.5 * otsu, otsu)
            Imgproc.dilate(edges, edges, Mat.ones(3, 3, CvType.CV_8U), Point(-1.0, -1.0), 2)
            var quad = findQuad(contours(edges, Imgproc.RETR_LIST), total)

            if (quad == null) {
                val k = max(3, (min(w, h) / 25) or 1)
                Imgproc.morphologyEx(bin, bin, Imgproc.MORPH_CLOSE, Mat.ones(k, k, CvType.CV_8U))
                quad = findQuad(contours(bin, Imgproc.RETR_EXTERNAL), total)
            }
            return quad?.let { normalize(order(it), w, h) }
        } finally {
            blur.release(); bin.release(); edges.release()
        }
    }

    /** Kâğıt görüntünün kenarına dayanmış mı? (Kadraja sığmıyor demektir.) */
    fun touchesBorder(c: FloatArray, margin: Float = 0.012f) =
        c.any { it < margin || it > 1f - margin }

    /** İki köşe takımı arasındaki en büyük kayma (normalize). */
    fun maxDelta(a: FloatArray, b: FloatArray) = a.indices.maxOf { abs(a[it] - b[it]) }

    /**
     * Sayfa parmak izi: belge 48x64'e düzeltilip bulanıklaştırılır, ortalaması 0 ve sapması 1 yapılır.
     * İki izin korelasyonu aynı sayfada ~0,85+, farklı sayfada genelde <0,65'tir.
     */
    fun fingerprint(gray: Mat, c: FloatArray): FloatArray? {
        val w = gray.cols().toDouble()
        val h = gray.rows().toDouble()
        val src = MatOfPoint2f(
            Point(c[0] * w, c[1] * h), Point(c[2] * w, c[3] * h),
            Point(c[4] * w, c[5] * h), Point(c[6] * w, c[7] * h)
        )
        val dst = MatOfPoint2f(Point(0.0, 0.0), Point(47.0, 0.0), Point(47.0, 63.0), Point(0.0, 63.0))
        val m = Imgproc.getPerspectiveTransform(src, dst)
        val warped = Mat()
        val f = Mat()
        try {
            Imgproc.warpPerspective(gray, warped, m, Size(48.0, 64.0))
            Imgproc.GaussianBlur(warped, warped, Size(3.0, 3.0), 0.0)
            warped.convertTo(f, CvType.CV_32F)
            val arr = FloatArray(48 * 64)
            f.get(0, 0, arr)
            val mean = arr.average().toFloat()
            var sq = 0f
            for (i in arr.indices) { arr[i] -= mean; sq += arr[i] * arr[i] }
            val sd = sqrt(sq / arr.size)
            if (sd < 1e-3f) return null
            for (i in arr.indices) arr[i] /= sd
            return arr
        } finally {
            src.release(); dst.release(); m.release(); warped.release(); f.release()
        }
    }

    fun correlation(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s / a.size
    }

    private fun contours(img: Mat, mode: Int): List<MatOfPoint> {
        val list = ArrayList<MatOfPoint>()
        val hier = Mat()
        Imgproc.findContours(img, list, hier, mode, Imgproc.CHAIN_APPROX_SIMPLE)
        hier.release()
        return list
    }

    private fun findQuad(cnts: List<MatOfPoint>, total: Double): Array<Point>? {
        try {
            val sorted = cnts.map { it to Imgproc.contourArea(it) }.sortedByDescending { it.second }.take(8)
            for ((c, area) in sorted) {
                if (area < MIN_AREA * total) break
                val idx = MatOfInt()
                Imgproc.convexHull(c, idx)
                val pts = c.toArray()
                val hull = MatOfPoint2f(*idx.toArray().map { pts[it] }.toTypedArray())
                idx.release()
                val peri = Imgproc.arcLength(hull, true)
                for (eps in doubleArrayOf(0.02, 0.03, 0.05)) {
                    val ap = MatOfPoint2f()
                    Imgproc.approxPolyDP(hull, ap, eps * peri, true)
                    val p = ap.toArray()
                    ap.release()
                    if (p.size == 4 && Imgproc.isContourConvex(MatOfPoint(*p))) {
                        hull.release()
                        return p
                    }
                }
                hull.release()
            }
            return null
        } finally {
            cnts.forEach { it.release() }
        }
    }

    /** Sıra: sol-üst (x+y en küçük), sağ-üst (y-x en küçük), sağ-alt (x+y en büyük), sol-alt (y-x en büyük). */
    private fun order(p: Array<Point>): Array<Point> = arrayOf(
        p.minBy { it.x + it.y }, p.minBy { it.y - it.x }, p.maxBy { it.x + it.y }, p.maxBy { it.y - it.x }
    )

    private fun normalize(p: Array<Point>, w: Int, h: Int) = FloatArray(8) { i ->
        val pt = p[i / 2]
        (if (i % 2 == 0) pt.x / w else pt.y / h).toFloat().coerceIn(0f, 1f)
    }
}
