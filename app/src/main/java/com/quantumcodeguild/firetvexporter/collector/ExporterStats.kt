package com.quantumcodeguild.firetvexporter.collector

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class ExporterStats(
    val startTimeMillis: Long = System.currentTimeMillis()
) {
    private val scrapeRequestsByCode = ConcurrentHashMap<Int, AtomicLong>()
    private val collectorDurationsSec = ConcurrentHashMap<String, Double>()
    private val collectorLastSuccessSec = ConcurrentHashMap<String, Double>()
    private val collectorErrors = ConcurrentHashMap<String, AtomicLong>()

    @Volatile
    var lastScrapeDurationSeconds: Double = 0.0

    @Volatile
    var lastScrapeTimeMillis: Long = 0L

    @Volatile
    var lastErrorMessage: String? = null

    private val cacheHits = AtomicLong(0L)
    private val cacheMisses = AtomicLong(0L)

    private fun <K : Any> getOrCreateCounter(map: ConcurrentHashMap<K, AtomicLong>, key: K): AtomicLong {
        val existing = map[key]
        if (existing != null) return existing
        val created = AtomicLong(0L)
        return map.putIfAbsent(key, created) ?: created
    }

    fun recordHttpStatus(statusCode: Int) {
        getOrCreateCounter(scrapeRequestsByCode, statusCode).incrementAndGet()
    }

    fun getHttpStatusCounts(): Map<Int, Long> {
        return scrapeRequestsByCode.mapValues { it.value.get() }
    }

    fun recordCollectorDuration(collectorName: String, durationSec: Double) {
        collectorDurationsSec[collectorName] = durationSec
    }

    fun getCollectorDurations(): Map<String, Double> = collectorDurationsSec.toMap()

    fun recordCollectorSuccess(collectorName: String, epochSeconds: Double) {
        collectorLastSuccessSec[collectorName] = epochSeconds
    }

    fun getCollectorLastSuccess(): Map<String, Double> = collectorLastSuccessSec.toMap()

    fun incrementCollectorError(collectorName: String, reason: String? = null) {
        getOrCreateCounter(collectorErrors, collectorName).incrementAndGet()
        if (!reason.isNullOrBlank()) {
            lastErrorMessage = "$collectorName: $reason"
        }
    }

    fun ensureCollectorRegistered(collectorName: String) {
        getOrCreateCounter(collectorErrors, collectorName)
    }

    fun getCollectorErrors(): Map<String, Long> {
        return collectorErrors.mapValues { it.value.get() }
    }

    fun incrementCacheHit() {
        cacheHits.incrementAndGet()
    }

    fun incrementCacheMiss() {
        cacheMisses.incrementAndGet()
    }

    fun getCacheHits(): Long = cacheHits.get()

    fun getCacheMisses(): Long = cacheMisses.get()

    fun uptimeSeconds(): Double {
        return ((System.currentTimeMillis() - startTimeMillis).coerceAtLeast(0L)) / 1000.0
    }
}
