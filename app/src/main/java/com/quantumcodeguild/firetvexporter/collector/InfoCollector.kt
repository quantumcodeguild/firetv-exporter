package com.quantumcodeguild.firetvexporter.collector

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import com.quantumcodeguild.firetvexporter.BuildConfig
import com.quantumcodeguild.firetvexporter.exposition.MetricFamily
import com.quantumcodeguild.firetvexporter.util.AppLog
import com.quantumcodeguild.firetvexporter.util.ProcReader

class InfoCollector : Collector {
    override fun name(): String = "info"

    override fun collect(ctx: CollectorContext): List<MetricFamily> {
        val families = mutableListOf<MetricFamily>()
        val nowMs = System.currentTimeMillis()

        // 1. firetv_info{...}
        val kernelVersion = readKernelVersion()
        val serialHash = readSerialHash(ctx.appContext)
        val abi = Build.SUPPORTED_ABIS?.firstOrNull() ?: "unknown"

        val infoLabels = linkedMapOf(
            "model" to (Build.MODEL ?: "unknown"),
            "product" to (Build.PRODUCT ?: "unknown"),
            "device" to (Build.DEVICE ?: "unknown"),
            "board" to (Build.BOARD ?: "unknown"),
            "brand" to (Build.BRAND ?: "unknown"),
            "manufacturer" to (Build.MANUFACTURER ?: "unknown"),
            "android_version" to (Build.VERSION.RELEASE ?: "unknown"),
            "sdk_int" to Build.VERSION.SDK_INT.toString(),
            "build_id" to (Build.ID ?: "unknown"),
            "fingerprint" to (Build.FINGERPRINT ?: "unknown"),
            "abi" to abi,
            "kernel_version" to kernelVersion,
            "serial_hash" to serialHash,
            "exporter_version" to BuildConfig.VERSION_NAME,
            "os_name" to "FireTV"
        )
        families.add(
            MetricFamily.gauge(
                name = "firetv_info",
                help = "Constant device and OS metadata for the Fire TV target.",
                value = 1.0,
                labels = infoLabels,
                timestampMs = nowMs
            )
        )

        // 2. firetv_uptime_seconds and firetv_boot_time_seconds
        val uptimeSec = ProcReader.readTextFile("/proc/uptime")
            ?.let { ProcReader.parseUptime(it) }
            ?: (SystemClock.elapsedRealtime() / 1000.0)
        val bootTimeSec = (nowMs / 1000.0) - uptimeSec

        families.add(
            MetricFamily.gauge(
                name = "firetv_uptime_seconds",
                help = "System uptime in seconds.",
                value = uptimeSec
            )
        )
        families.add(
            MetricFamily.gauge(
                name = "firetv_boot_time_seconds",
                help = "Estimated system boot time in Unix epoch seconds.",
                value = bootTimeSec
            )
        )

        // 3. Optional battery metrics (only if battery is physically present)
        collectBatteryIfPresent(ctx.appContext, families)

        return families
    }

    private fun readKernelVersion(): String {
        val raw = ProcReader.readTextFile("/proc/version")?.lineSequence()?.firstOrNull()?.trim()
        if (!raw.isNullOrBlank()) {
            return raw.take(128)
        }
        return (System.getProperty("os.version") ?: "unknown").take(128)
    }

    @Suppress("DEPRECATION")
    @SuppressLint("HardwareIds")
    private fun readSerialHash(context: Context): String {
        var rawId: String? = null
        try {
            val serial = Build.SERIAL
            if (!serial.isNullOrBlank() && !serial.equals("unknown", ignoreCase = true)) {
                rawId = serial
            }
        } catch (_: Exception) {
        }

        if (rawId == null) {
            rawId = try {
                Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            } catch (_: Exception) {
                null
            }
        }

        if (rawId.isNullOrBlank()) {
            rawId = "${Build.BOARD}-${Build.DEVICE}-${Build.MODEL}"
        }
        return AppLog.sha256Hex16(rawId)
    }

    private fun collectBatteryIfPresent(context: Context, out: MutableList<MetricFamily>) {
        try {
            val intent = androidx.core.content.ContextCompat.registerReceiver(
                context,
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                androidx.core.content.ContextCompat.RECEIVER_EXPORTED
            ) ?: return
            val present = intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, false)
            if (!present) return

            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0) {
                val pct = (level.toDouble() * 100.0) / scale.toDouble()
                out.add(
                    MetricFamily.gauge(
                        name = "firetv_battery_level_percent",
                        help = "Battery charge level percentage (emitted only when a battery is present).",
                        value = pct
                    )
                )
            }
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            out.add(
                MetricFamily.gauge(
                    name = "firetv_battery_charging",
                    help = "Whether the battery is charging or full (1=yes, 0=no; emitted only when a battery is present).",
                    value = if (charging) 1.0 else 0.0
                )
            )
        } catch (_: Exception) {
        }
    }
}
