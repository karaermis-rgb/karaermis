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
    fun pdfA4(ctx: Context) = (p(ctx).getString("pdf_page", "a4") ?: "a4") == "a4"

    // Son seçilen yöntem
    fun lastMethod(ctx: Context) =
        if (p(ctx).getString("last_method", METHOD_CONTINUOUS) == METHOD_SMART) METHOD_SMART else METHOD_CONTINUOUS
    fun setLastMethod(ctx: Context, m: String) = p(ctx).edit().putString("last_method", m).apply()
}
