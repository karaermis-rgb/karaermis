package com.tanerhoca.tarayici

import android.app.Application
import com.google.android.material.color.DynamicColors

class TarayiciApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Android 12+ cihazlarda renkleri duvar kâğıdına uydurur.
        DynamicColors.applyToActivitiesIfAvailable(this)
    }
}
