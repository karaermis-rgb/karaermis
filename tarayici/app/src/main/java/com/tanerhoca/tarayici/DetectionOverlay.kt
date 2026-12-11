package com.tanerhoca.tarayici

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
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

    fun show(c: FloatArray?, l: Look) {
        corners = c; look = l; invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val c = corners ?: return
        // Önizleme 3:4 oranında ve görünüme ortalanmış (fitCenter) çizilir.
        val vw = width.toFloat(); val vh = height.toFloat()
        val (cw, ch) = if (vw / vh > 3f / 4f) vh * 3f / 4f to vh else vw to vw * 4f / 3f
        val left = (vw - cw) / 2; val top = (vh - ch) / 2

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
