package com.quantumcodeguild.firetvexporter.service

import android.app.job.JobParameters
import android.app.job.JobService
import android.content.Intent
import androidx.core.content.ContextCompat
import com.quantumcodeguild.firetvexporter.util.AppLog

class WatchdogJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        if (!ServiceWatchdog.isExplicitlyStopped(this) && !ExporterState.snapshot.isRunning) {
            AppLog.i("WatchdogJobService detected ExporterService not running; restarting")
            val intent = Intent(this, ExporterService::class.java).apply {
                action = ExporterService.ACTION_START
            }
            try {
                ContextCompat.startForegroundService(this, intent)
            } catch (t: Throwable) {
                AppLog.w("WatchdogJobService failed starting service: ${t.message}")
                ServiceWatchdog.scheduleRestartAlarm(applicationContext, 3_000L)
            }
        }
        jobFinished(params, false)
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}
