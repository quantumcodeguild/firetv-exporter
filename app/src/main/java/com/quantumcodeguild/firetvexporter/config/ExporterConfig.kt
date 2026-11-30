package com.quantumcodeguild.firetvexporter.config

import android.content.Context
import android.content.SharedPreferences
import com.quantumcodeguild.firetvexporter.util.AppLog
import java.io.File

data class ExporterConfig(
    val port: Int = Defaults.PORT,
    val bindAddress: String = Defaults.BIND_ADDRESS,
    val cacheTtlSeconds: Int = Defaults.CACHE_TTL_SECONDS,
    val mdnsEnabled: Boolean = Defaults.MDNS_ENABLED,
    val mdnsInstanceName: String = Defaults.defaultMdnsInstanceName(),
    val startOnBoot: Boolean = Defaults.START_ON_BOOT,
    val holdWakeLock: Boolean = Defaults.HOLD_WAKE_LOCK,
    val appsDetailed: Boolean = Defaults.APPS_DETAILED,
    val authToken: String = Defaults.AUTH_TOKEN,
    val extraLabels: Map<String, String> = emptyMap(),
    val enabledCollectors: Set<String> = Defaults.ALL_COLLECTORS.toSet(),
    val clockTicksPerSecond: Long = Defaults.CLOCK_TICKS_PER_SECOND,
    val storageMounts: List<String> = Defaults.STORAGE_MOUNTS
) {
    override fun toString(): String {
        return "ExporterConfig(" +
            "port=$port, " +
            "bindAddress='$bindAddress', " +
            "cacheTtlSeconds=$cacheTtlSeconds, " +
            "mdnsEnabled=$mdnsEnabled, " +
            "mdnsInstanceName='$mdnsInstanceName', " +
            "startOnBoot=$startOnBoot, " +
            "holdWakeLock=$holdWakeLock, " +
            "appsDetailed=$appsDetailed, " +
            "authToken='${AppLog.maskSecret(authToken)}', " +
            "extraLabels=$extraLabels, " +
            "enabledCollectors=$enabledCollectors, " +
            "clockTicksPerSecond=$clockTicksPerSecond, " +
            "storageMounts=$storageMounts" +
            ")"
    }

    companion object {
        const val KEY_PORT = "port"
        const val KEY_BIND_ADDRESS = "bindAddress"
        const val KEY_CACHE_TTL_SECONDS = "cacheTtlSeconds"
        const val KEY_MDNS_ENABLED = "mdnsEnabled"
        const val KEY_MDNS_INSTANCE_NAME = "mdnsInstanceName"
        const val KEY_START_ON_BOOT = "startOnBoot"
        const val KEY_HOLD_WAKE_LOCK = "holdWakeLock"
        const val KEY_APPS_DETAILED = "appsDetailed"
        const val KEY_AUTH_TOKEN = "authToken"
        const val KEY_EXTRA_LABELS = "extraLabels"
        const val KEY_ENABLED_COLLECTORS = "enabledCollectors"
        const val KEY_CLOCK_TICKS_PER_SECOND = "clockTicksPerSecond"
        const val KEY_STORAGE_MOUNTS = "storageMounts"

        fun load(context: Context): ExporterConfig {
            val prefs = try {
                context.getSharedPreferences(Defaults.PREFS_NAME, Context.MODE_PRIVATE)
            } catch (_: Throwable) {
                null
            }
            val propFile = try {
                context.getExternalFilesDir(null)?.let { File(it, Defaults.PROPERTIES_FILE_NAME) }
            } catch (_: Throwable) {
                null
            }
            return load(prefs, propFile)
        }

        fun load(prefs: SharedPreferences?, propertiesFile: File?): ExporterConfig {
            var config = if (prefs != null) loadFromPreferences(prefs) else ExporterConfig()
            if (propertiesFile != null && propertiesFile.exists() && propertiesFile.isFile && propertiesFile.canRead()) {
                try {
                    val content = propertiesFile.readText(Charsets.UTF_8)
                    val parsed = parsePropertiesText(content)
                    val (updated, overridden) = applyOverrides(config, parsed)
                    config = updated
                    if (overridden.isNotEmpty()) {
                        val safeSummary = overridden.joinToString(", ") { key ->
                            if (key == KEY_AUTH_TOKEN) "$key=${AppLog.maskSecret(config.authToken)}" else key
                        }
                        AppLog.i("Loaded ${Defaults.PROPERTIES_FILE_NAME} overrides: $safeSummary")
                    }
                } catch (e: Exception) {
                    AppLog.w("Failed reading ${propertiesFile.absolutePath}: ${e.message}")
                }
            }
            return config
        }

        fun loadFromPreferences(prefs: SharedPreferences): ExporterConfig {
            val defaultConfig = ExporterConfig()
            val port = prefs.getInt(KEY_PORT, defaultConfig.port).let { if (it in 1..65535) it else defaultConfig.port }
            val bindAddress = prefs.getString(KEY_BIND_ADDRESS, defaultConfig.bindAddress)?.trim()?.ifEmpty { defaultConfig.bindAddress } ?: defaultConfig.bindAddress
            val cacheTtl = prefs.getInt(KEY_CACHE_TTL_SECONDS, defaultConfig.cacheTtlSeconds).coerceAtLeast(0)
            val mdnsEnabled = prefs.getBoolean(KEY_MDNS_ENABLED, defaultConfig.mdnsEnabled)
            val mdnsInstanceName = prefs.getString(KEY_MDNS_INSTANCE_NAME, defaultConfig.mdnsInstanceName)?.trim()?.ifEmpty { defaultConfig.mdnsInstanceName } ?: defaultConfig.mdnsInstanceName
            val startOnBoot = prefs.getBoolean(KEY_START_ON_BOOT, defaultConfig.startOnBoot)
            val holdWakeLock = prefs.getBoolean(KEY_HOLD_WAKE_LOCK, defaultConfig.holdWakeLock)
            val appsDetailed = prefs.getBoolean(KEY_APPS_DETAILED, defaultConfig.appsDetailed)
            val authToken = prefs.getString(KEY_AUTH_TOKEN, defaultConfig.authToken) ?: defaultConfig.authToken
            val extraLabelsRaw = prefs.getString(KEY_EXTRA_LABELS, "") ?: ""
            val extraLabels = parseLabelsMap(extraLabelsRaw)
            val collectorsRaw = prefs.getString(KEY_ENABLED_COLLECTORS, null)
            val enabledCollectors = if (collectorsRaw == null) {
                defaultConfig.enabledCollectors
            } else {
                parseCollectors(collectorsRaw)
            }
            val clockTicks = prefs.getLong(KEY_CLOCK_TICKS_PER_SECOND, defaultConfig.clockTicksPerSecond).let { if (it > 0) it else defaultConfig.clockTicksPerSecond }
            val mountsRaw = prefs.getString(KEY_STORAGE_MOUNTS, null)
            val storageMounts = if (mountsRaw == null) {
                defaultConfig.storageMounts
            } else {
                parseMounts(mountsRaw)
            }
            return ExporterConfig(
                port = port,
                bindAddress = bindAddress,
                cacheTtlSeconds = cacheTtl,
                mdnsEnabled = mdnsEnabled,
                mdnsInstanceName = mdnsInstanceName,
                startOnBoot = startOnBoot,
                holdWakeLock = holdWakeLock,
                appsDetailed = appsDetailed,
                authToken = authToken,
                extraLabels = extraLabels,
                enabledCollectors = enabledCollectors,
                clockTicksPerSecond = clockTicks,
                storageMounts = storageMounts
            )
        }

        fun saveToPreferences(prefs: SharedPreferences, config: ExporterConfig) {
            prefs.edit()
                .putInt(KEY_PORT, config.port)
                .putString(KEY_BIND_ADDRESS, config.bindAddress)
                .putInt(KEY_CACHE_TTL_SECONDS, config.cacheTtlSeconds)
                .putBoolean(KEY_MDNS_ENABLED, config.mdnsEnabled)
                .putString(KEY_MDNS_INSTANCE_NAME, config.mdnsInstanceName)
                .putBoolean(KEY_START_ON_BOOT, config.startOnBoot)
                .putBoolean(KEY_HOLD_WAKE_LOCK, config.holdWakeLock)
                .putBoolean(KEY_APPS_DETAILED, config.appsDetailed)
                .putString(KEY_AUTH_TOKEN, config.authToken)
                .putString(KEY_EXTRA_LABELS, formatLabelsMap(config.extraLabels))
                .putString(KEY_ENABLED_COLLECTORS, config.enabledCollectors.joinToString(","))
                .putLong(KEY_CLOCK_TICKS_PER_SECOND, config.clockTicksPerSecond)
                .putString(KEY_STORAGE_MOUNTS, config.storageMounts.joinToString(","))
                .apply()
        }

        fun parsePropertiesText(text: String): Map<String, String> {
            val result = LinkedHashMap<String, String>()
            text.lineSequence().forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) {
                    return@forEach
                }
                val sepIndex = line.indexOf('=')
                if (sepIndex <= 0) {
                    return@forEach
                }
                val key = line.substring(0, sepIndex).trim()
                val value = line.substring(sepIndex + 1).trim()
                if (key.isNotEmpty()) {
                    result[key] = value
                }
            }
            return result
        }

        fun applyOverrides(base: ExporterConfig, props: Map<String, String>): Pair<ExporterConfig, List<String>> {
            var config = base
            val overridden = mutableListOf<String>()

            props[KEY_PORT]?.toIntOrNull()?.takeIf { it in 1..65535 }?.let {
                config = config.copy(port = it)
                overridden.add(KEY_PORT)
            }
            props[KEY_BIND_ADDRESS]?.takeIf { it.isNotBlank() }?.let {
                config = config.copy(bindAddress = it.trim())
                overridden.add(KEY_BIND_ADDRESS)
            }
            props[KEY_CACHE_TTL_SECONDS]?.toIntOrNull()?.takeIf { it >= 0 }?.let {
                config = config.copy(cacheTtlSeconds = it)
                overridden.add(KEY_CACHE_TTL_SECONDS)
            }
            props[KEY_MDNS_ENABLED]?.toBooleanStrictOrNull()?.let {
                config = config.copy(mdnsEnabled = it)
                overridden.add(KEY_MDNS_ENABLED)
            }
            props[KEY_MDNS_INSTANCE_NAME]?.takeIf { it.isNotBlank() }?.let {
                config = config.copy(mdnsInstanceName = it.trim())
                overridden.add(KEY_MDNS_INSTANCE_NAME)
            }
            props[KEY_START_ON_BOOT]?.toBooleanStrictOrNull()?.let {
                config = config.copy(startOnBoot = it)
                overridden.add(KEY_START_ON_BOOT)
            }
            props[KEY_HOLD_WAKE_LOCK]?.toBooleanStrictOrNull()?.let {
                config = config.copy(holdWakeLock = it)
                overridden.add(KEY_HOLD_WAKE_LOCK)
            }
            props[KEY_APPS_DETAILED]?.toBooleanStrictOrNull()?.let {
                config = config.copy(appsDetailed = it)
                overridden.add(KEY_APPS_DETAILED)
            }
            props[KEY_AUTH_TOKEN]?.let {
                config = config.copy(authToken = it)
                overridden.add(KEY_AUTH_TOKEN)
            }
            props[KEY_EXTRA_LABELS]?.let {
                config = config.copy(extraLabels = parseLabelsMap(it))
                overridden.add(KEY_EXTRA_LABELS)
            }
            props[KEY_ENABLED_COLLECTORS]?.let {
                config = config.copy(enabledCollectors = parseCollectors(it))
                overridden.add(KEY_ENABLED_COLLECTORS)
            }
            props[KEY_CLOCK_TICKS_PER_SECOND]?.toLongOrNull()?.takeIf { it > 0 }?.let {
                config = config.copy(clockTicksPerSecond = it)
                overridden.add(KEY_CLOCK_TICKS_PER_SECOND)
            }
            props[KEY_STORAGE_MOUNTS]?.let {
                config = config.copy(storageMounts = parseMounts(it))
                overridden.add(KEY_STORAGE_MOUNTS)
            }

            return config to overridden
        }

        fun parseLabelsMap(raw: String): Map<String, String> {
            if (raw.isBlank()) return emptyMap()
            val map = LinkedHashMap<String, String>()
            raw.split(',').forEach { entry ->
                val idx = entry.indexOf('=')
                if (idx > 0) {
                    val k = entry.substring(0, idx).trim()
                    val v = entry.substring(idx + 1).trim()
                    if (k.isNotEmpty() && v.isNotEmpty()) {
                        map[k] = v
                    }
                }
            }
            return map
        }

        fun formatLabelsMap(labels: Map<String, String>): String {
            return labels.entries.joinToString(",") { "${it.key}=${it.value}" }
        }

        fun parseCollectors(raw: String): Set<String> {
            val valid = Defaults.ALL_COLLECTORS.toSet()
            return raw.split(',')
                .map { it.trim().lowercase() }
                .filter { it in valid }
                .toSet()
        }

        fun parseMounts(raw: String): List<String> {
            return raw.split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        }
    }
}
