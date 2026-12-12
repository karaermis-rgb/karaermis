package com.tanerhoca.tarayici

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import android.provider.MediaStore
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    companion object {
        private const val FILTER_ALL = "Tümü"
        private const val DRIVE_PACKAGE = "com.google.android.apps.docs"
    }

    private var all: List<ScanRecord> = emptyList()
    private var shown: List<ScanRecord> = emptyList()
    private var filterClass = FILTER_ALL
    private var query = ""

    private lateinit var adapter: RecordAdapter
    private lateinit var chipGroup: ChipGroup
    private lateinit var txtEmpty: TextView
    private val io = Executors.newSingleThreadExecutor()

    /** Android 11+ için: uygulamanın artık sahibi olmadığı dosyaları silmeden önce kullanıcıdan izin. */
    private var pendingDeleteId: String? = null
    private val deleteRequest = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val id = pendingDeleteId ?: return@registerForActivityResult
        pendingDeleteId = null
        if (result.resultCode == RESULT_OK) {
            RecordStore.remove(this, id); reload()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        findViewById<MaterialToolbar>(R.id.toolbar).setOnMenuItemClickListener {
            if (it.itemId == R.id.action_settings) {
                startActivity(Intent(this, SettingsActivity::class.java)); true
            } else false
        }

        txtEmpty = findViewById(R.id.txtEmpty)
        chipGroup = findViewById(R.id.chipsFilter)
        chipGroup.setOnCheckedStateChangeListener { group, ids ->
            filterClass = ids.firstOrNull()?.let { group.findViewById<Chip>(it)?.text?.toString() } ?: FILTER_ALL
            applyFilter()
        }

        findViewById<EditText>(R.id.editSearch).addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString()?.trim() ?: ""; applyFilter()
            }
        })

        val list = findViewById<RecyclerView>(R.id.recordList)
        list.layoutManager = LinearLayoutManager(this)
        adapter = RecordAdapter()
        list.adapter = adapter

        val fab = findViewById<ExtendedFloatingActionButton>(R.id.fabScan)
        fab.setOnClickListener { showNewScanSheet() }
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (dy > 8) fab.shrink() else if (dy < -8) fab.extend()
            }
        })
    }

    override fun onResume() {
        super.onResume()
        DriveSync.listener = { reload() }
        buildChips()
        reload()
    }

    override fun onPause() {
        super.onPause()
        DriveSync.listener = null
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdown()
    }

    // ---------- Liste ve süzme ----------

    private fun reload() {
        all = RecordStore.load(this)
        applyFilter()
    }

    private fun buildChips() {
        val classes = listOf(FILTER_ALL) + Prefs.classes(this) + Prefs.OTHER_CLASS
        // Çipler silinirken seçim dinleyicisi süzgeci sıfırlar; önceki seçimi önce sakla.
        val selected = if (filterClass in classes) filterClass else FILTER_ALL
        chipGroup.removeAllViews()
        classes.forEach { c ->
            val chip = layoutInflater.inflate(R.layout.chip_filter, chipGroup, false) as Chip
            chip.id = View.generateViewId()
            chip.text = c
            chipGroup.addView(chip)
            if (c == selected) chip.isChecked = true
        }
        filterClass = selected
    }

    private fun applyFilter() {
        val q = query.lowercase(Locale("tr"))
        shown = all.filter { r ->
            (filterClass == FILTER_ALL || r.cls == filterClass) &&
                (q.isEmpty() || r.name.lowercase(Locale("tr")).contains(q) || r.cls.lowercase(Locale("tr")).contains(q))
        }
        adapter.notifyDataSetChanged()
        txtEmpty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        txtEmpty.text = when {
            all.isEmpty() -> "Henüz tarama yok.\nAşağıdaki \"Tara\" düğmesine basın."
            else -> "Bu aramaya uyan tarama yok."
        }
    }

    // ---------- Yeni tarama paneli ----------

    private fun showNewScanSheet() {
        val dialog = BottomSheetDialog(this)
        val v = layoutInflater.inflate(R.layout.sheet_new_scan, null)
        dialog.setContentView(v)

        val toggle = v.findViewById<MaterialButtonToggleGroup>(R.id.toggleMethod)
        toggle.check(
            when (Prefs.lastMethod(this)) {
                Prefs.METHOD_SMART -> R.id.btnSmart
                Prefs.METHOD_GALLERY -> R.id.btnGallery
                else -> R.id.btnContinuous
            }
        )
        val txtMethodHint = v.findViewById<TextView>(R.id.txtMethodHint)
        fun updateHint(id: Int) {
            txtMethodHint.text = when (id) {
                R.id.btnContinuous -> "Sürekli Tarama: kamera açık kalır; sayfaları çevirdikçe otomatik çeker. Flaş, netleme ve pozlama sizde."
                R.id.btnGallery -> "Galeri: telefondaki fotoğrafları seçin; kâğıt kenarları bulunursa kırpılır."
                else -> "Google Tarayıcı: Google'ın tarayıcısı. Her taramadan sonra düzenleme ekranına geçer."
            }
        }
        updateHint(toggle.checkedButtonId)
        toggle.addOnButtonCheckedListener { _, id, checked -> if (checked) updateHint(id) }

        val classChips = v.findViewById<ChipGroup>(R.id.chipsClass)
        val classes = Prefs.classes(this) + Prefs.OTHER_CLASS
        val defaultClass = if (filterClass in classes) filterClass else Prefs.OTHER_CLASS
        classes.forEach { c ->
            val chip = layoutInflater.inflate(R.layout.chip_filter, classChips, false) as Chip
            chip.id = View.generateViewId()
            chip.text = c
            classChips.addView(chip)
            if (c == defaultClass) chip.isChecked = true
        }
        val txtError = v.findViewById<TextView>(R.id.txtClassError)

        fun start(profile: Profile) {
            val cls = classChips.checkedChipId.takeIf { it != View.NO_ID }
                ?.let { classChips.findViewById<Chip>(it).text.toString() } ?: Prefs.OTHER_CLASS
            if (profile.requiresClass && cls == Prefs.OTHER_CLASS) {
                txtError.visibility = View.VISIBLE
                return
            }
            val method = when (toggle.checkedButtonId) {
                R.id.btnSmart -> Prefs.METHOD_SMART
                R.id.btnGallery -> Prefs.METHOD_GALLERY
                else -> Prefs.METHOD_CONTINUOUS
            }
            Prefs.setLastMethod(this, method)
            dialog.dismiss()
            startActivity(SessionActivity.intent(this, profile, cls, method))
        }

        v.findViewById<View>(R.id.btnExam).setOnClickListener { start(Profile.EXAM) }
        v.findViewById<View>(R.id.btnSingle).setOnClickListener { start(Profile.SINGLE) }
        v.findViewById<View>(R.id.btnMulti).setOnClickListener { start(Profile.MULTI) }
        v.findViewById<View>(R.id.btnBook).setOnClickListener { start(Profile.BOOK) }

        dialog.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
    }

    // ---------- Belge işlemleri ----------

    private fun allUris(r: ScanRecord): ArrayList<Uri> =
        ArrayList(listOfNotNull(r.pdfUri) .plus(r.imageUris).map { Uri.parse(it) })

    private fun openPdf(r: ScanRecord) {
        val pdf = r.pdfUri?.let { Uri.parse(it) }
        if (pdf == null || !MediaSaver.exists(this, pdf)) {
            Toast.makeText(this, "PDF bulunamadı. Telefondan silinmiş olabilir.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(pdf, "application/pdf")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "PDF açacak uygulama bulunamadı.", Toast.LENGTH_LONG).show()
        }
    }

    private fun shareIntent(r: ScanRecord) = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
        type = "*/*"
        putParcelableArrayListExtra(Intent.EXTRA_STREAM, allUris(r))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    private fun share(r: ScanRecord) = startActivity(Intent.createChooser(shareIntent(r), "Paylaş"))

    private fun sendToDrive(r: ScanRecord) {
        // Drive bağlıysa doğrudan yükle; değilse Drive uygulamasının "Kaydet" ekranını aç.
        if (Prefs.driveConnected(this)) {
            Toast.makeText(this, "Drive'a yükleniyor…", Toast.LENGTH_SHORT).show()
            DriveSync.enqueue(this, r.id)
            return
        }
        try {
            startActivity(shareIntent(r).setPackage(DRIVE_PACKAGE))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Google Drive uygulaması yüklü değil.", Toast.LENGTH_LONG).show()
        }
    }

    private fun quickMail(r: ScanRecord) {
        val to = Prefs.quickEmail(this)
        if (to.isEmpty()) {
            Toast.makeText(this, "Önce Ayarlar → Hızlı posta'dan e-posta adresini yazın.", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, SettingsActivity::class.java))
            return
        }
        val pdf = r.pdfUri?.let { Uri.parse(it) }
        if (pdf == null || !MediaSaver.exists(this, pdf)) {
            Toast.makeText(this, "PDF bulunamadı.", Toast.LENGTH_LONG).show(); return
        }
        val subject = if (Prefs.quickDateInSubject(this))
            "${r.name} - ${SimpleDateFormat("d.MM.yyyy", Locale("tr")).format(Date(r.createdAt))}" else r.name
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, Prefs.quickMessage(this@MainActivity))
            putExtra(Intent.EXTRA_STREAM, pdf)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "E-posta uygulaması seçin"))
    }

    private fun rename(r: ScanRecord) {
        val input = EditText(this).apply {
            setText(r.name); setSelection(r.name.length); textSize = 18f
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = android.widget.FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(input) }

        AlertDialog.Builder(this)
            .setTitle("Yeniden adlandır")
            .setView(box)
            .setPositiveButton("Kaydet") { _, _ ->
                val name = input.text.toString().trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")
                if (name.isEmpty() || name == r.name) return@setPositiveButton
                io.execute {
                    var ok = r.pdfUri?.let { MediaSaver.rename(this, Uri.parse(it), "$name.pdf") } ?: true
                    r.imageUris.forEachIndexed { i, u ->
                        val suffix = r.suffixes.getOrElse(i) { "s%02d".format(i + 1) }
                        ok = MediaSaver.rename(this, Uri.parse(u), "${name}_$suffix.jpg") && ok
                    }
                    r.name = name
                    RecordStore.update(this, r)
                    runOnUiThread {
                        if (!ok) Toast.makeText(this, "Bazı dosyaların adı değiştirilemedi.", Toast.LENGTH_LONG).show()
                        reload()
                    }
                }
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun changeClass(r: ScanRecord) {
        val classes = (Prefs.classes(this) + Prefs.OTHER_CLASS).toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Sınıfını değiştir")
            .setSingleChoiceItems(classes, classes.indexOf(r.cls)) { d, which ->
                d.dismiss()
                val cls = classes[which]
                if (cls == r.cls) return@setSingleChoiceItems
                io.execute {
                    var ok = r.pdfUri?.let { MediaSaver.move(this, Uri.parse(it), MediaSaver.pdfPath(cls)) } ?: true
                    r.imageUris.forEach { ok = MediaSaver.move(this, Uri.parse(it), MediaSaver.imagePath(cls)) && ok }
                    r.cls = cls
                    RecordStore.update(this, r)
                    runOnUiThread {
                        if (!ok) Toast.makeText(this, "Bazı dosyalar taşınamadı.", Toast.LENGTH_LONG).show()
                        reload()
                    }
                }
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun delete(r: ScanRecord) {
        AlertDialog.Builder(this)
            .setTitle("Silinsin mi?")
            .setMessage("\"${r.name}\" PDF'i ve ${r.imageUris.size} resmi telefondan silinecek.")
            .setPositiveButton("Sil") { _, _ ->
                io.execute {
                    val failed = MediaSaver.delete(this, allUris(r))
                    runOnUiThread {
                        if (failed.isEmpty()) {
                            RecordStore.remove(this, r.id); reload()
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            pendingDeleteId = r.id
                            val pi = MediaStore.createDeleteRequest(contentResolver, failed)
                            deleteRequest.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                        } else {
                            RecordStore.remove(this, r.id); reload()
                            Toast.makeText(
                                this, "Bazı dosyalar silinemedi; Dosyalar uygulamasından silebilirsiniz.",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun showActions(anchor: View, r: ScanRecord) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, "PDF'i aç")
            menu.add(0, 2, 1, "Yeniden adlandır")
            menu.add(0, 3, 2, "Paylaş")
            menu.add(0, 4, 3, if (Prefs.driveConnected(this@MainActivity)) "Drive'a yükle" else "Drive'a gönder")
            menu.add(0, 7, 4, "Hızlı posta")
            menu.add(0, 5, 5, "Sınıfını değiştir")
            menu.add(0, 6, 6, "Sil")
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> openPdf(r)
                    2 -> rename(r)
                    3 -> share(r)
                    4 -> sendToDrive(r)
                    5 -> changeClass(r)
                    6 -> delete(r)
                    7 -> quickMail(r)
                }
                true
            }
        }.show()
    }

    // ---------- Liste bağdaştırıcısı ----------

    private inner class RecordAdapter : RecyclerView.Adapter<RecordAdapter.VH>() {
        private val dateFmt = SimpleDateFormat("d MMM yyyy, HH:mm", Locale("tr"))

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val thumb: ImageView = v.findViewById(R.id.imgThumb)
            val title: TextView = v.findViewById(R.id.txtTitle)
            val subtitle: TextView = v.findViewById(R.id.txtSubtitle)
            val more: ImageButton = v.findViewById(R.id.btnMore)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_record, parent, false))

        override fun getItemCount() = shown.size

        override fun onBindViewHolder(h: VH, position: Int) {
            val r = shown[position]
            h.title.text = r.name
            val pages = if (r.profile == Profile.EXAM && r.pageCount == 2) "Ön + Arka" else "${r.pageCount} sayfa"
            val drive = when {
                r.driveDone -> "  ·  Drive ✓"
                r.driveError != null -> "  ·  Drive ✗"
                else -> ""
            }
            h.subtitle.text = "${r.cls}  ·  $pages  ·  ${dateFmt.format(Date(r.createdAt))}$drive"
            val tf = RecordStore.thumbFile(this@MainActivity, r.id)
            if (tf.exists()) h.thumb.setImageBitmap(BitmapFactory.decodeFile(tf.path))
            else h.thumb.setImageResource(R.drawable.ic_document_scanner)
            h.itemView.setOnClickListener { openPdf(r) }
            h.more.setOnClickListener { showActions(it, r) }
        }
    }
}
