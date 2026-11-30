package com.quantumcodeguild.firetvexporter.collector

import com.quantumcodeguild.firetvexporter.BuildConfig
import com.quantumcodeguild.firetvexporter.exposition.MetricFamily
import com.quantumcodeguild.firetvexporter.exposition.MetricSample
import com.quantumcodeguild.firetvexporter.exposition.MetricType

class SelfCollector : Collector {
    override fun name(): String = "self"

    override fun collect(ctx: CollectorContext): List<MetricFamily> {
        val families = mutableListOf<MetricFamily>()
        val stats = ctx.stats
        val config = ctx.config

        families.add(
            MetricFamily.gauge(
                name = "firetv_exporter_info",
                help = "Exporter build and runtime configuration metadata.",
                value = 1.0,
                labels = linkedMapOf(
                    "version" to BuildConfig.VERSION_NAME,
                    "port" to config.port.toString(),
                    "mdns_enabled" to config.mdnsEnabled.toString(),
                    "cache_ttl_seconds" to config.cacheTtlSeconds.toString()
                ),
                timestampMs = System.currentTimeMillis()
            )
        )

        families.add(
            MetricFamily.gauge(
                name = "firetv_exporter_uptime_seconds",
                help = "Seconds since the FireTV exporter service started.",
                value = stats.uptimeSeconds()
            )
        )

        families.add(
            MetricFamily.gauge(
                name = "firetv_scrape_duration_seconds",
                help = "Duration of the last full metric collection in seconds.",
                value = stats.lastScrapeDurationSeconds
            )
        )

        val httpCounts = stats.getHttpStatusCounts()
        if (httpCounts.isNotEmpty()) {
            families.add(
                MetricFamily(
                    name = "firetv_scrape_requests_total",
                    help = "Total HTTP requests handled by the exporter grouped by status code.",
                    type = MetricType.COUNTER,
                    samples = httpCounts.map { (code, count) ->
                        MetricSample(labels = mapOf("code" to code.toString()), value = count.toDouble())
                    }
                )
            )
        }

        val durations = stats.getCollectorDurations()
        if (durations.isNotEmpty()) {
            families.add(
                MetricFamily(
                    name = "firetv_collector_duration_seconds",
                    help = "Duration of the last execution of each collector in seconds.",
                    type = MetricType.GAUGE,
                    samples = durations.map { (collector, sec) ->
                        MetricSample(labels = mapOf("collector" to collector), value = sec)
                    }
                )
            )
        }

        val lastSuccess = stats.getCollectorLastSuccess()
        if (lastSuccess.isNotEmpty()) {
            families.add(
                MetricFamily(
                    name = "firetv_collector_last_success_seconds",
                    help = "Unix epoch timestamp in seconds when each collector last succeeded.",
                    type = MetricType.GAUGE,
                    samples = lastSuccess.map { (collector, epochSec) ->
                        MetricSample(labels = mapOf("collector" to collector), value = epochSec)
                    }
                )
            )
        }

        val errors = stats.getCollectorErrors()
        if (errors.isNotEmpty()) {
            families.add(
                MetricFamily(
                    name = "firetv_collector_errors_total",
                    help = "Total number of errors encountered by each collector.",
                    type = MetricType.COUNTER,
                    samples = errors.map { (collector, count) ->
                        MetricSample(labels = mapOf("collector" to collector), value = count.toDouble())
                    }
                )
            )
        }

        if (config.cacheTtlSeconds > 0) {
            families.add(
                MetricFamily.counter(
                    name = "firetv_cache_hits_total",
                    help = "Total number of cached /metrics responses served.",
                    value = stats.getCacheHits().toDouble()
                )
            )
            families.add(
                MetricFamily.counter(
                    name = "firetv_cache_misses_total",
                    help = "Total number of /metrics cache misses requiring fresh collection.",
                    value = stats.getCacheMisses().toDouble()
                )
            )
        }

        return families
    }
}
