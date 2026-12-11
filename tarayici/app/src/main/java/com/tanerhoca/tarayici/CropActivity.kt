package com.tanerhoca.tarayici

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.util.concurrent.Executors

/**
 * Kırp ve döndür: köşeler orijinal fotoğraf üzerinde düzenlenir, böylece kırpma sonradan genişletilebilir.
 */
class CropActivity : AppCompatActivity() {

    companion object {
        const val RESULT_ID = "id"
        const val RESULT_CORNERS = "corners"
        const val RESULT_ROTATION = "rotation"
        private const val EXTRA_PAGE = "page"

        fun intent(ctx: Context, page: ScanPage) =
            Intent(ctx, CropActivity::class.java).putExtra(EXTRA_PAGE, page.toJson().toString())
    }

    private lateinit var page: ScanPage
    private lateinit var cropView: CropView
    private lateinit var progress: ProgressBar
    private var preview: Bitmap? = null
    private var rotation = 0
    private val io = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_crop)

        page = ScanPage.fromJson(org.json.JSONObject(intent.getStringExtra(EXTRA_PAGE)!!))
        rotation = page.rotation
        cropView = findViewById(R.id.cropView)
        progress = findViewById(R.id.progress)

        findViewById<Button>(R.id.btnCancel).setOnClickListener { setResult(RESULT_CANCELED); finish() }
        findViewById<Button>(R.id.btnRotate).setOnClickListener { rotate() }
        findViewById<Button>(R.id.btnAuto).setOnClickListener { autoDetect() }
        findViewById<Button>(R.id.btnFull).setOnClickListener { cropView.setCorners(ScanPage.FULL) }
        findViewById<Button>(R.id.btnOk).setOnClickListener {
            setResult(
                RESULT_OK, Intent()
                    .putExtra(RESULT_ID, page.id)
                    .putExtra(RESULT_CORNERS, cropView.corners.copyOf())
                    .putExtra(RESULT_ROTATION, rotation)
            )
            finish()
        }

        busy(true)
        io.execute {
            val b = runCatching {
                ImageTools.rotate(ImageTools.decodeOriented(File(page.original), 1600), rotation)
            }.getOrNull()
            runOnUiThread {
                busy(false)
                if (b == null) {
                    Toast.makeText(this, "Fotoğraf açılamadı.", Toast.LENGTH_LONG).show(); finish()
                } else {
                    preview = b
                    cropView.setBitmap(b, page.corners)
                }
            }
        }
    }

    private fun busy(b: Boolean) {
        progress.visibility = if (b) View.VISIBLE else View.GONE
        listOf(R.id.btnRotate, R.id.btnAuto, R.id.btnFull, R.id.btnOk)
            .forEach { findViewById<Button>(it).isEnabled = !b }
    }

    private fun rotate() {
        val b = preview ?: return
        val corners = ScanPage.rotateCorners90(cropView.corners)
        rotation = (rotation + 90) % 360
        val r = ImageTools.rotate(b, 90)
        preview = r
        cropView.setBitmap(r, corners)
    }

    private fun autoDetect() {
        val b = preview ?: return
        busy(true)
        io.execute {
            val c = runCatching { PageRenderer.detectInBitmap(b) }.getOrNull()
            runOnUiThread {
                busy(false)
                if (c != null) cropView.setCorners(c)
                else Toast.makeText(this, "Belge kenarı bulunamadı; köşeleri elle sürükleyin.", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdown()
    }
}
