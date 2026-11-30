package com.quantumcodeguild.firetvexporter.collector

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import com.quantumcodeguild.firetvexporter.exposition.MetricFamily
import com.quantumcodeguild.firetvexporter.exposition.MetricSample
import com.quantumcodeguild.firetvexporter.exposition.MetricType
import com.quantumcodeguild.firetvexporter.util.ProcReader
import com.quantumcodeguild.firetvexporter.util.UnitConverters

class MemoryCollector : Collector {
    override fun name(): String = "memory"

    override fun collect(ctx: CollectorContext): List<MetricFamily> {
        val families = mutableListOf<MetricFamily>()

        val am = ctx.appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        val hasActivityMem = try {
            if (am != null) {
                am.getMemoryInfo(memInfo)
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }

        // 1. /proc/meminfo -> firetv_memory_bytes{type}
        val procMemText = ProcReader.readTextFile("/proc/meminfo")
        val memMap = procMemText?.let { ProcReader.parseMemInfo(it) } ?: emptyMap()
        val memSamples = if (memMap.isNotEmpty()) {
            memMap.map { (type, bytes) ->
                MetricSample(labels = mapOf("type" to type), value = bytes.toDouble())
            }
        } else if (hasActivityMem) {
            listOf(
                MetricSample(labels = mapOf("type" to "MemTotal"), value = memInfo.totalMem.toDouble()),
                MetricSample(labels = mapOf("type" to "MemAvailable"), value = memInfo.availMem.toDouble())
            )
        } else {
            emptyList()
        }

        if (memSamples.isNotEmpty()) {
            families.add(
                MetricFamily(
                    name = "firetv_memory_bytes",
                    help = "System memory statistics in bytes.",
                    type = MetricType.GAUGE,
                    samples = memSamples
                )
            )
        }

        // 2. ActivityManager.MemoryInfo gauges
        if (hasActivityMem) {
            families.add(
                MetricFamily.gauge(
                    name = "firetv_memory_available_bytes",
                    help = "Available system memory reported by ActivityManager in bytes.",
                    value = memInfo.availMem.toDouble()
                )
            )
            families.add(
                MetricFamily.gauge(
                    name = "firetv_memory_threshold_bytes",
                    help = "Low-memory threshold reported by ActivityManager in bytes.",
                    value = memInfo.threshold.toDouble()
                )
            )
            families.add(
                MetricFamily.gauge(
                    name = "firetv_memory_low",
                    help = "Whether the system considers itself in a low-memory state (1=low, 0=normal).",
                    value = if (memInfo.lowMemory) 1.0 else 0.0
                )
            )
        }

        // 3. Exporter process Debug.MemoryInfo -> firetv_process_memory_bytes{type}
        val procSamples = collectExporterProcessMemory()
        if (procSamples.isNotEmpty()) {
            families.add(
                MetricFamily(
                    name = "firetv_process_memory_bytes",
                    help = "Exporter process memory usage breakdown in bytes.",
                    type = MetricType.GAUGE,
                    samples = procSamples
                )
            )
        }

        return families
    }

    private fun collectExporterProcessMemory(): List<MetricSample> {
        return try {
            val debugInfo = Debug.MemoryInfo()
            Debug.getMemoryInfo(debugInfo)
            val statKeys = listOf(
                "summary.pss",
                "summary.private-dirty",
                "summary.java-heap",
                "summary.native-heap",
                "summary.code",
                "summary.stack",
                "summary.graphics",
                "summary.system",
                "summary.total-pss"
            )
            val samples = mutableListOf<MetricSample>()
            for (key in statKeys) {
                val kb = debugInfo.getMemoryStat(key)?.toLongOrNull() ?: continue
                samples.add(
                    MetricSample(
                        labels = mapOf("type" to key),
                        value = UnitConverters.kibToBytes(kb).toDouble()
                    )
                )
            }
            if (samples.isEmpty()) {
                val totalPssKb = debugInfo.totalPss.toLong()
                if (totalPssKb > 0) {
                    samples.add(
                        MetricSample(
                            labels = mapOf("type" to "total_pss"),
                            value = UnitConverters.kibToBytes(totalPssKb).toDouble()
                        )
                    )
                }
            }
            samples
        } catch (_: Exception) {
            emptyList()
        }
    }
}
