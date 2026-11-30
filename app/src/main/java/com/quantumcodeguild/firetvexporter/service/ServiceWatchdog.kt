package com.quantumcodeguild.firetvexporter.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import com.quantumcodeguild.firetvexporter.config.Defaults
import com.quantumcodeguild.firetvexporter.util.AppLog

object ServiceWatchdog {
    private const val WATCHDOG_JOB_ID = 9101
    private const val RESTART_ALARM_REQUEST_CODE = 9102
    private const val PREF_EXPLICIT_STOP = "service_explicit_stop"
    private const val JOB_INTERVAL_MS = 15 * 60 * 1000L

    fun isExplicitlyStopped(context: Context): Boolean {
        return try {
            val prefs = context.getSharedPreferences(Defaults.PREFS_NAME, Context.MODE_PRIVATE)
            prefs.getBoolean(PREF_EXPLICIT_STOP, false)
        } catch (_: Throwable) {
            false
        }
    }

    fun setExplicitlyStopped(context: Context, stopped: Boolean) {
        try {
            val prefs = context.getSharedPreferences(Defaults.PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putBoolean(PREF_EXPLICIT_STOP, stopped).apply()
        } catch (_: Throwable) {
        }
    }

    fun scheduleRestartAlarm(context: Context, delayMs: Long = 3_000L) {
        if (isExplicitlyStopped(context)) return
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(context, RestartReceiver::class.java).apply {
                action = RestartReceiver.ACTION_WATCHDOG_RESTART
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val pending = PendingIntent.getBroadcast(context, RESTART_ALARM_REQUEST_CODE, intent, flags)
            val triggerAt = SystemClock.elapsedRealtime() + delayMs

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
            } else {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
            }
            AppLog.i("ServiceWatchdog scheduled restart alarm in ${delayMs}ms")
        } catch (t: Throwable) {
            AppLog.w("ServiceWatchdog failed scheduling restart alarm: ${t.message}")
        }
    }

    fun cancelRestartAlarm(context: Context) {
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(context, RestartReceiver::class.java).apply {
                action = RestartReceiver.ACTION_WATCHDOG_RESTART
            }
            val flags = PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            val pending = PendingIntent.getBroadcast(context, RESTART_ALARM_REQUEST_CODE, intent, flags)
            if (pending != null) {
                am.cancel(pending)
                pending.cancel()
            }
        } catch (_: Throwable) {
        }
    }

    fun ensurePeriodicJob(context: Context) {
        if (isExplicitlyStopped(context)) return
        try {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            val alreadyScheduled = scheduler.allPendingJobs.any { it.id == WATCHDOG_JOB_ID }
            if (alreadyScheduled) return

            val component = ComponentName(context, WatchdogJobService::class.java)
            val jobInfo = JobInfo.Builder(WATCHDOG_JOB_ID, component)
                .setPeriodic(JOB_INTERVAL_MS)
                .setPersisted(true)
                .build()
            val result = scheduler.schedule(jobInfo)
            if (result == JobScheduler.RESULT_SUCCESS) {
                AppLog.i("ServiceWatchdog scheduled persistent periodic job")
            } else {
                AppLog.w("ServiceWatchdog failed to schedule periodic job: result=$result")
            }
        } catch (t: Throwable) {
            AppLog.w("ServiceWatchdog JobScheduler error: ${t.message}")
        }
    }

    fun cancelPeriodicJob(context: Context) {
        try {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            scheduler.cancel(WATCHDOG_JOB_ID)
        } catch (_: Throwable) {
        }
    }
}
