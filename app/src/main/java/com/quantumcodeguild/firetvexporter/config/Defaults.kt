package com.quantumcodeguild.firetvexporter.config

import android.os.Build

object Defaults {
    const val LOG_TAG = "FireTvExporter"
    const val PREFS_NAME = "firetv_exporter_prefs"
    const val PROPERTIES_FILE_NAME = "exporter.properties"

    const val PORT = 9100
    const val BIND_ADDRESS = "0.0.0.0"
    const val CACHE_TTL_SECONDS = 0
    const val MDNS_ENABLED = true
    const val START_ON_BOOT = true
    const val HOLD_WAKE_LOCK = true
    const val APPS_DETAILED = true
    const val AUTH_TOKEN = ""
    const val CLOCK_TICKS_PER_SECOND = 100L

    val ALL_COLLECTORS: List<String> = listOf(
        "cpu",
        "memory",
        "storage",
        "thermal",
        "network",
        "display",
        "info",
        "apps",
        "process"
    )

    val STORAGE_MOUNTS: List<String> = listOf(
        "/storage/emulated/0",
        "/data",
        "/system",
        "/cache"
    )

    fun defaultMdnsInstanceName(): String {
        val model = try {
            Build.MODEL?.takeIf { it.isNotBlank() } ?: "FireTV"
        } catch (_: Throwable) {
            "FireTV"
        }
        return "FireTV Exporter $model"
    }
}
