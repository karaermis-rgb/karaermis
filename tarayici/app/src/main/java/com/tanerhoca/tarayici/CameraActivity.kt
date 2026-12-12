package com.tanerhoca.tarayici

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaActionSound
import android.os.Bundle
import android.os.SystemClock
import android.util.Size
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.slider.Slider
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size as CvSize
import org.opencv.imgproc.Imgproc
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/**
 * Sürekli tarama kamerası. Kamera açık kalır; belge canlı olarak bulunur ve sabit durunca otomatik çekilir.
 * Aynı sayfa ikinci kez çekilmez. Kullanıcı ok düğmesine basana kadar sayfalar birikir.
 * Otomatik çekim kapatılırsa deklanşörle elle çekilir.
 */
class CameraActivity : AppCompatActivity() {

    companion object {
        const val RESULT_PAGES = "pages"
        private const val EXTRA_DIR = "dir"
        private const val EXTRA_MAX = "max"
        private const val EXTRA_BOOK = "book"

        /** Görüntü bu süre (ms) sabit kalınca otomatik çekilir. */
        private const val STABLE_MS = 800L
        /** Ardışık iki karenin benzerliği bunun üzerindeyse telefon sabit sayılır. */
        private const val STILL_CORR = 0.90f
        /** Benzerlik bunun altına düşerse sayfa çevrildi / kadraj değişti sayılır (kilit açılır). */
        private const val REARM_CORR = 0.55f
        /** Görüntünün ortasında yazı olduğunu gösteren en az kenar yoğunluğu. */
        private const val MIN_TEXT = 0.015
        /** Bunun üstü kaldırım, halı gibi dokulu zemin sayılır, çekilmez. */
        private const val MAX_TEXT = 0.16
        private const val MAX_STROKES = 0.12
        /** Kilidin açılması için çekilen sahneden bu kadar ardışık kare boyunca farklı görüntü gerekir. */
        private const val REARM_FRAMES = 3
        /** Kilit açıldıktan sonra sahne son çekime bu kadar benziyorsa aynı sayfadır, çekilmez. */
        private const val DUPLICATE_CORR = 0.90f
        /** Bulunan köşeler bu süreden (ms) eskiyse kırpma için kullanılmaz. */
        private const val CORNER_MAX_AGE = 700L
        private const val COOLDOWN_MS = 1200L

        /** [maxPages] 0 ise sınırsız. */
        fun intent(ctx: Context, dir: File, maxPages: Int, book: Boolean = false) =
            Intent(ctx, CameraActivity::class.java)
                .putExtra(EXTRA_DIR, dir.path)
                .putExtra(EXTRA_MAX, maxPages)
                .putExtra(EXTRA_BOOK, book)
    }

    private enum class Flash(val label: String, val icon: Int) {
        OFF("Flaş kapalı", R.drawable.ic_flash_off),
        ON("Flaş açık (çekimde)", R.drawable.ic_flash_on),
        TORCH("Fener (sürekli ışık)", R.drawable.ic_flashlight_on)
    }

    private lateinit var dir: File
    private var maxPages = 0
    /** Kitap modu: her çekim iki sayfaya bölünür. */
    private var book = false
    private val pages = mutableListOf<ScanPage>()
    private val thumbs = HashMap<Long, Bitmap>()

    private lateinit var previewView: PreviewView
    private lateinit var overlay: DetectionOverlay
    private lateinit var txtStatus: TextView
    private lateinit var txtCount: TextView
    private lateinit var btnShutter: ImageButton
    private lateinit var btnAuto: ImageButton
    private lateinit var btnFlash: ImageButton
    private lateinit var btnDone: View
    private lateinit var flashOverlay: View
    private lateinit var focusRing: View
    private lateinit var tunePanel: View
    private lateinit var thumbAdapter: ThumbAdapter
    private lateinit var thumbList: RecyclerView

    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var flash = Flash.ON
    private val sound = MediaActionSound()

    private lateinit var analysisExecutor: ExecutorService
    private val workExecutor = Executors.newSingleThreadExecutor()

    // ---- Analiz durumu (analiz iş parçacığı yazar, ana iş parçacığı okur) ----
    @Volatile private var autoEnabled = true
    private val capturing = AtomicBoolean(false)
    @Volatile private var cooldownUntil = 0L
    @Volatile private var armed = true
    /** Son çekim anındaki sahne parmak izi. */
    @Volatile private var capturedScene: FloatArray? = null
    @Volatile private var latestScene: FloatArray? = null
    @Volatile private var latestCorners: FloatArray? = null
    @Volatile private var latestCornersAt = 0L
    private var prevScene: FloatArray? = null
    private var stableSince = 0L
    private var changedFrames = 0

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startCamera() else {
            Toast.makeText(this, "Kamera izni verilmedi.", Toast.LENGTH_LONG).show()
            setResult(RESULT_CANCELED); finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_camera)

        dir = File(intent.getStringExtra(EXTRA_DIR)!!).apply { mkdirs() }
        maxPages = intent.getIntExtra(EXTRA_MAX, 0)
        book = intent.getBooleanExtra(EXTRA_BOOK, false)
        pages.addAll(ScanPage.listFromJson(savedInstanceState?.getString(RESULT_PAGES)))

        previewView = findViewById(R.id.preview)
        overlay = findViewById(R.id.detection)
        overlay.bookGuide = book
        if (book) Toast.makeText(this, "Kitabı yatık tutun: sol sayfa üstte (1), sağ sayfa altta (2).", Toast.LENGTH_LONG).show()
        txtStatus = findViewById(R.id.txtStatus)
        txtCount = findViewById(R.id.txtCount)
        btnShutter = findViewById(R.id.btnShutter)
        btnAuto = findViewById(R.id.btnAuto)
        btnFlash = findViewById(R.id.btnFlash)
        btnDone = findViewById(R.id.btnDone)
        flashOverlay = findViewById(R.id.flashOverlay)
        focusRing = findViewById(R.id.focusRing)
        tunePanel = findViewById(R.id.tunePanel)
        findViewById<View>(R.id.grid).visibility = if (Prefs.showGrid(this)) View.VISIBLE else View.GONE

        thumbList = findViewById(R.id.thumbList)
        thumbList.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        thumbAdapter = ThumbAdapter(pages, { thumbs[it.id] })
        thumbList.adapter = thumbAdapter
        pages.forEach { makeThumb(it) }

        autoEnabled = Prefs.autoCapture(this)
        flash = when (Prefs.flashMode(this)) {
            "off" -> Flash.OFF
            "torch" -> Flash.TORCH
            else -> Flash.ON
        }
        updateAutoButton()

        findViewById<ImageButton>(R.id.btnClose).setOnClickListener { confirmCancel() }
        findViewById<ImageButton>(R.id.btnTune).setOnClickListener {
            tunePanel.visibility = if (tunePanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        btnDone.setOnClickListener { finishWithPages() }
        btnShutter.setOnClickListener { manualCapture() }
        btnAuto.setOnClickListener {
            autoEnabled = !autoEnabled
            armed = true
            updateAutoButton()
            Toast.makeText(this, if (autoEnabled) "Otomatik çekim AÇIK" else "Otomatik çekim KAPALI", Toast.LENGTH_SHORT).show()
        }
        btnFlash.setOnClickListener {
            flash = Flash.entries[(flash.ordinal + 1) % Flash.entries.size]
            applyFlash()
            Toast.makeText(this, flash.label, Toast.LENGTH_SHORT).show()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = confirmCancel()
        })

        sound.load(MediaActionSound.SHUTTER_CLICK)
        analysisExecutor = Executors.newSingleThreadExecutor()
        updateCount()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(RESULT_PAGES, ScanPage.listToJson(pages))
    }

    override fun onDestroy() {
        super.onDestroy()
        analysisExecutor.shutdown()
        workExecutor.shutdown()
        sound.release()
    }

    // ---------- Kamera kurulumu ----------

    private fun captureResolution(): ResolutionSelector {
        val strategy = when (Prefs.resolution(this)) {
            "12" -> ResolutionStrategy(Size(4000, 3000), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
            "5" -> ResolutionStrategy(Size(2592, 1944), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
            "2" -> ResolutionStrategy(Size(1600, 1200), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
            else -> ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY
        }
        return ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(strategy).build()
    }

    private fun ratio43() = ResolutionSelector.Builder()
        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build()

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().setResolutionSelector(ratio43()).build()
                .also { it.surfaceProvider = previewView.surfaceProvider }

            val capture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setResolutionSelector(captureResolution())
                .build()
            imageCapture = capture

            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(
                            ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                        ).build()
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(analysisExecutor) { img ->
                try { analyze(img) } catch (_: Throwable) { } finally { img.close() }
            }

            try {
                provider.unbindAll()
                camera = provider.bindToLifecycle(
                    this, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture, analysis
                )
            } catch (e: Exception) {
                // Bazı telefonlar üç kamera akışını birlikte desteklemez: canlı kenar bulmasız aç.
                try {
                    provider.unbindAll()
                    camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
                    autoEnabled = false
                    updateAutoButton()
                    btnAuto.isEnabled = false
                    txtStatus.text = "Bu telefonda canlı kenar bulma yok — deklanşöre basın"
                    Toast.makeText(this, "Otomatik çekim bu telefonda desteklenmiyor.", Toast.LENGTH_LONG).show()
                } catch (e2: Exception) {
                    Toast.makeText(this, "Kamera açılamadı: ${e2.localizedMessage}", Toast.LENGTH_LONG).show()
                    finishWithPages()
                    return@addListener
                }
            }
            setupControls()
            applyFlash()
        }, ContextCompat.getMainExecutor(this))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupControls() {
        val cam = camera ?: return
        findViewById<Slider>(R.id.sliderZoom).addOnChangeListener { _, v, _ -> cam.cameraControl.setLinearZoom(v) }

        val exposure = cam.cameraInfo.exposureState
        val expSlider = findViewById<Slider>(R.id.sliderExposure)
        if (exposure.isExposureCompensationSupported) {
            val range = exposure.exposureCompensationRange
            expSlider.valueFrom = range.lower.toFloat()
            expSlider.valueTo = range.upper.toFloat()
            expSlider.stepSize = 1f
            expSlider.value = exposure.exposureCompensationIndex.toFloat()
            expSlider.addOnChangeListener { _, v, _ -> cam.cameraControl.setExposureCompensationIndex(v.toInt()) }
        } else findViewById<View>(R.id.rowExposure).visibility = View.GONE

        btnFlash.visibility = if (cam.cameraInfo.hasFlashUnit()) View.VISIBLE else View.GONE

        previewView.setOnTouchListener { v, ev ->
            if (ev.action == MotionEvent.ACTION_UP) {
                val point = previewView.meteringPointFactory.createPoint(ev.x, ev.y)
                cam.cameraControl.startFocusAndMetering(
                    FocusMeteringAction.Builder(point).setAutoCancelDuration(4, TimeUnit.SECONDS).build()
                )
                focusRing.x = previewView.x + ev.x - focusRing.width / 2f
                focusRing.y = previewView.y + ev.y - focusRing.height / 2f
                focusRing.alpha = 1f
                focusRing.visibility = View.VISIBLE
                focusRing.animate().alpha(0f).setStartDelay(700).setDuration(400).start()
                v.performClick()
            }
            true
        }
    }

    private fun applyFlash() {
        btnFlash.setImageResource(flash.icon)
        val cap = imageCapture ?: return
        val cam = camera ?: return
        if (!cam.cameraInfo.hasFlashUnit()) return
        cap.flashMode = if (flash == Flash.ON) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
        cam.cameraControl.enableTorch(flash == Flash.TORCH)
    }

    private fun updateAutoButton() {
        btnAuto.setImageResource(if (autoEnabled) R.drawable.ic_motion_photos_auto else R.drawable.ic_motion_photos_off)
        btnAuto.alpha = if (autoEnabled) 1f else 0.6f
    }

    // ---------- Canlı analiz ----------

    private enum class Status(val text: String) {
        SEARCHING("Belgeler aranıyor"),
        HOLD("Sabit tutun…"),
        SCANNING("Taranıyor…"),
        DUPLICATE("Sayfa zaten tarandı — sayfayı çevirin"),
        MANUAL("Otomatik tarama KAPALI — deklanşöre basın"),
        LIMIT("Sayfa sınırına ulaşıldı — ok düğmesine basın")
    }

    /** Y (parlaklık) düzleminden küçültülmüş, dik konumda gri görüntü üretir. */
    private fun grayFrame(img: ImageProxy): Mat {
        val plane = img.planes[0]
        val w = img.width; val h = img.height
        val buf = plane.buffer
        val rs = plane.rowStride
        val data = ByteArray(w * h)
        if (rs == w) buf.get(data, 0, w * h)
        else for (row in 0 until h) { buf.position(row * rs); buf.get(data, row * w, w) }
        val full = Mat(h, w, CvType.CV_8UC1)
        full.put(0, 0, data)

        val small = Mat()
        val s = 400.0 / max(w, h)
        Imgproc.resize(full, small, CvSize(), s, s, Imgproc.INTER_AREA)
        full.release()

        when (img.imageInfo.rotationDegrees) {
            90 -> Core.rotate(small, small, Core.ROTATE_90_CLOCKWISE)
            180 -> Core.rotate(small, small, Core.ROTATE_180)
            270 -> Core.rotate(small, small, Core.ROTATE_90_COUNTERCLOCKWISE)
        }
        return small
    }

    /**
     * Otomatik çekim kenar bulmaya bağlı değildir:
     * görüntü 0,8 sn sabit kalır ve ortada yazı varsa çekilir. Çekimden sonra kilitlenir;
     * görüntü belirgin şekilde değişince (sayfa çevrildi) kilit açılır.
     * Kenar bulma yalnızca kırpma önerisi ve çerçeve çizimi içindir.
     */
    private fun analyze(img: ImageProxy) {
        val gray = grayFrame(img)
        try {
            val now = SystemClock.uptimeMillis()
            val scene = DocDetector.sceneFingerprint(gray)
            val tex = DocDetector.texture(gray)
            val pageLike = tex.edges >= MIN_TEXT && tex.edges <= MAX_TEXT && tex.strokes <= MAX_STROKES
            val c = DocDetector.detect(gray)

            val touching = c != null && DocDetector.touchesBorder(c)
            if (c != null && !touching) { latestCorners = c; latestCornersAt = now }
            val look = if (touching) DetectionOverlay.Look.WARNING else DetectionOverlay.Look.TRACKING

            // Sabitlik: ardışık kareler birbirine çok benziyorsa telefon kıpırdamıyor.
            val prev = prevScene
            val frameCorr = if (prev != null && scene != null) DocDetector.correlation(prev, scene) else 0f
            prevScene = scene
            if (frameCorr < STILL_CORR) stableSince = now
            latestScene = scene
            val stable = now - stableSince >= STABLE_MS

            // Kilit: görüntü çekilen sahneden birkaç kare boyunca belirgin farklıysa sayfa çevrilmiştir.
            // (Tek karelik titreme, netleme ya da ışık değişimi kilidi açmaz.)
            val last = capturedScene
            val lastCorr = if (last != null && scene != null) DocDetector.correlation(last, scene) else 0f
            changedFrames = if (lastCorr < REARM_CORR) changedFrames + 1 else 0
            if (!armed && changedFrames >= REARM_FRAMES) armed = true

            if (limitReached()) { post(Status.LIMIT, c, look); return }
            if (!autoEnabled) { post(Status.MANUAL, c, look); return }
            if (capturing.get() || now < cooldownUntil) { post(Status.SCANNING, c, DetectionOverlay.Look.READY); return }
            if (!armed) { post(if (stable) Status.DUPLICATE else Status.SEARCHING, c, look); return }
            if (scene == null || !pageLike) { post(Status.SEARCHING, c, look); return }
            if (!stable) { post(Status.HOLD, c, look); return }
            // Kilit açıldı ama aynı sayfaya geri dönülmüş (telefon kaldırılıp yeniden tutuldu).
            if (last != null && lastCorr >= DUPLICATE_CORR) { post(Status.DUPLICATE, c, look); return }

            if (capturing.compareAndSet(false, true)) {
                val corners = recentCorners(now)
                runOnUiThread {
                    overlay.show(corners.takeUnless { it === ScanPage.FULL }, DetectionOverlay.Look.READY)
                    txtStatus.text = Status.SCANNING.text
                    takePicture(corners, scene)
                }
            }
        } finally {
            gray.release()
        }
    }

    private fun recentCorners(now: Long): FloatArray =
        latestCorners?.takeIf { now - latestCornersAt < CORNER_MAX_AGE } ?: ScanPage.FULL

    private fun post(s: Status, c: FloatArray?, look: DetectionOverlay.Look) = runOnUiThread {
        if (isFinishing) return@runOnUiThread
        txtStatus.text = s.text
        overlay.show(c, look)
    }

    private fun limitReached() = maxPages > 0 && pages.size >= maxPages

    // ---------- Çekim ----------

    private fun manualCapture() {
        if (limitReached()) { finishWithPages(); return }
        if (!capturing.compareAndSet(false, true)) return
        takePicture(recentCorners(SystemClock.uptimeMillis()), latestScene)
    }

    private fun takePicture(corners: FloatArray, fp: FloatArray?) {
        val cap = imageCapture
        if (cap == null) { capturing.set(false); return }
        btnShutter.isEnabled = false
        val raw = File(dir, "raw_${System.nanoTime()}.jpg")

        cap.takePicture(
            ImageCapture.OutputFileOptions.Builder(raw).build(),
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    sound.play(MediaActionSound.SHUTTER_CLICK)
                    flashOverlay.alpha = 0.8f
                    flashOverlay.animate().alpha(0f).setDuration(250).start()

                    val page = ScanPage(
                        id = ScanPage.newId(), original = raw.path, corners = corners.copyOf(),
                        rotation = 0, filter = Prefs.defaultFilter(this@CameraActivity),
                        enhance = Prefs.enhanceDefault(this@CameraActivity)
                    )
                    // Önizleme ve çekim 3:4 dikey; kitap modunda iki sayfaya böl.
                    val newPages = if (book) ScanPage.splitBook(page, 3f / 4f) else listOf(page)
                    val start = pages.size
                    pages += newPages
                    thumbAdapter.notifyItemRangeInserted(start, newPages.size)
                    thumbList.scrollToPosition(pages.size - 1)
                    newPages.forEach { makeThumb(it) }
                    updateCount()

                    capturedScene = fp
                    armed = false
                    cooldownUntil = SystemClock.uptimeMillis() + COOLDOWN_MS
                    btnShutter.isEnabled = true
                    capturing.set(false)

                    if (maxPages == 1) finishWithPages()
                }

                override fun onError(e: ImageCaptureException) {
                    btnShutter.isEnabled = true
                    capturing.set(false)
                    Toast.makeText(this@CameraActivity, "Çekim hatası: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                }
            }
        )
    }

    private fun makeThumb(p: ScanPage) {
        workExecutor.execute {
            val t = runCatching { PageRenderer.render(p, 240) }.getOrNull() ?: return@execute
            runOnUiThread {
                thumbs[p.id] = t
                val i = pages.indexOf(p)
                if (i >= 0) thumbAdapter.notifyItemChanged(i)
            }
        }
    }

    private fun updateCount() {
        val n = pages.size
        txtCount.text = when {
            maxPages > 0 -> "$n / $maxPages"
            n == 0 -> ""
            else -> "$n sayfa"
        }
        btnDone.isEnabled = n > 0
        btnDone.alpha = if (n > 0) 1f else 0.4f
    }

    // ---------- Çıkış ----------

    private fun confirmCancel() {
        if (pages.isEmpty()) { setResult(RESULT_CANCELED); finish(); return }
        AlertDialog.Builder(this)
            .setTitle("Taramadan çıkılsın mı?")
            .setMessage("Bu kamerada çekilen ${pages.size} sayfa silinecek.")
            .setPositiveButton("Sil ve çık") { _, _ ->
                pages.forEach { File(it.original).delete() }
                camera?.cameraControl?.enableTorch(false)
                setResult(RESULT_CANCELED); finish()
            }
            .setNeutralButton("Sayfaları kullan") { _, _ -> finishWithPages() }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun finishWithPages() {
        camera?.cameraControl?.enableTorch(false)
        setResult(RESULT_OK, Intent().putExtra(RESULT_PAGES, ScanPage.listToJson(pages)))
        finish()
    }
}
