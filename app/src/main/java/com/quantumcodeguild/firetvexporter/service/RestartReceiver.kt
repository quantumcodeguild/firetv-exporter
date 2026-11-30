package com.quantumcodeguild.firetvexporter.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.quantumcodeguild.firetvexporter.util.AppLog

class RestartReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_WATCHDOG_RESTART = "com.quantumcodeguild.firetvexporter.action.WATCHDOG_RESTART"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_WATCHDOG_RESTART) return
        if (ServiceWatchdog.isExplicitlyStopped(context)) {
            AppLog.i("RestartReceiver: service was explicitly stopped, skipping restart")
            return
        }
        AppLog.i("RestartReceiver: auto-restarting ExporterService")
        val serviceIntent = Intent(context, ExporterService::class.java).apply {
            action = ExporterService.ACTION_START
        }
        try {
            ContextCompat.startForegroundService(context, serviceIntent)
        } catch (t: Throwable) {
            AppLog.w("RestartReceiver failed to start ExporterService: ${t.message}")
        }
    }
}
