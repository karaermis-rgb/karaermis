package com.tanerhoca.tarayici

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.File
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Taranan sayfaların toplandığı ekran. Kullanıcı "Bitir ve Kaydet"e basmadıkça hiçbir dosya kaydedilmez;
 * "+ Sayfa ekle" ile istediği kadar akıllı tarama veya manuel kamera oturumu ekleyebilir.
 */
class SessionActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_PROFILE = "profile"
        private const val EXTRA_CLASS = "cls"
        private const val EXTRA_METHOD = "method"
        private const val STATE_PAGES = "pages"
        private const val STATE_DIR = "dir"

        fun intent(ctx: Context, profile: Profile, cls: String, method: String) =
            Intent(ctx, SessionActivity::class.java)
                .putExtra(EXTRA_PROFILE, profile.name)
                .putExtra(EXTRA_CLASS, cls)
                .putExtra(EXTRA_METHOD, method)
    }

    private lateinit var profile: Profile
    private lateinit var cls: String
    private lateinit var sessionDir: File
    private val pages = mutableListOf<File>()
    private val io = Executors.newSingleThreadExecutor()

    private lateinit var adapter: PageAdapter
    private lateinit var txtHint: TextView
    private lateinit var btnAdd: Button
    private lateinit var btnFinish: Button
    private var savingDialog: AlertDialog? = null

    private val scannerLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val scan = if (result.resultCode == RESULT_OK)
            GmsDocumentScanningResult.fromActivityResultIntent(result.data) else null
        val uris = scan?.pages.orEmpty().map { it.imageUri }
        if (uris.isEmpty()) {
            afterAcquire()
            return@registerForActivityResult
        }
        io.execute {
            val added = uris.mapNotNull { uri ->
                runCatching {
                    val f = newPageFile()
                    contentResolver.openInputStream(uri).use { input ->
                        f.outputStream().use { requireNotNull(input).copyTo(it) }
                    }
                    f
                }.getOrNull()
            }
            runOnUiThread { pages.addAll(added); afterAcquire() }
        }
    }

    private val cameraLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        result.data?.getStringArrayListExtra(CameraActivity.RESULT_PATHS)
            ?.map { File(it) }?.filter { it.exists() }
            ?.let { pages.addAll(it) }
        afterAcquire()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_session)

        profile = Profile.valueOf(intent.getStringExtra(EXTRA_PROFILE) ?: Profile.MULTI.name)
        cls = intent.getStringExtra(EXTRA_CLASS) ?: Prefs.OTHER_CLASS

        sessionDir = savedInstanceState?.getString(STATE_DIR)?.let { File(it) }
            ?: File(cacheDir, "session_${System.currentTimeMillis()}").apply { mkdirs() }
        savedInstanceState?.getStringArrayList(STATE_PAGES)?.map { File(it) }?.filter { it.exists() }
            ?.let { pages.addAll(it) }

        findViewById<MaterialToolbar>(R.id.toolbar).apply {
            title = profile.title
            subtitle = if (cls == Prefs.OTHER_CLASS) "Sınıf yok" else "Sınıf: $cls"
            setNavigationOnClickListener { confirmDiscard() }
        }
        txtHint = findViewById(R.id.txtHint)
        btnAdd = findViewById(R.id.btnAddPage)
        btnFinish = findViewById(R.id.btnFinish)

        val list = findViewById<RecyclerView>(R.id.pageList)
        list.layoutManager = GridLayoutManager(this, 2)
        adapter = PageAdapter()
        list.adapter = adapter
        dragHelper.attachToRecyclerView(list)

        btnAdd.setOnClickListener { v -> showAddMenu(v) }
        btnFinish.setOnClickListener { confirmAndSave() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = confirmDiscard()
        })

        refresh()
        if (savedInstanceState == null) {
            acquire(intent.getStringExtra(EXTRA_METHOD) ?: Prefs.METHOD_SMART)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_DIR, sessionDir.path)
        outState.putStringArrayList(STATE_PAGES, ArrayList(pages.map { it.path }))
    }

    private fun newPageFile() = File(sessionDir, "p_${System.nanoTime()}.jpg")

    /** Bu oturuma daha kaç sayfa eklenebilir; null = sınırsız. */
    private fun remaining(): Int? =
        if (profile.maxPages == 0) null else profile.maxPages - pages.size

    private fun showAddMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, "Akıllı Tarama (otomatik kenar)")
            menu.add(0, 2, 1, "Manuel Kamera (tam ayar)")
            setOnMenuItemClickListener {
                acquire(if (it.itemId == 1) Prefs.METHOD_SMART else Prefs.METHOD_MANUAL); true
            }
        }.show()
    }

    private fun acquire(method: String) {
        val rem = remaining()
        if (rem != null && rem <= 0) {
            Toast.makeText(this, "Bu profil en fazla ${profile.maxPages} sayfa alır.", Toast.LENGTH_SHORT).show()
            return
        }
        if (method == Prefs.METHOD_MANUAL) startManual(rem) else startSmart(rem)
    }

    private fun startSmart(rem: Int?) {
        // Sınavda ön + arka tamamlanınca tarayıcı kendiliğinden döner; kaydetme yine de kullanıcıya bağlıdır.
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
                    .setTitle("Akıllı tarama açılamadı")
                    .setMessage("${e.localizedMessage}\n\nGoogle Play Hizmetleri'ni güncelleyin ya da Manuel Kamera'yı kullanın.")
                    .setPositiveButton("Manuel Kamera") { _, _ -> startManual(rem) }
                    .setNegativeButton("Kapat") { _, _ -> afterAcquire() }
                    .show()
            }
    }

    private fun startManual(rem: Int?) {
        cameraLauncher.launch(CameraActivity.intent(this, sessionDir, rem ?: 0))
    }

    /** Tarayıcı/kamera döndükten sonra: hiç sayfa yoksa oturumu kapat, varsa listeyi göster. */
    private fun afterAcquire() {
        if (pages.isEmpty()) {
            sessionDir.deleteRecursively()
            finish()
        } else refresh()
    }

    private fun refresh() {
        adapter.notifyDataSetChanged()
        val n = pages.size
        val rem = remaining()
        btnAdd.isEnabled = rem == null || rem > 0
        btnFinish.text = "Bitir ve Kaydet ($n sayfa)"
        btnFinish.isEnabled = n > 0
        txtHint.text = when {
            profile == Profile.EXAM && n < 2 -> "Arka yüz eksik. \"+ Sayfa ekle\" ile arka yüzü tarayın."
            n > 1 -> "Sırayı değiştirmek için sayfaya basılı tutup sürükleyin."
            else -> "Sayfa eklemek için \"+ Sayfa ekle\"ye basın."
        }
    }

    private fun confirmDiscard() {
        if (pages.isEmpty()) {
            sessionDir.deleteRecursively(); finish(); return
        }
        AlertDialog.Builder(this)
            .setTitle("Taramadan çıkılsın mı?")
            .setMessage("${pages.size} sayfa kaydedilmedi. Çıkarsanız silinecek.")
            .setPositiveButton("Sil ve çık") { _, _ -> sessionDir.deleteRecursively(); finish() }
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
        val gray = Prefs.grayscale(this)
        val a4 = Prefs.pdfA4(this)
        val snapshot = pages.toList()

        io.execute {
            try {
                val id = UUID.randomUUID().toString()
                val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date())
                val classPart = if (cls == Prefs.OTHER_CLASS) "" else "_${Prefs.folderName(cls)}"
                val base = "${profile.filePrefix}${classPart}_$stamp"

                val pdfPages = mutableListOf<MiniPdf.Page>()
                val imageUris = mutableListOf<String>()
                val suffixes = mutableListOf<String>()

                snapshot.forEachIndexed { i, file ->
                    var bmp = ImageTools.decodeOriented(file, maxSide)
                    if (gray) bmp = ImageTools.toGray(bmp)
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
                    MiniPdf.write(out, pdfPages, a4)
                }

                RecordStore.add(
                    this, ScanRecord(
                        id = id, name = base, cls = cls, profile = profile,
                        createdAt = System.currentTimeMillis(), pageCount = snapshot.size,
                        pdfUri = pdfUri.toString(), imageUris = imageUris, suffixes = suffixes
                    )
                )
                sessionDir.deleteRecursively()

                runOnUiThread {
                    savingDialog?.dismiss()
                    Toast.makeText(this, "Kaydedildi: $base.pdf", Toast.LENGTH_LONG).show()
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

    override fun onDestroy() {
        super.onDestroy()
        savingDialog?.dismiss()
        io.shutdown()
    }

    // ---- Sürükle-bırak ile sıralama ----

    private val dragHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
        ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.START or ItemTouchHelper.END, 0
    ) {
        override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
            val a = from.bindingAdapterPosition
            val b = to.bindingAdapterPosition
            Collections.swap(pages, a, b)
            adapter.notifyItemMoved(a, b)
            return true
        }

        override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) = Unit

        override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
            super.clearView(rv, vh)
            refresh() // Ön/Arka etiketlerini yeni sıraya göre güncelle
        }
    })

    private inner class PageAdapter : RecyclerView.Adapter<PageAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val img: ImageView = v.findViewById(R.id.imgPage)
            val label: TextView = v.findViewById(R.id.txtLabel)
            val del: ImageButton = v.findViewById(R.id.btnDelete)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_page, parent, false))

        override fun getItemCount() = pages.size

        override fun onBindViewHolder(h: VH, position: Int) {
            val f = pages[position]
            h.label.text = profile.pageLabel(position)
            h.img.setImageBitmap(
                runCatching { ImageTools.decodeOriented(f, 480) }.getOrNull()
                    ?: BitmapFactory.decodeResource(resources, R.drawable.ic_document_scanner)
            )
            h.del.setOnClickListener {
                val pos = h.bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                AlertDialog.Builder(this@SessionActivity)
                    .setMessage("${profile.pageLabel(pos)} silinsin mi?")
                    .setPositiveButton("Sil") { _, _ ->
                        pages.removeAt(pos).delete()
                        refresh()
                    }
                    .setNegativeButton("Vazgeç", null)
                    .show()
            }
        }
    }
}
