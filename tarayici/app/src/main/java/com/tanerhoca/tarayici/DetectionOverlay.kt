package com.tanerhoca.tarayici

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View

/** Kamera önizlemesinin üstüne bulunan belgeyi yarı saydam renkli dörtgen olarak çizer. */
class DetectionOverlay @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    enum class Look { TRACKING, READY, WARNING }

    private var corners: FloatArray? = null
    private var look = Look.TRACKING
    private val density = resources.displayMetrics.density

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3 * density; strokeJoin = Paint.Join.ROUND
    }

    /** Kitap modu: kitabı yatık tutmak için ortada kesikli çizgi ve 1 / 2 işaretleri. */
    var bookGuide = false
        set(v) { field = v; invalidate() }

    private val guideColor = Color.rgb(156, 39, 176)
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 4 * density; color = guideColor
        pathEffect = DashPathEffect(floatArrayOf(14 * density, 10 * density), 0f)
    }
    private val digit = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = guideColor; alpha = 170; textSize = 96 * density; textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    fun show(c: FloatArray?, l: Look) {
        corners = c; look = l; invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        // Önizleme 3:4 oranında ve görünüme ortalanmış (fitCenter) çizilir.
        val vw = width.toFloat(); val vh = height.toFloat()
        val (cw, ch) = if (vw / vh > 3f / 4f) vh * 3f / 4f to vh else vw to vw * 4f / 3f
        val left = (vw - cw) / 2; val top = (vh - ch) / 2

        if (bookGuide) {
            val midY = top + ch / 2
            canvas.drawLine(left, midY, left + cw, midY, dash)
            // Rakamlar kitapla birlikte yatık (90° sağa dönük) çizilir.
            for ((label, y) in listOf("1" to top + ch / 4, "2" to top + ch * 3 / 4)) {
                canvas.save()
                canvas.rotate(90f, left + cw / 2, y)
                canvas.drawText(label, left + cw / 2, y - (digit.descent() + digit.ascent()) / 2, digit)
                canvas.restore()
            }
        }

        val c = corners ?: return

        val path = Path()
        for (i in 0 until 4) {
            val x = left + c[i * 2] * cw
            val y = top + c[i * 2 + 1] * ch
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()

        val color = when (look) {
            Look.TRACKING -> Color.rgb(66, 133, 244)
            Look.READY -> Color.rgb(52, 168, 83)
            Look.WARNING -> Color.rgb(251, 188, 4)
        }
        fill.color = Color.argb(40, Color.red(color), Color.green(color), Color.blue(color))
        stroke.color = color
        canvas.drawPath(path, fill)
        canvas.drawPath(path, stroke)
    }
}
