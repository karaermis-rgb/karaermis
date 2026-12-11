package com.tanerhoca.tarayici

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.util.concurrent.Executors

/** Manuel kameradan gelen fotoğrafı elle kırpma ve döndürme ekranı. */
class CropActivity : AppCompatActivity() {

    companion object {
        const val RESULT_PATH = "path"
        private const val EXTRA_IN = "in"
        private const val EXTRA_OUT = "out"

        fun intent(ctx: Context, input: File, output: File) =
            Intent(ctx, CropActivity::class.java)
                .putExtra(EXTRA_IN, input.path)
                .putExtra(EXTRA_OUT, output.path)
    }

    private lateinit var input: File
    private lateinit var output: File
    private lateinit var cropView: CropView
    private lateinit var progress: ProgressBar
    private var preview: Bitmap? = null
    private var rotation = 0
    private val io = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_crop)

        input = File(intent.getStringExtra(EXTRA_IN)!!)
        output = File(intent.getStringExtra(EXTRA_OUT)!!)
        cropView = findViewById(R.id.cropView)
        progress = findViewById(R.id.progress)

        findViewById<Button>(R.id.btnRetake).setOnClickListener { retake() }
        findViewById<Button>(R.id.btnRotate).setOnClickListener { rotate() }
        findViewById<Button>(R.id.btnFull).setOnClickListener { cropView.resetCorners(0f) }
        findViewById<Button>(R.id.btnOk).setOnClickListener { confirm() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = retake()
        })

        busy(true)
        io.execute {
            val bmp = runCatching { ImageTools.decodeOriented(input, 1600) }.getOrNull()
            runOnUiThread {
                busy(false)
                if (bmp == null) {
                    Toast.makeText(this, "Fotoğraf açılamadı.", Toast.LENGTH_LONG).show(); retake()
                } else {
                    preview = bmp; cropView.setBitmap(bmp)
                }
            }
        }
    }

    private fun busy(b: Boolean) {
        progress.visibility = if (b) View.VISIBLE else View.GONE
        listOf(R.id.btnRetake, R.id.btnRotate, R.id.btnFull, R.id.btnOk)
            .forEach { findViewById<Button>(it).isEnabled = !b }
    }

    private fun rotate() {
        val b = preview ?: return
        rotation = (rotation + 90) % 360
        val r = ImageTools.rotate(b, 90)
        preview = r
        cropView.setBitmap(r)
    }

    private fun retake() {
        input.delete()
        setResult(RESULT_CANCELED)
        finish()
    }

    private fun confirm() {
        busy(true)
        val corners = cropView.corners.copyOf()
        val maxSide = ImageTools.effectiveMaxSide(Prefs.maxSide(this))
        io.execute {
            val ok = runCatching {
                val full = ImageTools.rotate(ImageTools.decodeOriented(input, maxSide), rotation)
                val warped = ImageTools.warp(full, corners)
                full.recycle()
                ImageTools.writeJpeg(warped, output, 95)
                warped.recycle()
                input.delete()
            }.isSuccess
            runOnUiThread {
                busy(false)
                if (ok) {
                    setResult(RESULT_OK, Intent().putExtra(RESULT_PATH, output.path))
                    finish()
                } else Toast.makeText(this, "Kırpma başarısız, tekrar deneyin.", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdown()
    }
}
