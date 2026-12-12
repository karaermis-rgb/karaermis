package com.tanerhoca.tarayici

import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.material.appbar.MaterialToolbar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.settingsContainer, SettingsFragment())
                .commit()
        }
    }

    class SettingsFragment : PreferenceFragmentCompat() {
        private val io = Executors.newSingleThreadExecutor()
        private var progress: AlertDialog? = null

        private val consent = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
            val ctx = context ?: return@registerForActivityResult
            val ok = runCatching {
                Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(res.data).accessToken != null
            }.getOrDefault(false)
            if (ok) verifyDrive() else driveFailed("İzin verilmedi ya da Google hesabı seçilmedi.")
        }

        private val backupTarget = registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/zip")
        ) { uri -> uri?.let { runBackup(it) } }

        private val restoreSource = registerForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri -> uri?.let { confirmRestore(it) } }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.preferences, rootKey)

            findPreference<ListPreference>("theme")?.setOnPreferenceChangeListener { _, v ->
                TarayiciApp.applyTheme(v as String); true
            }
            findPreference<Preference>("drive_connect")?.setOnPreferenceClickListener { connectDrive(); true }
            findPreference<SwitchPreferenceCompat>("drive_auto")?.setOnPreferenceChangeListener { _, v ->
                if (v == true && !Prefs.driveConnected(requireContext())) {
                    Toast.makeText(requireContext(), "Önce \"Drive hesabını bağla\"ya basın.", Toast.LENGTH_LONG).show()
                    false
                } else true
            }
            findPreference<Preference>("backup_save")?.setOnPreferenceClickListener {
                val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                backupTarget.launch("BelgeTarayici_Yedek_$day.zip"); true
            }
            findPreference<Preference>("backup_restore")?.setOnPreferenceClickListener {
                restoreSource.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed"))
                true
            }
            updateDriveSummary()
        }

        override fun onDestroy() {
            super.onDestroy()
            progress?.dismiss()
            io.shutdown()
        }

        // ---------- Google Drive ----------

        private fun updateDriveSummary() {
            findPreference<Preference>("drive_connect")?.summary =
                if (Prefs.driveConnected(requireContext())) "Bağlı ✓  (yeniden denemek için basın)" else "Bağlı değil"
        }

        private fun connectDrive() {
            val act = requireActivity()
            Identity.getAuthorizationClient(act).authorize(DriveSync.request())
                .addOnSuccessListener { r ->
                    val pi = r.pendingIntent
                    if (r.hasResolution() && pi != null) consent.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                    else verifyDrive()
                }
                .addOnFailureListener { e -> driveFailed(e.localizedMessage ?: e.toString()) }
        }

        /** İzin alındı; Drive'da klasörü oluşturarak gerçekten çalıştığını doğrula. */
        private fun verifyDrive() {
            val ctx = requireContext().applicationContext
            progress = AlertDialog.Builder(requireContext()).setMessage("Drive deneniyor…").setCancelable(false).show()
            io.execute {
                val r = runCatching { DriveSync.test(ctx) }
                activity?.runOnUiThread {
                    progress?.dismiss()
                    if (r.isSuccess) {
                        Prefs.setDriveConnected(ctx, true)
                        updateDriveSummary()
                        Toast.makeText(ctx, "Drive bağlandı. \"${Prefs.driveFolder(ctx)}\" klasörü hazır.", Toast.LENGTH_LONG).show()
                    } else driveFailed(r.exceptionOrNull()?.localizedMessage ?: "Bilinmeyen hata")
                }
            }
        }

        private fun driveFailed(msg: String) {
            val ctx = context ?: return
            Prefs.setDriveConnected(ctx, false)
            findPreference<SwitchPreferenceCompat>("drive_auto")?.isChecked = false
            updateDriveSummary()
            AlertDialog.Builder(ctx)
                .setTitle("Drive bağlanamadı")
                .setMessage(
                    "$msg\n\nDrive bağlantısı için Google Cloud'da bu uygulamaya ait bir Android OAuth " +
                        "istemcisi olmalı (paket adı com.tanerhoca.tarayici ve SHA-1 parmak izi) ve Google Drive API " +
                        "açık olmalı. Kurulum adımları sohbette anlatıldı."
                )
                .setPositiveButton("Tamam", null)
                .show()
        }

        // ---------- Yedek ----------

        private fun runBackup(uri: Uri) {
            val ctx = requireContext().applicationContext
            progress = AlertDialog.Builder(requireContext())
                .setMessage("Yedek hazırlanıyor… Çok tarama varsa birkaç dakika sürebilir.")
                .setCancelable(false).show()
            io.execute {
                val r = runCatching { Backup.write(ctx, uri) }
                activity?.runOnUiThread {
                    progress?.dismiss()
                    val res = r.getOrNull()
                    AlertDialog.Builder(requireContext())
                        .setTitle(if (res != null) "Yedek kaydedildi" else "Yedek alınamadı")
                        .setMessage(
                            if (res != null) "${res.records} tarama, ${res.files} dosya yedeklendi." +
                                (if (res.missing > 0) "\n${res.missing} dosya telefonda bulunamadığı için atlandı." else "")
                            else r.exceptionOrNull()?.localizedMessage ?: "Bilinmeyen hata"
                        )
                        .setPositiveButton("Tamam", null).show()
                }
            }
        }

        private fun confirmRestore(uri: Uri) {
            AlertDialog.Builder(requireContext())
                .setTitle("Yedek geri yüklensin mi?")
                .setMessage("Telefonda olmayan taramalar geri gelir; ayarlar yedektekiyle değişir. Var olan taramalar silinmez.")
                .setPositiveButton("Geri yükle") { _, _ -> runRestore(uri) }
                .setNegativeButton("Vazgeç", null).show()
        }

        private fun runRestore(uri: Uri) {
            val ctx = requireContext().applicationContext
            progress = AlertDialog.Builder(requireContext()).setMessage("Geri yükleniyor…").setCancelable(false).show()
            io.execute {
                val r = runCatching { Backup.restore(ctx, uri) }
                activity?.runOnUiThread {
                    progress?.dismiss()
                    val res = r.getOrNull()
                    AlertDialog.Builder(requireContext())
                        .setTitle(if (res != null) "Geri yüklendi" else "Geri yüklenemedi")
                        .setMessage(
                            if (res != null) "${res.records} tarama, ${res.files} dosya geri yüklendi." +
                                (if (res.skipped > 0) "\n${res.skipped} tarama zaten telefonda olduğu için atlandı." else "")
                            else r.exceptionOrNull()?.localizedMessage ?: "Bilinmeyen hata"
                        )
                        .setPositiveButton("Tamam") { _, _ ->
                            TarayiciApp.applyTheme(Prefs.theme(ctx)); activity?.recreate()
                        }
                        .show()
                }
            }
        }
    }
}
