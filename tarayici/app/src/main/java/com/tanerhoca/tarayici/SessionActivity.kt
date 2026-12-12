package com.tanerhoca.tarayici

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.util.LruCache
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.File
import java.util.Collections
import java.util.UUID
import java.util.concurrent.Executors

/**
 * İnceleme ekranı: taranan sayfalar burada toplanır, düzenlenir ve yalnızca "Kaydet"e basınca kaydedilir.
 */
class SessionActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_PROFILE = "profile"
        private const val EXTRA_CLASS = "cls"
        private const val EXTRA_METHOD = "method"
        private const val STATE_PAGES = "pages"
        private const val STATE_DIR = "dir"
        private const val STATE_SELECTED = "sel"

        fun intent(ctx: Context, profile: Profile, cls: String, method: String) =
            Intent(ctx, SessionActivity::class.java)
                .putExtra(EXTRA_PROFILE, profile.name)
                .putExtra(EXTRA_CLASS, cls)
                .putExtra(EXTRA_METHOD, method)
    }

    private lateinit var profile: Profile
    private lateinit var cls: String
    private lateinit var sessionDir: File
    private val pages = mutableListOf<ScanPage>()
    private var selected = 0

    private val io = Executors.newSingleThreadExecutor()
    private val previewExec = Executors.newSingleThreadExecutor()
    private val thumbExec = Executors.newSingleThreadExecutor()
    private val thumbCache = LruCache<String, Bitmap>(60)
    private val thumbPending = HashSet<String>()
    private var previewToken = 0

    private lateinit var imgPreview: ImageView
    private lateinit var previewProgress: ProgressBar
    private lateinit var txtPageLabel: TextView
    private lateinit var txtHint: TextView
    private lateinit var btnEnhance: MaterialButton
    private lateinit var btnFilter: MaterialButton
    private lateinit var btnSave: Button
    private lateinit var btnAdd: ImageButton
    private lateinit var thumbAdapter: ThumbAdapter
    private var savingDialog: AlertDialog? = null

    // ---------- Sayfa kaynakları ----------

    private val scannerLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val scan = if (result.resultCode == RESULT_OK)
            GmsDocumentScanningResult.fromActivityResultIntent(result.data) else null
        val uris = scan?.pages.orEmpty().map { it.imageUri }
        if (uris.isEmpty()) { afterAcquire(0); return@registerForActivityResult }
        io.execute {
            val added = uris.mapNotNull { uri ->
                runCatching {
                    val f = File(sessionDir, "g_${System.nanoTime()}.jpg")
                    contentResolver.openInputStream(uri).use { input ->
                        f.outputStream().use { requireNotNull(input).copyTo(it) }
                    }
                    // Google tarayıcısı zaten kırpıp iyileştirdiği için ek işlem uygulanmaz.
                    ScanPage(ScanPage.newId(), f.path, ScanPage.FULL.copyOf(), 0, PageFilter.ORIGINAL, false)
                }.getOrNull()
            }
            val final = if (profile == Profile.BOOK) added.flatMap { splitPage(it) } else added
            runOnUiThread { pages.addAll(final); afterAcquire(final.size) }
        }
    }

    private val galleryLauncher = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(30)
    ) { uris ->
        if (uris.isEmpty()) { afterAcquire(0); return@registerForActivityResult }
        val filter = Prefs.defaultFilter(this)
        val enhance = Prefs.enhanceDefault(this)
        io.execute {
            val added = uris.mapNotNull { uri ->
                runCatching {
                    val f = File(sessionDir, "p_${System.nanoTime()}.jpg")
                    contentResolver.openInputStream(uri).use { input ->
                        f.outputStream().use { requireNotNull(input).copyTo(it) }
                    }
                    // Fotoğrafta kâğıdın kenarları bulunursa kırp, bulunamazsa olduğu gibi al.
                    val small = ImageTools.decodeOriented(f, 800)
                    val c = PageRenderer.detectInBitmap(small) ?: ScanPage.FULL.copyOf()
                    small.recycle()
                    ScanPage(ScanPage.newId(), f.path, c, 0, filter, enhance)
                }.getOrNull()
            }
            val final = if (profile == Profile.BOOK) added.flatMap { splitPage(it) } else added
            runOnUiThread {
                if (added.size < uris.size) Toast.makeText(this, "Bazı fotoğraflar açılamadı.", Toast.LENGTH_SHORT).show()
                pages.addAll(final); afterAcquire(final.size)
            }
        }
    }

    /** Kitap çekimini iki sayfaya böler (ana iş parçacığı dışında çağırın). */
    private fun splitPage(p: ScanPage): List<ScanPage> {
        val b = ImageTools.rotate(ImageTools.decodeOriented(File(p.original), 400), p.rotation)
        val aspect = b.width.toFloat() / b.height
        b.recycle()
        return ScanPage.splitBook(p, aspect)
    }

    private val cameraLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val added = if (result.resultCode == RESULT_OK)
            ScanPage.listFromJson(result.data?.getStringExtra(CameraActivity.RESULT_PAGES))
                .filter { File(it.original).exists() } else emptyList()
        pages.addAll(added)
        afterAcquire(added.size)
    }

    private val cropLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data ?: return@registerForActivityResult
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val id = data.getLongExtra(CropActivity.RESULT_ID, -1)
        val p = pages.firstOrNull { it.id == id } ?: return@registerForActivityResult
        data.getFloatArrayExtra(CropActivity.RESULT_CORNERS)?.let { p.corners = it }
        p.rotation = data.getIntExtra(CropActivity.RESULT_ROTATION, p.rotation)
        p.version++
        refresh()
    }

    // ---------- Yaşam döngüsü ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_session)

        profile = Profile.valueOf(intent.getStringExtra(EXTRA_PROFILE) ?: Profile.MULTI.name)
        cls = intent.getStringExtra(EXTRA_CLASS) ?: Prefs.OTHER_CLASS
        sessionDir = savedInstanceState?.getString(STATE_DIR)?.let { File(it) }
            ?: File(cacheDir, "session_${System.currentTimeMillis()}").apply { mkdirs() }
        pages.addAll(ScanPage.listFromJson(savedInstanceState?.getString(STATE_PAGES)).filter { File(it.original).exists() })
        selected = savedInstanceState?.getInt(STATE_SELECTED) ?: 0

        findViewById<MaterialToolbar>(R.id.toolbar).apply {
            title = profile.title
            subtitle = if (cls == Prefs.OTHER_CLASS) "Sınıf yok" else "Sınıf: $cls"
            setNavigationOnClickListener { confirmDiscard() }
        }

        imgPreview = findViewById(R.id.imgPreview)
        previewProgress = findViewById(R.id.previewProgress)
        txtPageLabel = findViewById(R.id.txtPageLabel)
        txtHint = findViewById(R.id.txtHint)
        btnEnhance = findViewById(R.id.btnEnhance)
        btnFilter = findViewById(R.id.btnFilter)
        btnSave = findViewById(R.id.btnSave)
        btnAdd = findViewById(R.id.btnAddPage)

        val strip = findViewById<RecyclerView>(R.id.thumbStrip)
        strip.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        thumbAdapter = ThumbAdapter(pages, ::thumbFor) { pos -> selected = pos; refresh() }
        strip.adapter = thumbAdapter
        dragHelper.attachToRecyclerView(strip)

        btnEnhance.setOnClickListener {
            current()?.let { it.enhance = !it.enhance; it.version++; refresh() }
        }
        btnFilter.setOnClickListener { chooseFilter() }
        findViewById<MaterialButton>(R.id.btnCrop).setOnClickListener {
            current()?.let { cropLauncher.launch(CropActivity.intent(this, it)) }
        }
        findViewById<ImageButton>(R.id.btnDeletePage).setOnClickListener { deleteCurrent() }
        btnAdd.setOnClickListener { showAddMenu(it) }
        findViewById<Button>(R.id.btnDiscard).setOnClickListener { confirmDiscard() }
        btnSave.setOnClickListener { confirmAndSave() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = confirmDiscard()
        })

        refresh()
        if (savedInstanceState == null) acquire(intent.getStringExtra(EXTRA_METHOD) ?: Prefs.METHOD_CONTINUOUS)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_DIR, sessionDir.path)
        outState.putString(STATE_PAGES, ScanPage.listToJson(pages))
        outState.putInt(STATE_SELECTED, selected)
    }

    override fun onDestroy() {
        super.onDestroy()
        savingDialog?.dismiss()
        io.shutdown(); previewExec.shutdown(); thumbExec.shutdown()
    }

    private fun current(): ScanPage? = pages.getOrNull(selected)

    // ---------- Sayfa ekleme ----------

    private fun remaining(): Int? = if (profile.maxPages == 0) null else profile.maxPages - pages.size

    private fun showAddMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, "Sürekli Tarama")
            menu.add(0, 2, 1, "Google Tarayıcı")
            menu.add(0, 3, 2, "Galeriden ekle")
            if (current() != null) menu.add(0, 4, 3, "Seçili sayfayı ikiye böl (kitap)")
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> acquire(Prefs.METHOD_CONTINUOUS)
                    2 -> acquire(Prefs.METHOD_SMART)
                    3 -> acquire(Prefs.METHOD_GALLERY)
                    4 -> splitCurrent()
                }
                true
            }
        }.show()
    }

    private fun acquire(method: String) {
        val rem = remaining()
        if (rem != null && rem <= 0) {
            Toast.makeText(this, "Bu profil en fazla ${profile.maxPages} sayfa alır.", Toast.LENGTH_SHORT).show()
            return
        }
        when (method) {
            Prefs.METHOD_SMART -> startGoogle(rem)
            Prefs.METHOD_GALLERY -> galleryLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
            else -> cameraLauncher.launch(
                CameraActivity.intent(this, sessionDir, rem ?: 0, book = profile == Profile.BOOK)
            )
        }
    }

    private fun splitCurrent() {
        val p = current() ?: return
        io.execute {
            val halves = runCatching { splitPage(p) }.getOrNull() ?: return@execute
            runOnUiThread {
                val i = pages.indexOf(p)
                if (i < 0) return@runOnUiThread
                pages.removeAt(i)
                pages.addAll(i, halves)
                selected = i
                refresh()
            }
        }
    }

    private fun startGoogle(rem: Int?) {
        val limit = when {
            rem != null -> rem
            profile == Profile.EXAM && pages.size < 2 -> 2 - pages.size
            else -> 30
        }
        val mode = when (Prefs.scannerMode(this)) {
            "base" -> GmsDocumentScannerOptions.SCANNER_MODE_BASE
            "filter" -> GmsDocumentScannerOptions.SCANNER_MODE_BASE_WITH_FILTER
            else -> GmsDocumentScannerOptions.SCANNER_MODE_FULL
        }
        val options = GmsDocumentScannerOptions.Builder()
            .setScannerMode(mode)
            .setGalleryImportAllowed(Prefs.galleryImport(this))
            .setPageLimit(limit)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .build()
        GmsDocumentScanning.getClient(options).getStartScanIntent(this)
            .addOnSuccessListener { scannerLauncher.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { e ->
                AlertDialog.Builder(this)
                    .setTitle("Google Tarayıcı açılamadı")
                    .setMessage("${e.localizedMessage}\n\nSürekli Tarama'yı kullanabilirsiniz.")
                    .setPositiveButton("Sürekli Tarama") { _, _ -> acquire(Prefs.METHOD_CONTINUOUS) }
                    .setNegativeButton("Kapat") { _, _ -> afterAcquire(0) }
                    .show()
            }
    }

    private fun afterAcquire(added: Int) {
        if (pages.isEmpty()) {
            sessionDir.deleteRecursively(); finish(); return
        }
        if (added > 0) selected = pages.size - added
        refresh()
    }

    // ---------- Görünüm ----------

    private fun refresh() {
        if (pages.isEmpty()) return
        selected = selected.coerceIn(0, pages.size - 1)
        val p = pages[selected]
        val n = pages.size

        thumbAdapter.selected = selected
        thumbAdapter.notifyDataSetChanged()

        txtPageLabel.text = "${profile.pageLabel(selected)}  ·  ${selected + 1} / $n"
        btnEnhance.isChecked = p.enhance
        btnFilter.text = "Filtre: ${p.filter.label}"
        btnSave.text = "Kaydet ($n)"
        val rem = remaining()
        btnAdd.isEnabled = rem == null || rem > 0
        btnAdd.alpha = if (btnAdd.isEnabled) 1f else 0.4f
        txtHint.text = when {
            profile == Profile.EXAM && n < 2 -> "Arka yüz eksik: + düğmesiyle arka yüzü tarayın."
            profile == Profile.EXAM && n > 2 -> "Sınav kâğıdı 2 sayfa olmalı; fazla sayfayı silin."
            profile == Profile.BOOK -> "Her çekim iki sayfaya bölündü. Yanlış bölünen sayfayı \"Kırp ve döndür\" ile düzeltin."
            n > 1 -> "Sırayı değiştirmek için küçük resme basılı tutup sürükleyin."
            else -> ""
        }
        txtHint.visibility = if (txtHint.text.isEmpty()) View.GONE else View.VISIBLE
        loadPreview(p)
    }

    private fun loadPreview(p: ScanPage) {
        val token = ++previewToken
        previewProgress.visibility = View.VISIBLE
        previewExec.execute {
            val b = runCatching { PageRenderer.render(p, 1400) }.getOrNull()
            runOnUiThread {
                if (token != previewToken) { b?.recycle(); return@runOnUiThread }
                previewProgress.visibility = View.GONE
                if (b != null) imgPreview.setImageBitmap(b)
                else Toast.makeText(this, "Sayfa gösterilemedi.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun thumbFor(p: ScanPage): Bitmap? {
        val key = p.key("t")
        thumbCache.get(key)?.let { return it }
        if (thumbPending.add(key)) {
            thumbExec.execute {
                val b = runCatching { PageRenderer.render(p, 240) }.getOrNull()
                runOnUiThread {
                    thumbPending.remove(key)
                    if (b != null) {
                        thumbCache.put(key, b)
                        val i = pages.indexOf(p)
                        if (i >= 0) thumbAdapter.notifyItemChanged(i)
                    }
                }
            }
        }
        return null
    }

    // ---------- Düzenleme ----------

    private fun chooseFilter() {
        val p = current() ?: return
        val items = PageFilter.entries.map { it.label }.toTypedArray()
        var choice = p.filter.ordinal
        AlertDialog.Builder(this)
            .setTitle("Filtre")
            .setSingleChoiceItems(items, choice) { _, which -> choice = which }
            .setPositiveButton("Bu sayfaya") { _, _ ->
                p.filter = PageFilter.entries[choice]; p.version++; refresh()
            }
            .setNeutralButton("Tüm sayfalara") { _, _ ->
                pages.forEach { it.filter = PageFilter.entries[choice]; it.version++ }
                refresh()
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun deleteCurrent() {
        val p = current() ?: return
        AlertDialog.Builder(this)
            .setMessage("${profile.pageLabel(selected)} silinsin mi?")
            .setPositiveButton("Sil") { _, _ ->
                pages.remove(p)
                // Kitap sayfalarında iki yarı aynı fotoğrafı kullanır; son kullanan silinince sil.
                if (pages.none { it.original == p.original }) File(p.original).delete()
                if (pages.isEmpty()) acquire(Prefs.lastMethod(this))
                else refresh()
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private val dragHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
        ItemTouchHelper.START or ItemTouchHelper.END, 0
    ) {
        override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
            val a = from.bindingAdapterPosition
            val b = to.bindingAdapterPosition
            val sel = pages.getOrNull(selected)
            Collections.swap(pages, a, b)
            thumbAdapter.notifyItemMoved(a, b)
            selected = pages.indexOf(sel).coerceAtLeast(0)
            return true
        }

        override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) = Unit

        override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
            super.clearView(rv, vh)
            refresh()
        }
    })

    // ---------- Çıkış ve kayıt ----------

    private fun confirmDiscard() {
        if (pages.isEmpty()) { sessionDir.deleteRecursively(); finish(); return }
        AlertDialog.Builder(this)
            .setTitle("Taramalar silinsin mi?")
            .setMessage("${pages.size} sayfa kaydedilmedi. Silinecek.")
            .setPositiveButton("Taramaları sil") { _, _ -> sessionDir.deleteRecursively(); finish() }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun confirmAndSave() {
        val expected = profile.expectedPages
        if (expected > 0 && pages.size != expected) {
            AlertDialog.Builder(this)
                .setTitle("Sayfa sayısı farklı")
                .setMessage("${profile.title} $expected sayfa (ön + arka) bekliyor, şu an ${pages.size} sayfa var.")
                .setPositiveButton("Yine de kaydet") { _, _ -> save() }
                .setNegativeButton("Geri dön", null)
                .show()
        } else save()
    }

    private fun save() {
        savingDialog = AlertDialog.Builder(this)
            .setTitle("Kaydediliyor…")
            .setMessage("PDF ve resimler hazırlanıyor, lütfen bekleyin.")
            .setCancelable(false)
            .show()

        val quality = Prefs.jpegQuality(this)
        val maxSide = ImageTools.effectiveMaxSide(Prefs.maxSide(this))
        val paper = Prefs.pdfPaper(this)
        val snapshot = pages.toList()

        io.execute {
            try {
                val id = UUID.randomUUID().toString()
                val base = Naming.build(this, profile, cls)

                val pdfPages = mutableListOf<MiniPdf.Page>()
                val imageUris = mutableListOf<String>()
                val suffixes = mutableListOf<String>()

                snapshot.forEachIndexed { i, page ->
                    val bmp = PageRenderer.render(page, maxSide)
                    if (i == 0) ImageTools.writeThumbnail(bmp, RecordStore.thumbFile(this, id))
                    val bytes = ImageTools.jpegBytes(bmp, quality)
                    pdfPages += MiniPdf.Page(bytes, bmp.width, bmp.height)
                    bmp.recycle()

                    val suffix = profile.pageSuffix(i)
                    val uri = MediaSaver.insert(this, "${base}_$suffix.jpg", "image/jpeg", cls) { it.write(bytes) }
                    imageUris += uri.toString()
                    suffixes += suffix
                }

                val pdfUri = MediaSaver.insert(this, "$base.pdf", "application/pdf", cls) { out ->
                    MiniPdf.write(out, pdfPages, paper)
                }

                RecordStore.add(
                    this, ScanRecord(
                        id = id, name = base, cls = cls, profile = profile,
                        createdAt = System.currentTimeMillis(), pageCount = snapshot.size,
                        pdfUri = pdfUri.toString(), imageUris = imageUris, suffixes = suffixes
                    )
                )
                sessionDir.deleteRecursively()
                val drive = Prefs.driveAuto(this) && Prefs.driveConnected(this)
                if (drive) DriveSync.enqueue(this, id)

                runOnUiThread {
                    savingDialog?.dismiss()
                    val extra = if (drive) " — Drive'a yükleniyor…" else ""
                    Toast.makeText(this, "Kaydedildi: $base.pdf$extra", Toast.LENGTH_LONG).show()
                    setResult(RESULT_OK)
                    finish()
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    savingDialog?.dismiss()
                    AlertDialog.Builder(this)
                        .setTitle("Kaydetme hatası")
                        .setMessage(e.localizedMessage ?: e.toString())
                        .setPositiveButton("Tamam", null)
                        .show()
                }
            }
        }
    }
}
