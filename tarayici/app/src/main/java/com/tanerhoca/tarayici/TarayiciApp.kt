package com.tanerhoca.tarayici

import android.app.Application
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import com.google.android.material.color.DynamicColors
import org.opencv.android.OpenCVLoader

class TarayiciApp : Application() {
    companion object {
        /** Ayarlardaki tema: system / light / dark. */
        fun applyTheme(v: String) = AppCompatDelegate.setDefaultNightMode(
            when (v) {
                "light" -> AppCompatDelegate.MODE_NIGHT_NO
                "dark" -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
        )
    }

    override fun onCreate() {
        super.onCreate()
        // Android 12+ cihazlarda renkleri duvar kâğıdına uydurur.
        DynamicColors.applyToActivitiesIfAvailable(this)
        applyTheme(Prefs.theme(this))
        // Kenar bulma ve görüntü iyileştirme için OpenCV yerel kütüphanesi.
        if (!OpenCVLoader.initLocal()) Log.e("Tarayici", "OpenCV yüklenemedi")
    }
}
