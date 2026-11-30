package com.quantumcodeguild.firetvexporter.collector

import android.content.Context
import com.quantumcodeguild.firetvexporter.config.ExporterConfig
import com.quantumcodeguild.firetvexporter.exposition.MetricFamily

data class CollectorContext(
    val appContext: Context,
    val config: ExporterConfig,
    val stats: ExporterStats
)

interface Collector {
    fun name(): String
    fun collect(ctx: CollectorContext): List<MetricFamily>
}
