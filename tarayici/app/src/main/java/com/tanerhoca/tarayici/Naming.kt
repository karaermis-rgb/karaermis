package com.tanerhoca.tarayici

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Yeni tarama adı, Ayarlar'daki şablondan üretilir.
 * Yer tutucular: {tur} (Sinav, Belge…), {sinif} (7D), {tarih} (2026-12-12), {saat} (16-35), {no} (001).
 */
object Naming {
    fun build(ctx: Context, profile: Profile, cls: String, time: Date = Date()): String {
        val pattern = Prefs.namePattern(ctx)
        val classPart = if (cls == Prefs.OTHER_CLASS) "" else Prefs.folderName(cls)
        var s = pattern
            .replace("{tur}", profile.filePrefix)
            .replace("{sinif}", classPart)
            .replace("{tarih}", SimpleDateFormat("yyyy-MM-dd", Locale.US).format(time))
            .replace("{saat}", SimpleDateFormat("HH-mm", Locale.US).format(time))
        if (s.contains("{no}")) s = s.replace("{no}", "%03d".format(Prefs.nextScanNo(ctx)))
        // Sınıf boşsa kalan çift alt çizgileri temizle; dosya adında geçersiz karakter bırakma.
        s = s.replace(Regex("[\\\\/:*?\"<>|]"), "_").replace(Regex("_{2,}"), "_").trim('_', ' ')
        return s.ifEmpty { "Tarama" }
    }
}
