package com.quantumcodeguild.firetvexporter.util

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream

data class CpuStatEntry(
    val core: String,
    val modes: Map<String, Double>
)

data class LoadAvg(
    val load1: Double,
    val load5: Double,
    val load15: Double
)

object ProcReader {
    const val DEFAULT_MAX_BYTES = 256 * 1024

    fun readTextFile(path: String, maxBytes: Int = DEFAULT_MAX_BYTES): String? {
        return readTextFile(File(path), maxBytes)
    }

    fun readTextFile(file: File, maxBytes: Int = DEFAULT_MAX_BYTES): String? {
        return try {
            if (!file.exists() || !file.canRead()) {
                AppLog.d("ProcReader skip ${file.path}: not readable or missing")
                return null
            }
            FileInputStream(file).use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                var total = 0
                while (total < maxBytes) {
                    val toRead = minOf(buf.size, maxBytes - total)
                    val n = input.read(buf, 0, toRead)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
                out.toString(Charsets.UTF_8.name())
            }
        } catch (e: Exception) {
            AppLog.d("ProcReader error reading ${file.path}: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    fun parseProcStat(content: String, clockTicksPerSecond: Long = 100L): List<CpuStatEntry> {
        val perCore = mutableListOf<CpuStatEntry>()
        var aggregate: CpuStatEntry? = null
        val modeNames = listOf(
            "user",
            "nice",
            "system",
            "idle",
            "iowait",
            "irq",
            "softirq",
            "steal",
            "guest",
            "guest_nice"
        )

        content.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (!line.startsWith("cpu")) return@forEach
            val parts = line.split(Regex("\\s+"))
            if (parts.size < 5) return@forEach
            val label = parts[0]
            val modes = LinkedHashMap<String, Double>()
            for (i in modeNames.indices) {
                val fieldIdx = i + 1
                if (fieldIdx >= parts.size) break
                val jiffies = parts[fieldIdx].toLongOrNull() ?: continue
                modes[modeNames[i]] = UnitConverters.jiffiesToSeconds(jiffies, clockTicksPerSecond)
            }
            if (modes.isEmpty()) return@forEach
            if (label == "cpu") {
                aggregate = CpuStatEntry(core = "all", modes = modes)
            } else if (label.startsWith("cpu")) {
                val coreId = label.removePrefix("cpu")
                if (coreId.all { it.isDigit() } && coreId.isNotEmpty()) {
                    perCore.add(CpuStatEntry(core = coreId, modes = modes))
                }
            }
        }
        return if (perCore.isNotEmpty()) perCore else listOfNotNull(aggregate)
    }

    fun parseCpuInfoCores(content: String): Int? {
        var count = 0
        content.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("processor") && trimmed.contains(':')) {
                val key = trimmed.substringBefore(':').trim()
                if (key == "processor") {
                    count++
                }
            }
        }
        return if (count > 0) count else null
    }

    fun parseLoadAvg(content: String): LoadAvg? {
        val parts = content.trim().split(Regex("\\s+"))
        if (parts.size < 3) return null
        val l1 = parts[0].toDoubleOrNull() ?: return null
        val l5 = parts[1].toDoubleOrNull() ?: return null
        val l15 = parts[2].toDoubleOrNull() ?: return null
        if (l1.isNaN() || l5.isNaN() || l15.isNaN()) return null
        return LoadAvg(l1, l5, l15)
    }

    fun parseMemInfo(content: String): Map<String, Long> {
        val wantedKeys = setOf(
            "MemTotal",
            "MemFree",
            "MemAvailable",
            "Buffers",
            "Cached",
            "SReclaimable",
            "SwapTotal",
            "SwapFree",
            "Shmem"
        )
        val result = LinkedHashMap<String, Long>()
        content.lineSequence().forEach { line ->
            val colonIdx = line.indexOf(':')
            if (colonIdx <= 0) return@forEach
            val key = line.substring(0, colonIdx).trim()
            if (key !in wantedKeys) return@forEach
            val rest = line.substring(colonIdx + 1).trim()
            val numToken = rest.split(Regex("\\s+")).firstOrNull() ?: return@forEach
            val kib = numToken.toLongOrNull() ?: return@forEach
            result[key] = UnitConverters.kibToBytes(kib)
        }
        return result
    }

    fun parseUptime(content: String): Double? {
        val first = content.trim().split(Regex("\\s+")).firstOrNull() ?: return null
        val value = first.toDoubleOrNull() ?: return null
        return if (value.isFinite() && value >= 0.0) value else null
    }

    fun parseThermalTempCelsius(content: String): Double? {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return null
        val raw = trimmed.toDoubleOrNull() ?: return null
        if (!raw.isFinite()) return null
        return UnitConverters.millidegreesToCelsius(raw)
    }
}
