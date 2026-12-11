package com.tanerhoca.tarayici

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Bir tarama profili: tarayıcının hangi kurallarla çalışacağını belirler. */
data class ScanProfile(
    val title: String,
    val filePrefix: String,
    val pageLimit: Int,
    val allowGallery: Boolean,
    /** Sayfa resimlerinin ad ekleri; boşsa "sayfa1", "sayfa2"... kullanılır. */
    val pageNames: List<String> = emptyList(),
    /** Bu sayıda sayfa beklenir; daha az taranırsa uyarı verilir. 0 = kontrol yok. */
    val expectedPages: Int = 0
)

class MainActivity : AppCompatActivity() {

    private val profiles = mapOf(
        R.id.btnExam to ScanProfile(
            title = "Sınav Kâğıdı (Ön + Arka)",
            filePrefix = "Sinav",
            pageLimit = 2,
            allowGallery = false,
            pageNames = listOf("on", "arka"),
            expectedPages = 2
        ),
        R.id.btnSingle to ScanProfile(
            title = "Tek Sayfa Belge",
            filePrefix = "Belge",
            pageLimit = 1,
            allowGallery = true
        ),
        R.id.btnMulti to ScanProfile(
            title = "Çok Sayfalı Belge",
            filePrefix = "Cok_Sayfa",
            pageLimit = 30,
            allowGallery = true
        )
    )

    private val io = Executors.newSingleThreadExecutor()
    private lateinit var scannerLauncher: ActivityResultLauncher<IntentSenderRequest>
    private var activeProfile: ScanProfile? = null

    private var savedPdf: Uri? = null
    private var savedImages: List<Uri> = emptyList()

    private lateinit var txtStatus: TextView
    private lateinit var resultPanel: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        txtStatus = findViewById(R.id.txtStatus)
        resultPanel = findViewById(R.id.resultPanel)

        scannerLauncher = registerForActivityResult(
            ActivityResultContracts.StartIntentSenderForResult()
        ) { result ->
            if (result.resultCode == RESULT_OK) {
                val scan = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
                val profile = activeProfile
                if (scan != null && profile != null) handleScan(scan, profile)
            } else {
                txtStatus.text = "Tarama iptal edildi."
            }
        }

        profiles.forEach { (id, profile) ->
            findViewById<Button>(id).setOnClickListener { startScan(profile) }
        }

        findViewById<Button>(R.id.btnOpenPdf).setOnClickListener { openPdf() }
        findViewById<Button>(R.id.btnShare).setOnClickListener { shareFiles(drive = false) }
        findViewById<Button>(R.id.btnDrive).setOnClickListener { shareFiles(drive = true) }
    }

    private fun startScan(profile: ScanProfile) {
        activeProfile = profile
        val options = GmsDocumentScannerOptions.Builder()
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .setGalleryImportAllowed(profile.allowGallery)
            .setPageLimit(profile.pageLimit)
            .setResultFormats(
                GmsDocumentScannerOptions.RESULT_FORMAT_PDF,
                GmsDocumentScannerOptions.RESULT_FORMAT_JPEG
            )
            .build()

        GmsDocumentScanning.getClient(options)
            .getStartScanIntent(this)
            .addOnSuccessListener { sender ->
                scannerLauncher.launch(IntentSenderRequest.Builder(sender).build())
            }
            .addOnFailureListener { e ->
                txtStatus.text = "Tarayıcı açılamadı: ${e.localizedMessage}\n" +
                    "Google Play Hizmetleri'nin güncel olduğundan emin olun."
            }
    }

    private fun handleScan(scan: GmsDocumentScanningResult, profile: ScanProfile) {
        txtStatus.text = "Kaydediliyor..."
        resultPanel.visibility = View.GONE

        io.execute {
            try {
                val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
                val base = "${profile.filePrefix}_$stamp"

                val pdf = scan.pdf?.uri?.let { src ->
                    saveToMediaStore(src, "$base.pdf", "application/pdf", isImage = false)
                }

                val pages = scan.pages.orEmpty()
                val images = pages.mapIndexed { i, page ->
                    val suffix = profile.pageNames.getOrNull(i) ?: "sayfa${i + 1}"
                    saveToMediaStore(page.imageUri, "${base}_$suffix.jpg", "image/jpeg", isImage = true)
                }

                runOnUiThread {
                    savedPdf = pdf
                    savedImages = images
                    showResult(profile, base, pages.size)
                }
            } catch (e: Exception) {
                runOnUiThread { txtStatus.text = "Kaydetme hatası: ${e.localizedMessage}" }
            }
        }
    }

    private fun saveToMediaStore(src: Uri, name: String, mime: String, isImage: Boolean): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                if (isImage) "${Environment.DIRECTORY_PICTURES}/Tarayici"
                else "${Environment.DIRECTORY_DOWNLOADS}/Tarayici"
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = if (isImage)
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

        val resolver = contentResolver
        val dest = resolver.insert(collection, values)
            ?: throw IllegalStateException("$name oluşturulamadı")

        resolver.openInputStream(src).use { input ->
            resolver.openOutputStream(dest).use { output ->
                requireNotNull(input) { "Taranan dosya okunamadı" }
                requireNotNull(output) { "$name yazılamadı" }
                input.copyTo(output)
            }
        }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(dest, values, null, null)
        return dest
    }

    private fun showResult(profile: ScanProfile, base: String, pageCount: Int) {
        val sb = StringBuilder()
        sb.append("✔ ${profile.title}\n\n")
        sb.append("PDF (tek dosya, $pageCount sayfa):\n  İndirilenler/Tarayici/$base.pdf\n\n")
        sb.append("Resimler ($pageCount adet):\n  Resimler/Tarayici/${base}_*.jpg")
        txtStatus.text = sb.toString()
        resultPanel.visibility = View.VISIBLE

        if (profile.expectedPages > 0 && pageCount < profile.expectedPages) {
            AlertDialog.Builder(this)
                .setTitle("Eksik sayfa")
                .setMessage(
                    "Bu profil ${profile.expectedPages} sayfa (ön + arka) bekliyor, " +
                        "ancak $pageCount sayfa tarandı. Dosyalar yine de kaydedildi."
                )
                .setPositiveButton("Tamam", null)
                .show()
        }
    }

    private fun openPdf() {
        val pdf = savedPdf ?: return
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(pdf, "application/pdf")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "PDF açacak uygulama bulunamadı.", Toast.LENGTH_LONG).show()
        }
    }

    private fun shareFiles(drive: Boolean) {
        val uris = ArrayList<Uri>()
        savedPdf?.let { uris.add(it) }
        uris.addAll(savedImages)
        if (uris.isEmpty()) return

        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        if (drive) {
            intent.setPackage(DRIVE_PACKAGE)
            try {
                startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(this, "Google Drive uygulaması yüklü değil.", Toast.LENGTH_LONG).show()
            }
        } else {
            startActivity(Intent.createChooser(intent, "Paylaş"))
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdown()
    }

    companion object {
        private const val DRIVE_PACKAGE = "com.google.android.apps.docs"
    }
}
