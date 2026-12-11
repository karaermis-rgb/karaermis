package com.tanerhoca.tarayici

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.min

/** Resmi gösterir; dört köşe tutamağı sürüklenerek kırpma alanı seçilir. */
class CropView @JvmOverloads constructor(
    ctx: Context, attrs: AttributeSet? = null
) : View(ctx, attrs) {

    private val density = resources.displayMetrics.density
    private var bitmap: Bitmap? = null
    private val imgRect = RectF()

    /** Normalize köşeler (0..1): sol-üst, sağ-üst, sağ-alt, sol-alt. */
    val corners = FloatArray(8)
    private var active = -1

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FBBC04"); style = Paint.Style.STROKE; strokeWidth = 3 * density
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FBBC04"); style = Paint.Style.FILL
    }
    private val handleBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2 * density
    }
    private val shade = Paint().apply { color = Color.argb(110, 0, 0, 0) }

    fun setBitmap(b: Bitmap) {
        bitmap = b
        resetCorners(0.06f)
        requestLayout(); invalidate()
    }

    fun resetCorners(inset: Float) {
        val a = inset; val b = 1 - inset
        floatArrayOf(a, a, b, a, b, b, a, b).copyInto(corners)
        invalidate()
    }

    private fun layoutImage() {
        val b = bitmap ?: return
        val pad = 24 * density
        val aw = width - 2 * pad
        val ah = height - 2 * pad
        val s = min(aw / b.width, ah / b.height)
        val w = b.width * s
        val h = b.height * s
        imgRect.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
    }

    private fun px(i: Int) = imgRect.left + corners[i * 2] * imgRect.width()
    private fun py(i: Int) = imgRect.top + corners[i * 2 + 1] * imgRect.height()

    override fun onDraw(canvas: Canvas) {
        val b = bitmap ?: return
        layoutImage()
        canvas.drawBitmap(b, null, imgRect, null)

        val poly = Path().apply {
            moveTo(px(0), py(0)); lineTo(px(1), py(1)); lineTo(px(2), py(2)); lineTo(px(3), py(3)); close()
        }
        // Seçili alanın dışını karart
        val outside = Path().apply {
            addRect(imgRect, Path.Direction.CW)
            fillType = Path.FillType.EVEN_ODD
            addPath(poly)
        }
        canvas.drawPath(outside, shade)
        canvas.drawPath(poly, linePaint)

        val r = 14 * density
        for (i in 0 until 4) {
            canvas.drawCircle(px(i), py(i), r, handlePaint)
            canvas.drawCircle(px(i), py(i), r, handleBorder)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (bitmap == null) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                active = (0 until 4).minByOrNull { hypot(px(it) - e.x, py(it) - e.y) } ?: -1
                if (active >= 0 && hypot(px(active) - e.x, py(active) - e.y) > 56 * density) active = -1
                parent?.requestDisallowInterceptTouchEvent(active >= 0)
                return active >= 0
            }
            MotionEvent.ACTION_MOVE -> if (active >= 0) {
                corners[active * 2] = ((e.x - imgRect.left) / imgRect.width()).coerceIn(0f, 1f)
                corners[active * 2 + 1] = ((e.y - imgRect.top) / imgRect.height()).coerceIn(0f, 1f)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (active >= 0) performClick()
                active = -1
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()
}
