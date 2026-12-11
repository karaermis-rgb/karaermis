package com.tanerhoca.tarayici

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

object ImageTools {
    /** Bellek güvenliği için "orijinal" seçilse bile uzun kenar bunu geçmez. */
    private const val HARD_LIMIT = 4096

    fun effectiveMaxSide(setting: Int): Int = if (setting <= 0) HARD_LIMIT else minOf(setting, HARD_LIMIT)

    /** Dosyayı EXIF yönüne göre döndürerek ve uzun kenarı [maxSide] ile sınırlayarak açar. */
    fun decodeOriented(file: File, maxSide: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val longSide = max(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longSide / (sample * 2) >= maxSide) sample *= 2

        val raw = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IllegalStateException("Resim açılamadı: ${file.name}")

        val degrees = runCatching {
            when (ExifInterface(file.path).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
            )) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        }.getOrDefault(0)

        return scaleToMax(rotate(raw, degrees), maxSide)
    }

    fun rotate(src: Bitmap, degrees: Int): Bitmap {
        if (degrees % 360 == 0) return src
        val m = Matrix().apply { postRotate(degrees.toFloat()) }
        val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (out !== src) src.recycle()
        return out
    }

    fun scaleToMax(src: Bitmap, maxSide: Int): Bitmap {
        val longSide = max(src.width, src.height)
        if (longSide <= maxSide) return src
        val s = maxSide.toFloat() / longSide
        val out = Bitmap.createScaledBitmap(
            src, (src.width * s).roundToInt(), (src.height * s).roundToInt(), true
        )
        if (out !== src) src.recycle()
        return out
    }

    /**
     * Perspektif düzeltme: [corners] normalize (0..1) köşelerdir, sıra: sol-üst, sağ-üst, sağ-alt, sol-alt.
     * Eğik çekilmiş kâğıdı dikdörtgene çevirir.
     */
    fun warp(src: Bitmap, corners: FloatArray): Bitmap {
        val p = FloatArray(8) { i -> corners[i] * if (i % 2 == 0) src.width else src.height }
        fun d(a: Int, b: Int) = hypot(p[a * 2] - p[b * 2], p[a * 2 + 1] - p[b * 2 + 1])
        val w = max(d(0, 1), d(3, 2)).roundToInt().coerceAtLeast(1)
        val h = max(d(0, 3), d(1, 2)).roundToInt().coerceAtLeast(1)

        val dst = floatArrayOf(0f, 0f, w.toFloat(), 0f, w.toFloat(), h.toFloat(), 0f, h.toFloat())
        val m = Matrix()
        m.setPolyToPoly(p, 0, dst, 0, 4)

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(android.graphics.Color.WHITE)
            drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        }
        return out
    }

    fun toGray(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        }
        Canvas(out).drawBitmap(src, 0f, 0f, paint)
        src.recycle()
        return out
    }

    fun jpegBytes(bmp: Bitmap, quality: Int): ByteArray =
        ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

    fun writeJpeg(bmp: Bitmap, file: File, quality: Int) {
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it) }
    }

    fun writeThumbnail(bmp: Bitmap, file: File) {
        val s = 240f / max(bmp.width, bmp.height)
        val t = Bitmap.createScaledBitmap(bmp, (bmp.width * s).roundToInt(), (bmp.height * s).roundToInt(), true)
        writeJpeg(t, file, 80)
        if (t !== bmp) t.recycle()
    }
}
