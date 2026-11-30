package com.quantumcodeguild.firetvexporter.collector

import com.quantumcodeguild.firetvexporter.exposition.MetricFamily
import com.quantumcodeguild.firetvexporter.exposition.MetricSample
import com.quantumcodeguild.firetvexporter.exposition.MetricType
import com.quantumcodeguild.firetvexporter.util.ProcReader
import java.io.File

class CpuCollector : Collector {
    override fun name(): String = "cpu"

    override fun collect(ctx: CollectorContext): List<MetricFamily> {
        val families = mutableListOf<MetricFamily>()

        // 1. /proc/stat -> firetv_cpu_seconds_total{core,mode}
        val statContent = ProcReader.readTextFile("/proc/stat")
        if (statContent != null) {
            val entries = ProcReader.parseProcStat(statContent, ctx.config.clockTicksPerSecond)
            val samples = mutableListOf<MetricSample>()
            for (entry in entries) {
                for ((mode, seconds) in entry.modes) {
                    samples.add(
                        MetricSample(
                            labels = mapOf("core" to entry.core, "mode" to mode),
                            value = seconds
                        )
                    )
                }
            }
            if (samples.isNotEmpty()) {
                families.add(
                    MetricFamily(
                        name = "firetv_cpu_seconds_total",
                        help = "Seconds the CPUs spent in each mode.",
                        type = MetricType.COUNTER,
                        samples = samples
                    )
                )
            }
        }

        // 2. /proc/cpuinfo -> firetv_cpu_cores
        val cpuInfoContent = ProcReader.readTextFile("/proc/cpuinfo")
        val cores = cpuInfoContent?.let { ProcReader.parseCpuInfoCores(it) }
            ?: Runtime.getRuntime().availableProcessors()
        families.add(
            MetricFamily.gauge(
                name = "firetv_cpu_cores",
                help = "Number of logical CPU cores.",
                value = cores.toDouble()
            )
        )

        // 3. /sys/devices/system/cpu/cpu*/cpufreq/scaling_cur_freq -> firetv_cpu_frequency_khz{core}
        val freqSamples = collectCpuFrequencies()
        if (freqSamples.isNotEmpty()) {
            families.add(
                MetricFamily(
                    name = "firetv_cpu_frequency_khz",
                    help = "Current CPU scaling frequency in kilohertz.",
                    type = MetricType.GAUGE,
                    samples = freqSamples
                )
            )
        }

        // 4. /proc/loadavg -> firetv_load1, firetv_load5, firetv_load15
        val loadAvgContent = ProcReader.readTextFile("/proc/loadavg")
        val loadAvg = loadAvgContent?.let { ProcReader.parseLoadAvg(it) }
        if (loadAvg != null) {
            families.add(MetricFamily.gauge("firetv_load1", "1-minute system load average.", loadAvg.load1))
            families.add(MetricFamily.gauge("firetv_load5", "5-minute system load average.", loadAvg.load5))
            families.add(MetricFamily.gauge("firetv_load15", "15-minute system load average.", loadAvg.load15))
        }

        return families
    }

    private fun collectCpuFrequencies(): List<MetricSample> {
        val samples = mutableListOf<MetricSample>()
        try {
            val cpuRoot = File("/sys/devices/system/cpu")
            val dirs = cpuRoot.listFiles { file ->
                file.isDirectory && Regex("^cpu\\d+$").matches(file.name)
            } ?: return emptyList()

            dirs.sortedBy { it.name.removePrefix("cpu").toIntOrNull() ?: Int.MAX_VALUE }.forEach { cpuDir ->
                val coreId = cpuDir.name.removePrefix("cpu")
                val onlineFile = File(cpuDir, "online")
                if (onlineFile.exists()) {
                    val onlineText = ProcReader.readTextFile(onlineFile)?.trim()
                    if (onlineText == "0") {
                        return@forEach
                    }
                }
                val freqFile = File(cpuDir, "cpufreq/scaling_cur_freq")
                val freqKhz = ProcReader.readTextFile(freqFile)?.trim()?.toDoubleOrNull()
                if (freqKhz != null && freqKhz.isFinite() && freqKhz > 0.0) {
                    samples.add(
                        MetricSample(
                            labels = mapOf("core" to coreId),
                            value = freqKhz
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        return samples
    }
}
