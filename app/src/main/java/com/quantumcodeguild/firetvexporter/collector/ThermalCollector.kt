package com.quantumcodeguild.firetvexporter.collector

import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.quantumcodeguild.firetvexporter.exposition.MetricFamily
import com.quantumcodeguild.firetvexporter.exposition.MetricSample
import com.quantumcodeguild.firetvexporter.exposition.MetricType
import com.quantumcodeguild.firetvexporter.util.ProcReader
import java.io.File

class ThermalCollector : Collector {
    override fun name(): String = "thermal"

    override fun collect(ctx: CollectorContext): List<MetricFamily> {
        val families = mutableListOf<MetricFamily>()
        val tempSamples = mutableListOf<MetricSample>()

        // 1. /sys/class/thermal/thermal_zone*
        try {
            val thermalRoot = File("/sys/class/thermal")
            val zoneDirs = thermalRoot.listFiles { f ->
                f.isDirectory && f.name.startsWith("thermal_zone")
            }?.sortedBy { it.name } ?: emptyList()

            for (zoneDir in zoneDirs) {
                val tempText = ProcReader.readTextFile(File(zoneDir, "temp")) ?: continue
                val tempC = ProcReader.parseThermalTempCelsius(tempText) ?: continue
                val zoneType = ProcReader.readTextFile(File(zoneDir, "type"))?.trim()?.ifEmpty { "unknown" } ?: "unknown"
                tempSamples.add(
                    MetricSample(
                        labels = mapOf("zone" to zoneDir.name, "type" to zoneType),
                        value = tempC
                    )
                )
            }
        } catch (_: Exception) {
        }

        // 2. Fallback: /sys/class/hwmon/hwmon*/temp*_input
        if (tempSamples.isEmpty()) {
            try {
                val hwmonRoot = File("/sys/class/hwmon")
                val hwmonDirs = hwmonRoot.listFiles { f ->
                    f.isDirectory && f.name.startsWith("hwmon")
                }?.sortedBy { it.name } ?: emptyList()

                for (hwmonDir in hwmonDirs) {
                    val chipName = ProcReader.readTextFile(File(hwmonDir, "name"))?.trim()?.ifEmpty { hwmonDir.name }
                        ?: hwmonDir.name
                    val inputFiles = hwmonDir.listFiles { f ->
                        f.isFile && Regex("^temp\\d+_input$").matches(f.name)
                    }?.sortedBy { it.name } ?: continue

                    for (inputFile in inputFiles) {
                        val tempText = ProcReader.readTextFile(inputFile) ?: continue
                        val tempC = ProcReader.parseThermalTempCelsius(tempText) ?: continue
                        val prefix = inputFile.name.removeSuffix("_input")
                        val labelText = ProcReader.readTextFile(File(hwmonDir, "${prefix}_label"))?.trim()
                            ?.ifEmpty { chipName } ?: chipName
                        tempSamples.add(
                            MetricSample(
                                labels = mapOf("zone" to "${hwmonDir.name}_$prefix", "type" to labelText),
                                value = tempC
                            )
                        )
                    }
                }
            } catch (_: Exception) {
            }
        }

        if (tempSamples.isNotEmpty()) {
            families.add(
                MetricFamily(
                    name = "firetv_temperature_celsius",
                    help = "Temperature sensor readings in degrees Celsius.",
                    type = MetricType.GAUGE,
                    samples = tempSamples
                )
            )
        } else {
            ctx.stats.incrementCollectorError(name(), "no readable thermal_zone or hwmon sensors")
        }

        // 3. Throttling state & availability gauge
        val (throttlingState, thermalAvailable) = readThrottlingState(ctx.appContext)
        families.add(
            MetricFamily.gauge(
                name = "firetv_thermal_throttling_state",
                help = "Thermal throttling state (0=none/disabled, 1+=throttling or enabled).",
                value = throttlingState
            )
        )
        families.add(
            MetricFamily.gauge(
                name = "firetv_thermal_available",
                help = "Whether thermal throttling status is supported and readable (1=yes, 0=no).",
                value = if (thermalAvailable) 1.0 else 0.0
            )
        )

        return families
    }

    private fun readThrottlingState(context: Context): Pair<Double, Boolean> {
        // Guarded/reflective PowerManager.getThermalHeadroom(int) (API 30+)
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (pm != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val method = PowerManager::class.java.getMethod("getThermalHeadroom", Int::class.javaPrimitiveType)
                    val result = method.invoke(pm, 0) as? Float
                    if (result != null && result.isFinite() && result >= 0f) {
                        val state = if (result >= 1.0f) 1.0 else 0.0
                        return state to true
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val method = PowerManager::class.java.getMethod("getCurrentThermalStatus")
                    val status = method.invoke(pm) as? Int
                    if (status != null && status >= 0) {
                        return status.toDouble() to true
                    }
                }
            }
        } catch (_: Throwable) {
        }

        // Fallback: parse /sys/class/thermal/thermal_zone*/mode ("enabled"/"disabled")
        try {
            val thermalRoot = File("/sys/class/thermal")
            val zoneDirs = thermalRoot.listFiles { f ->
                f.isDirectory && f.name.startsWith("thermal_zone")
            } ?: emptyArray()
            var anyModeFound = false
            var anyEnabled = false
            for (zoneDir in zoneDirs) {
                val mode = ProcReader.readTextFile(File(zoneDir, "mode"))?.trim()?.lowercase() ?: continue
                if (mode == "enabled" || mode == "disabled") {
                    anyModeFound = true
                    if (mode == "enabled") {
                        anyEnabled = true
                    }
                }
            }
            if (anyModeFound) {
                return (if (anyEnabled) 1.0 else 0.0) to true
            }
        } catch (_: Exception) {
        }

        return 0.0 to false
    }
}
