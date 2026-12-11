package com.tanerhoca.tarayici

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Size
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.android.material.slider.Slider
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Tam ayarlı kamera. Otomatik çekim yoktur: fotoğrafı kullanıcı çeker, ardından köşeleri elle kırpar.
 * Kullanıcı "Bitti"ye basana kadar istediği kadar sayfa çekebilir.
 */
class CameraActivity : AppCompatActivity() {

    companion object {
        const val RESULT_PATHS = "paths"
        private const val EXTRA_DIR = "dir"
        private const val EXTRA_MAX = "max"

        /** [maxPages] 0 ise sınırsız. */
        fun intent(ctx: Context, dir: File, maxPages: Int) =
            Intent(ctx, CameraActivity::class.java)
                .putExtra(EXTRA_DIR, dir.path)
                .putExtra(EXTRA_MAX, maxPages)
    }

    private enum class Flash(val label: String, val icon: Int) {
        OFF("Flaş kapalı", R.drawable.ic_flash_off),
        ON("Flaş açık (çekimde)", R.drawable.ic_flash_on),
        TORCH("Fener (sürekli ışık)", R.drawable.ic_flashlight_on)
    }

    private lateinit var dir: File
    private var maxPages = 0
    private val captured = ArrayList<String>()

    private lateinit var previewView: PreviewView
    private lateinit var btnShutter: ImageButton
    private lateinit var btnFlash: ImageButton
    private lateinit var btnDone: Button
    private lateinit var txtCount: TextView
    private lateinit var focusRing: View

    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var flash = Flash.ON
    private var busy = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startCamera() else {
            Toast.makeText(this, "Kamera izni verilmedi.", Toast.LENGTH_LONG).show()
            finishWithResult()
        }
    }

    private val cropLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        busy = false
        btnShutter.isEnabled = true
        val path = result.data?.getStringExtra(CropActivity.RESULT_PATH)
        if (result.resultCode == RESULT_OK && path != null) {
            captured += path
            updateCount()
            if (maxPages > 0 && captured.size >= maxPages) finishWithResult()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_camera)

        dir = File(intent.getStringExtra(EXTRA_DIR)!!).apply { mkdirs() }
        maxPages = intent.getIntExtra(EXTRA_MAX, 0)
        savedInstanceState?.getStringArrayList(RESULT_PATHS)?.let { captured.addAll(it) }

        previewView = findViewById(R.id.preview)
        btnShutter = findViewById(R.id.btnShutter)
        btnFlash = findViewById(R.id.btnFlash)
        btnDone = findViewById(R.id.btnDone)
        txtCount = findViewById(R.id.txtCount)
        focusRing = findViewById(R.id.focusRing)
        findViewById<View>(R.id.grid).visibility = if (Prefs.showGrid(this)) View.VISIBLE else View.GONE

        flash = when (Prefs.flashMode(this)) {
            "off" -> Flash.OFF
            "torch" -> Flash.TORCH
            else -> Flash.ON
        }

        findViewById<ImageButton>(R.id.btnClose).setOnClickListener { finishWithResult() }
        btnDone.setOnClickListener { finishWithResult() }
        btnShutter.setOnClickListener { takePhoto() }
        btnFlash.setOnClickListener {
            flash = Flash.entries[(flash.ordinal + 1) % Flash.entries.size]
            applyFlash()
            Toast.makeText(this, flash.label, Toast.LENGTH_SHORT).show()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = finishWithResult()
        })

        updateCount()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(RESULT_PATHS, captured)
    }

    private fun resolutionSelector(): ResolutionSelector {
        val strategy = when (Prefs.resolution(this)) {
            "12" -> ResolutionStrategy(Size(4000, 3000), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
            "5" -> ResolutionStrategy(Size(2592, 1944), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
            "2" -> ResolutionStrategy(Size(1600, 1200), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
            else -> ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY
        }
        return ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(strategy)
            .build()
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build()
                ).build()
                .also { it.surfaceProvider = previewView.surfaceProvider }

            val capture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setResolutionSelector(resolutionSelector())
                .build()
            imageCapture = capture

            try {
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
                setupControls()
                applyFlash()
            } catch (e: Exception) {
                Toast.makeText(this, "Kamera açılamadı: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                finishWithResult()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupControls() {
        val cam = camera ?: return

        // Yakınlaştırma
        findViewById<Slider>(R.id.sliderZoom).apply {
            value = 0f
            addOnChangeListener { _, v, _ -> cam.cameraControl.setLinearZoom(v) }
        }

        // Pozlama (parlaklık)
        val exposure = cam.cameraInfo.exposureState
        val expSlider = findViewById<Slider>(R.id.sliderExposure)
        val expRow = findViewById<View>(R.id.rowExposure)
        if (exposure.isExposureCompensationSupported) {
            val range = exposure.exposureCompensationRange
            expSlider.valueFrom = range.lower.toFloat()
            expSlider.valueTo = range.upper.toFloat()
            expSlider.stepSize = 1f
            expSlider.value = exposure.exposureCompensationIndex.toFloat()
            expSlider.addOnChangeListener { _, v, _ -> cam.cameraControl.setExposureCompensationIndex(v.toInt()) }
        } else expRow.visibility = View.GONE

        // Flaş yoksa düğmeyi gizle
        btnFlash.visibility = if (cam.cameraInfo.hasFlashUnit()) View.VISIBLE else View.GONE

        // Dokunarak netleme
        previewView.setOnTouchListener { v, ev ->
            if (ev.action == MotionEvent.ACTION_UP) {
                val point = previewView.meteringPointFactory.createPoint(ev.x, ev.y)
                val action = FocusMeteringAction.Builder(point)
                    .setAutoCancelDuration(4, TimeUnit.SECONDS).build()
                cam.cameraControl.startFocusAndMetering(action)
                showFocusRing(ev.x, ev.y)
                v.performClick()
            }
            true
        }
    }

    private fun showFocusRing(x: Float, y: Float) {
        focusRing.x = previewView.x + x - focusRing.width / 2f
        focusRing.y = previewView.y + y - focusRing.height / 2f
        focusRing.alpha = 1f
        focusRing.visibility = View.VISIBLE
        focusRing.animate().alpha(0f).setStartDelay(700).setDuration(400).start()
    }

    private fun applyFlash() {
        btnFlash.setImageResource(flash.icon)
        val cap = imageCapture ?: return
        val cam = camera ?: return
        if (!cam.cameraInfo.hasFlashUnit()) return
        cap.flashMode = if (flash == Flash.ON) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
        cam.cameraControl.enableTorch(flash == Flash.TORCH)
    }

    private fun takePhoto() {
        val cap = imageCapture ?: return
        if (busy) return
        busy = true
        btnShutter.isEnabled = false

        val raw = File(dir, "raw_${System.nanoTime()}.jpg")
        cap.takePicture(
            ImageCapture.OutputFileOptions.Builder(raw).build(),
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    val out = File(dir, "p_${System.nanoTime()}.jpg")
                    cropLauncher.launch(CropActivity.intent(this@CameraActivity, raw, out))
                }

                override fun onError(e: ImageCaptureException) {
                    busy = false
                    btnShutter.isEnabled = true
                    Toast.makeText(this@CameraActivity, "Çekim hatası: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                }
            }
        )
    }

    private fun updateCount() {
        val n = captured.size
        txtCount.text = if (maxPages > 0) "$n / $maxPages" else "$n sayfa"
        btnDone.text = "Bitti ($n)"
    }

    private fun finishWithResult() {
        camera?.cameraControl?.enableTorch(false)
        setResult(RESULT_OK, Intent().putStringArrayListExtra(RESULT_PATHS, captured))
        finish()
    }
}
