package com.tanerhoca.tarayici

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager

/** Ayarlar ekranındaki değerlere tek yerden erişim. Anahtarlar res/xml/preferences.xml ile aynıdır. */
object Prefs {
    const val OTHER_CLASS = "Diğer"

    const val METHOD_SMART = "smart"
    const val METHOD_MANUAL = "manual"

    private fun p(ctx: Context): SharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)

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

    // Manuel kamera
    fun flashMode(ctx: Context) = p(ctx).getString("flash_mode", "on") ?: "on"
    fun resolution(ctx: Context) = p(ctx).getString("camera_resolution", "max") ?: "max"
    fun showGrid(ctx: Context) = p(ctx).getBoolean("show_grid", true)

    // Kayıt
    fun jpegQuality(ctx: Context) = (p(ctx).getString("jpeg_quality", "85") ?: "85").toInt()
    /** Uzun kenar sınırı (piksel); 0 = orijinal. */
    fun maxSide(ctx: Context) = (p(ctx).getString("max_side", "2480") ?: "2480").toInt()
    fun grayscale(ctx: Context) = p(ctx).getBoolean("grayscale", false)
    fun pdfA4(ctx: Context) = (p(ctx).getString("pdf_page", "a4") ?: "a4") == "a4"

    // Son seçilen yöntem
    fun lastMethod(ctx: Context) = p(ctx).getString("last_method", METHOD_SMART) ?: METHOD_SMART
    fun setLastMethod(ctx: Context, m: String) = p(ctx).edit().putString("last_method", m).apply()
}
