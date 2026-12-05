package com.aportiq.app

import android.app.Application
import androidx.work.WorkManager

class AportIqApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        EcbFxWorkScheduler(WorkManager.getInstance(this)).schedule()
    }
}
