package com.tanerhoca.tarayici

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager

/** Ayarlar ekranındaki değerlere tek yerden erişim. Anahtarlar res/xml/preferences.xml ile aynıdır. */
object Prefs {
    const val OTHER_CLASS = "Diğer"

    /** Google'ın ML Kit tarayıcısı. */
    const val METHOD_SMART = "smart"
    /** Uygulamanın kendi kamerası: canlı kenar bulma + otomatik/elle çekim. */
    const val METHOD_CONTINUOUS = "continuous"
    /** Galeriden fotoğraf seçme. */
    const val METHOD_GALLERY = "gallery"

    fun p(ctx: Context): SharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)

    fun classes(ctx: Context): List<String> =
        (p(ctx).getString("classes", "6/B, 7/D, 8/D") ?: "")
            .split(',').map { it.trim() }.filter { it.isNotEmpty() && it != OTHER_CLASS }

    /** Klasör adı: "7/D" -> "7D", "Diğer" -> "Diger". */
    fun folderName(cls: String): String =
        if (cls == OTHER_CLASS) "Diger"
        else cls.replace(Regex("[^\\p{L}\\p{N}_-]"), "")

    // Akıllı tarama
    fun scannerMode(ctx: Context) = p(ctx).getString("scanner_mode", "full") ?: "full"
    fun galleryImport(ctx: Context) = p(ctx).getBoolean("gallery_import", true)

    // Sürekli tarama kamerası
    fun autoCapture(ctx: Context) = p(ctx).getBoolean("auto_capture", true)
    fun flashMode(ctx: Context) = p(ctx).getString("flash_mode", "on") ?: "on"
    fun resolution(ctx: Context) = p(ctx).getString("camera_resolution", "max") ?: "max"
    fun showGrid(ctx: Context) = p(ctx).getBoolean("show_grid", true)

    // Kayıt
    fun jpegQuality(ctx: Context) = (p(ctx).getString("jpeg_quality", "85") ?: "85").toInt()
    /** Uzun kenar sınırı (piksel); 0 = orijinal. */
    fun maxSide(ctx: Context) = (p(ctx).getString("max_side", "2480") ?: "2480").toInt()
    fun enhanceDefault(ctx: Context) = p(ctx).getBoolean("enhance_default", true)
    fun defaultFilter(ctx: Context) = PageFilter.of(p(ctx).getString("default_filter", "original"))
    /** PDF kâğıdı; null = görüntü oranında. */
    fun pdfPaper(ctx: Context): MiniPdf.Paper? = when (p(ctx).getString("pdf_page", "a4")) {
        "image" -> null
        "a5" -> MiniPdf.Paper.A5
        "letter" -> MiniPdf.Paper.LETTER
        else -> MiniPdf.Paper.A4
    }

    // Genel
    fun theme(ctx: Context) = p(ctx).getString("theme", "system") ?: "system"
    fun namePattern(ctx: Context) = p(ctx).getString("name_pattern", DEFAULT_PATTERN) ?: DEFAULT_PATTERN
    const val DEFAULT_PATTERN = "{tur}_{sinif}_{tarih}_{saat}"

    /** Ad şablonundaki {no} için sıradaki numara (her kayıtta 1 artar). */
    @Synchronized
    fun nextScanNo(ctx: Context): Int {
        val n = p(ctx).getInt("scan_no", 0) + 1
        p(ctx).edit().putInt("scan_no", n).apply()
        return n
    }

    // Hızlı posta
    fun quickEmail(ctx: Context) = p(ctx).getString("quick_email", "")?.trim() ?: ""
    fun quickMessage(ctx: Context) = p(ctx).getString("quick_message", "") ?: ""
    fun quickDateInSubject(ctx: Context) = p(ctx).getBoolean("quick_date", true)

    // Google Drive
    fun driveAuto(ctx: Context) = p(ctx).getBoolean("drive_auto", false)
    fun driveImages(ctx: Context) = p(ctx).getBoolean("drive_images", false)
    fun driveFolder(ctx: Context) =
        (p(ctx).getString("drive_folder", "Belge Tarayıcı") ?: "").trim().ifEmpty { "Belge Tarayıcı" }
    fun driveConnected(ctx: Context) = p(ctx).getBoolean("drive_connected", false)
    fun setDriveConnected(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("drive_connected", v).apply()
    fun cachedFolderId(ctx: Context, path: String) = p(ctx).getString("drive_fid_$path", null)
    fun setCachedFolderId(ctx: Context, path: String, id: String?) =
        p(ctx).edit().apply { if (id == null) remove("drive_fid_$path") else putString("drive_fid_$path", id) }.apply()

    // Son seçilen yöntem
    fun lastMethod(ctx: Context) = when (p(ctx).getString("last_method", METHOD_CONTINUOUS)) {
        METHOD_SMART -> METHOD_SMART
        METHOD_GALLERY -> METHOD_GALLERY
        else -> METHOD_CONTINUOUS
    }
    fun setLastMethod(ctx: Context, m: String) = p(ctx).edit().putString("last_method", m).apply()
}
