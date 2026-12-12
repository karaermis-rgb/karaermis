package com.tanerhoca.tarayici

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Kamera karesi çözümlemesi (OpenCV).
 *
 * Belge köşesi bulma yalnızca kırpma önerisidir ve "emin değilsem bulma" ilkesiyle çalışır:
 * aday dörtgen kâğıda benzemiyorsa, karenin tamamını kaplıyorsa ya da kenarları boyunca
 * gerçek bir çizgi yoksa reddedilir. Beyaz masa gibi zor zeminlerde çerçeve çizilmez,
 * sayfa tam kare çekilir.
 */
object DocDetector {
    private const val MIN_AREA = 0.25
    private const val MAX_AREA = 0.92
    private const val MIN_EDGE_SUPPORT = 0.45
    private const val BORDER = 0.02

    /** [gray] dik konumda, uzun kenarı ~400 px gri görüntü. Sonuç: normalize köşeler ya da null. */
    fun detect(gray: Mat): FloatArray? {
        val w = gray.cols()
        val h = gray.rows()
        val blur = Mat(); val bin = Mat(); val support = Mat()
        try {
            Imgproc.GaussianBlur(gray, blur, Size(5.0, 5.0), 0.0)
            val otsu = Imgproc.threshold(blur, bin, 0.0, 255.0, Imgproc.THRESH_BINARY or Imgproc.THRESH_OTSU)

            // Kenar desteği için hassas kenar haritası
            Imgproc.Canny(blur, support, 0.25 * otsu, 0.5 * otsu)
            Imgproc.dilate(support, support, Mat.ones(3, 3, CvType.CV_8U))

            val cands = ArrayList<Pair<Double, Array<Point>>>()
            // 1) İki hassasiyette kenar tabanlı arama
            for ((lo, hi) in listOf(0.5 * otsu to otsu, 0.25 * otsu to 0.5 * otsu)) {
                val e = Mat()
                Imgproc.Canny(blur, e, lo, hi)
                Imgproc.dilate(e, e, Mat.ones(3, 3, CvType.CV_8U))
                cands += candidates(contours(e, Imgproc.RETR_LIST), w, h)
                e.release()
            }
            // 2) Koyu zemin üzerinde beyaz kâğıt
            val k = max(3, (min(w, h) / 25) or 1)
            Imgproc.morphologyEx(bin, bin, Imgproc.MORPH_CLOSE, Mat.ones(k, k, CvType.CV_8U))
            cands += candidates(contours(bin, Imgproc.RETR_EXTERNAL), w, h)

            val best = cands.filter { edgeSupport(support, it.second) >= MIN_EDGE_SUPPORT }
                .maxByOrNull { it.first } ?: return null
            return normalize(best.second, w, h)
        } finally {
            blur.release(); bin.release(); support.release()
        }
    }

    /** Kâğıt görüntünün kenarına dayanmış mı? (Kadraja tam sığmıyor demektir.) */
    fun touchesBorder(c: FloatArray, margin: Float = 0.012f) =
        c.any { it < margin || it > 1f - margin }

    /**
     * Sahne parmak izi: görüntünün orta %80'i 48x64'e küçültülür, ortalaması 0 ve sapması 1 yapılır.
     * Ardışık karelerde korelasyon yüksekse telefon sabittir; çekimden sonra çok düşerse sayfa çevrilmiştir.
     */
    fun sceneFingerprint(gray: Mat): FloatArray? {
        val w = gray.cols(); val h = gray.rows()
        val roi = gray.submat(Rect((w * 0.1).toInt(), (h * 0.1).toInt(), (w * 0.8).toInt(), (h * 0.8).toInt()))
        val small = Mat(); val f = Mat()
        try {
            Imgproc.resize(roi, small, Size(48.0, 64.0), 0.0, 0.0, Imgproc.INTER_AREA)
            Imgproc.GaussianBlur(small, small, Size(3.0, 3.0), 0.0)
            small.convertTo(f, CvType.CV_32F)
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
            roi.release(); small.release(); f.release()
        }
    }

    /** [edges]: ortadaki kenar yoğunluğu, [strokes]: açık zemin üstündeki ince koyu çizgilerin oranı. */
    class Texture(val edges: Double, val strokes: Double)

    /**
     * Görüntünün ortasında yazılı sayfa var mı ölçer.
     * Ölçümler (400 px kare, orta %60): yazılı sayfa kenar 0,035–0,15 / çizgi 0–0,10;
     * boş masa ~0; kaldırım, halı gibi dokulu zemin kenar 0,17–0,29 / çizgi 0,05–0,23.
     */
    fun texture(gray: Mat): Texture {
        val w = gray.cols(); val h = gray.rows()
        val roi = gray.submat(Rect((w * 0.2).toInt(), (h * 0.2).toInt(), (w * 0.6).toInt(), (h * 0.6).toInt()))
        val b = Mat(); val e = Mat(); val bh = Mat()
        try {
            Imgproc.GaussianBlur(roi, b, Size(3.0, 3.0), 0.0)
            Imgproc.Canny(b, e, 40.0, 120.0)
            val total = (e.rows() * e.cols()).toDouble()
            val edges = Core.countNonZero(e) / total
            val k = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(9.0, 9.0))
            Imgproc.morphologyEx(roi, bh, Imgproc.MORPH_BLACKHAT, k)
            k.release()
            Imgproc.threshold(bh, bh, 40.0, 255.0, Imgproc.THRESH_BINARY)
            return Texture(edges, Core.countNonZero(bh) / total)
        } finally {
            roi.release(); b.release(); e.release(); bh.release()
        }
    }

    fun correlation(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s / a.size
    }

    // ---------- Yardımcılar ----------

    private fun contours(img: Mat, mode: Int): List<MatOfPoint> {
        val list = ArrayList<MatOfPoint>()
        val hier = Mat()
        Imgproc.findContours(img, list, hier, mode, Imgproc.CHAIN_APPROX_SIMPLE)
        hier.release()
        return list
    }

    private fun candidates(cnts: List<MatOfPoint>, w: Int, h: Int): List<Pair<Double, Array<Point>>> {
        val total = w.toDouble() * h
        val out = ArrayList<Pair<Double, Array<Point>>>()
        try {
            val sorted = cnts.sortedByDescending { Imgproc.contourArea(it) }.take(12)
            for (c in sorted) {
                val idx = MatOfInt()
                Imgproc.convexHull(c, idx)
                val pts = c.toArray()
                val hullPts = idx.toArray().map { pts[it] }.toTypedArray()
                idx.release()
                val hull = MatOfPoint2f(*hullPts)
                val area = Imgproc.contourArea(hull)
                if (area < MIN_AREA * total) { hull.release(); break }
                if (area > MAX_AREA * total) { hull.release(); continue }
                val peri = Imgproc.arcLength(hull, true)
                for (eps in doubleArrayOf(0.02, 0.03, 0.045, 0.06)) {
                    val ap = MatOfPoint2f()
                    Imgproc.approxPolyDP(hull, ap, eps * peri, true)
                    val p = ap.toArray()
                    ap.release()
                    if (p.size == 4 && Imgproc.isContourConvex(MatOfPoint(*p))) {
                        val q = order(p)
                        if (isPaperLike(q, w, h)) out += Imgproc.contourArea(MatOfPoint2f(*q)) to q
                        break
                    }
                }
                hull.release()
            }
        } finally {
            cnts.forEach { it.release() }
        }
        return out
    }

    /** Kâğıda benzer mi: iç açılar 55-125°, karşılıklı kenarlar orantılı, en fazla bir köşe kenarda. */
    private fun isPaperLike(q: Array<Point>, w: Int, h: Int): Boolean {
        val sides = DoubleArray(4) { i -> dist(q[i], q[(i + 1) % 4]) }
        if (sides.min() < 0.25 * sides.max()) return false
        if (max(sides[0], sides[2]) > 2.2 * min(sides[0], sides[2])) return false
        if (max(sides[1], sides[3]) > 2.2 * min(sides[1], sides[3])) return false
        for (i in 0 until 4) {
            val a = q[(i + 3) % 4]; val b = q[i]; val c = q[(i + 1) % 4]
            val v1x = a.x - b.x; val v1y = a.y - b.y
            val v2x = c.x - b.x; val v2y = c.y - b.y
            val cos = (v1x * v2x + v1y * v2y) / (hypot(v1x, v1y) * hypot(v2x, v2y) + 1e-6)
            val deg = Math.toDegrees(acos(cos.coerceIn(-1.0, 1.0)))
            if (deg < 55 || deg > 125) return false
        }
        val onBorder = q.count {
            it.x < BORDER * w || it.x > (1 - BORDER) * w || it.y < BORDER * h || it.y > (1 - BORDER) * h
        }
        return onBorder <= 1
    }

    /** Dörtgenin çevresinin ne kadarı gerçek bir kenar çizgisi üzerinde? */
    private fun edgeSupport(edges: Mat, q: Array<Point>): Double {
        val mask = Mat.zeros(edges.size(), CvType.CV_8U)
        val both = Mat()
        try {
            Imgproc.polylines(mask, listOf(MatOfPoint(*q)), true, Scalar(255.0), 3)
            Core.bitwise_and(edges, mask, both)
            return Core.countNonZero(both).toDouble() / max(1, Core.countNonZero(mask))
        } finally {
            mask.release(); both.release()
        }
    }

    private fun dist(a: Point, b: Point) = hypot(a.x - b.x, a.y - b.y)

    /** Sıra: sol-üst, sağ-üst, sağ-alt, sol-alt. */
    private fun order(p: Array<Point>): Array<Point> = arrayOf(
        p.minBy { it.x + it.y }, p.minBy { it.y - it.x }, p.maxBy { it.x + it.y }, p.maxBy { it.y - it.x }
    )

    private fun normalize(p: Array<Point>, w: Int, h: Int) = FloatArray(8) { i ->
        val pt = p[i / 2]
        (if (i % 2 == 0) pt.x / w else pt.y / h).toFloat().coerceIn(0f, 1f)
    }
}
