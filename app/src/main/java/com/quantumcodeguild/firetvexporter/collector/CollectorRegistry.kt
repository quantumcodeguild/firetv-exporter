package com.quantumcodeguild.firetvexporter.collector

import android.content.Context
import com.quantumcodeguild.firetvexporter.config.ExporterConfig
import com.quantumcodeguild.firetvexporter.exposition.MetricFamily
import com.quantumcodeguild.firetvexporter.util.AppLog

class CollectorRegistry(
    private val collectors: List<Collector>,
    private val selfCollector: SelfCollector,
    val stats: ExporterStats = ExporterStats()
) {
    init {
        collectors.forEach { stats.ensureCollectorRegistered(it.name()) }
    }

    fun collectAll(
        appContext: Context,
        config: ExporterConfig,
        filterNames: Set<String>? = null
    ): List<MetricFamily> {
        val startNs = System.nanoTime()
        val ctx = CollectorContext(
            appContext = appContext,
            config = config,
            stats = stats
        )

        val enabledSet = config.enabledCollectors
        val targetCollectors = collectors.filter { c ->
            val name = c.name()
            (name in enabledSet) && (filterNames == null || name in filterNames)
        }

        val allFamilies = mutableListOf<MetricFamily>()
        for (collector in targetCollectors) {
            val name = collector.name()
            stats.ensureCollectorRegistered(name)
            val cStartNs = System.nanoTime()
            try {
                val families = collector.collect(ctx)
                allFamilies.addAll(families)
                val durationSec = (System.nanoTime() - cStartNs) / 1_000_000_000.0
                stats.recordCollectorDuration(name, durationSec)
                stats.recordCollectorSuccess(name, System.currentTimeMillis() / 1000.0)
            } catch (t: Throwable) {
                val durationSec = (System.nanoTime() - cStartNs) / 1_000_000_000.0
                stats.recordCollectorDuration(name, durationSec)
                stats.incrementCollectorError(name, "${t.javaClass.simpleName}: ${t.message}")
                AppLog.w("Collector '$name' failed: ${t.javaClass.simpleName}: ${t.message}", t)
            }
        }

        val totalSec = (System.nanoTime() - startNs) / 1_000_000_000.0
        stats.lastScrapeDurationSeconds = totalSec
        stats.lastScrapeTimeMillis = System.currentTimeMillis()

        try {
            allFamilies.addAll(selfCollector.collect(ctx))
        } catch (t: Throwable) {
            AppLog.e("SelfCollector failed: ${t.message}", t)
        }

        return allFamilies
    }

    companion object {
        fun createDefault(): CollectorRegistry {
            val list = listOf(
                CpuCollector(),
                MemoryCollector(),
                StorageCollector(),
                ThermalCollector(),
                NetworkCollector(),
                DisplayCollector(),
                InfoCollector(),
                AppsCollector(),
                ProcessCollector()
            )
            return CollectorRegistry(
                collectors = list,
                selfCollector = SelfCollector()
            )
        }
    }
}
