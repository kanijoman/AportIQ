package com.aportiq.app

import android.app.Application
import androidx.work.WorkManager

class AportIqApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val workManager = WorkManager.getInstance(this)
        EcbFxWorkScheduler(workManager).schedule()
        EodhdMarketPriceWorkScheduler(workManager).schedule()
        PortfolioRiskSnapshotWorkScheduler(workManager).schedule()
    }
}
