package com.tanerhoca.tarayici

import android.app.Application
import android.util.Log
import com.google.android.material.color.DynamicColors
import org.opencv.android.OpenCVLoader

class TarayiciApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Android 12+ cihazlarda renkleri duvar kâğıdına uydurur.
        DynamicColors.applyToActivitiesIfAvailable(this)
        // Kenar bulma ve görüntü iyileştirme için OpenCV yerel kütüphanesi.
        if (!OpenCVLoader.initLocal()) Log.e("Tarayici", "OpenCV yüklenemedi")
    }
}
