package com.quantumcodeguild.firetvexporter.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.quantumcodeguild.firetvexporter.config.ExporterConfig
import com.quantumcodeguild.firetvexporter.util.AppLog

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val supportedActions = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON"
        )
        if (action !in supportedActions) return

        val config = ExporterConfig.load(context)
        if (!config.startOnBoot) {
            AppLog.i("BootReceiver: startOnBoot=false, skipping auto-start for $action")
            return
        }

        ServiceWatchdog.setExplicitlyStopped(context, false)
        ServiceWatchdog.ensurePeriodicJob(context)

        AppLog.i("BootReceiver: starting headless ExporterService on $action")
        val serviceIntent = Intent(context, ExporterService::class.java).apply {
            this.action = ExporterService.ACTION_START
        }
        try {
            ContextCompat.startForegroundService(context, serviceIntent)
        } catch (t: Throwable) {
            AppLog.e("BootReceiver failed starting ExporterService directly, scheduling alarm fallback: ${t.message}", t)
            ServiceWatchdog.scheduleRestartAlarm(context, 3_000L)
        }
    }
}
