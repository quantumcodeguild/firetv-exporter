package com.quantumcodeguild.firetvexporter

import android.app.Application
import com.quantumcodeguild.firetvexporter.service.ServiceWatchdog
import com.quantumcodeguild.firetvexporter.util.AppLog

class FireTvExporterApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLog.i("FireTvExporterApp headless init v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        ServiceWatchdog.ensurePeriodicJob(this)
    }
}
