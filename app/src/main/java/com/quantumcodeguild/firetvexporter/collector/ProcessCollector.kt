package com.quantumcodeguild.firetvexporter.collector

import android.app.ActivityManager
import android.content.Context
import com.quantumcodeguild.firetvexporter.exposition.MetricFamily
import com.quantumcodeguild.firetvexporter.exposition.MetricSample
import com.quantumcodeguild.firetvexporter.exposition.MetricType

class ProcessCollector : Collector {
    override fun name(): String = "process"

    override fun collect(ctx: CollectorContext): List<MetricFamily> {
        val families = mutableListOf<MetricFamily>()
        val am = ctx.appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager

        val procs = try {
            am?.runningAppProcesses
        } catch (_: Exception) {
            null
        }

        val ownPkg = ctx.appContext.packageName
        val isRestrictedToSelfOnly = procs == null ||
            procs.isEmpty() ||
            (procs.size == 1 && procs[0].processName == ownPkg)

        if (isRestrictedToSelfOnly) {
            families.add(
                MetricFamily.gauge(
                    name = "firetv_process_listing_supported",
                    help = "Whether Android permits listing processes beyond the exporter itself (1=supported, 0=restricted).",
                    value = 0.0
                )
            )
            return families
        }

        families.add(
            MetricFamily.gauge(
                name = "firetv_process_listing_supported",
                help = "Whether Android permits listing processes beyond the exporter itself (1=supported, 0=restricted).",
                value = 1.0
            )
        )

        val samples = procs!!.mapNotNull { proc ->
            val procName = proc.processName?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            MetricSample(
                labels = linkedMapOf(
                    "process" to procName,
                    "importance" to importanceLabel(proc.importance)
                ),
                value = 1.0
            )
        }
        if (samples.isNotEmpty()) {
            families.add(
                MetricFamily(
                    name = "firetv_process_info",
                    help = "Running application processes visible to the exporter.",
                    type = MetricType.GAUGE,
                    samples = samples
                )
            )
        }

        return families
    }

    private fun importanceLabel(importance: Int): String {
        return when (importance) {
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "foreground"
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "foreground_service"
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE -> "visible"
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE -> "service"
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED -> "cached"
            else -> importance.toString()
        }
    }
}
