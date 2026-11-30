package com.quantumcodeguild.firetvexporter.exposition

import java.util.Locale
import java.util.TreeMap

object PrometheusWriter {

    fun write(
        families: List<MetricFamily>,
        globalLabels: Map<String, String> = emptyMap()
    ): String {
        if (families.isEmpty()) return ""

        val sanitizedGlobals = LinkedHashMap<String, String>(globalLabels.size)
        for ((k, v) in globalLabels) {
            val sk = sanitizeLabelName(k)
            if (sk.isNotEmpty()) {
                sanitizedGlobals[sk] = v
            }
        }

        // Normalize family names, enforce _total on counters, and merge same-name families.
        val grouped = TreeMap<String, MetricFamily>()
        for (family in families) {
            var name = sanitizeMetricName(family.name)
            if (name.isEmpty()) continue
            if (family.type == MetricType.COUNTER && !name.endsWith("_total")) {
                name += "_total"
            }

            val validSamples = family.samples.filter { it.value.isFinite() }
            if (validSamples.isEmpty()) continue

            val existing = grouped[name]
            if (existing == null) {
                grouped[name] = family.copy(name = name, samples = validSamples)
            } else {
                grouped[name] = existing.copy(samples = existing.samples + validSamples)
            }
        }

        val sb = StringBuilder(4096)
        for (family in grouped.values) {
            sb.append("# HELP ").append(family.name).append(' ').append(escapeHelp(family.help)).append('\n')
            sb.append("# TYPE ").append(family.name).append(' ').append(family.type.text).append('\n')

            val renderedSamples = family.samples.map { sample ->
                val mergedLabels = TreeMap<String, String>()
                // Global labels are applied first so sample's own labels take precedence.
                mergedLabels.putAll(sanitizedGlobals)
                for ((lk, lv) in sample.labels) {
                    val sk = sanitizeLabelName(lk)
                    if (sk.isNotEmpty()) {
                        mergedLabels[sk] = lv
                    }
                }
                val labelKey = buildLabelString(mergedLabels)
                RenderedSample(labelKey = labelKey, value = sample.value, timestampMs = sample.timestampMs)
            }.sortedBy { it.labelKey }

            for (rs in renderedSamples) {
                sb.append(family.name)
                if (rs.labelKey.isNotEmpty()) {
                    sb.append('{').append(rs.labelKey).append('}')
                }
                sb.append(' ').append(formatValue(rs.value))
                if (rs.timestampMs != null) {
                    sb.append(' ').append(rs.timestampMs)
                }
                sb.append('\n')
            }
        }

        return sb.toString()
    }

    private data class RenderedSample(
        val labelKey: String,
        val value: Double,
        val timestampMs: Long?
    )

    private fun buildLabelString(sortedLabels: Map<String, String>): String {
        if (sortedLabels.isEmpty()) return ""
        val sb = StringBuilder()
        var first = true
        for ((k, v) in sortedLabels) {
            if (!first) sb.append(',')
            first = false
            sb.append(k).append("=\"").append(escapeLabelValue(v)).append('"')
        }
        return sb.toString()
    }

    fun sanitizeMetricName(raw: String): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length)
        for (i in raw.indices) {
            val c = raw[i]
            val valid = if (i == 0) {
                c in 'a'..'z' || c in 'A'..'Z' || c == '_' || c == ':'
            } else {
                c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == ':'
            }
            sb.append(if (valid) c else '_')
        }
        return sb.toString()
    }

    fun sanitizeLabelName(raw: String): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length)
        for (i in raw.indices) {
            val c = raw[i]
            val valid = if (i == 0) {
                c in 'a'..'z' || c in 'A'..'Z' || c == '_'
            } else {
                c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_'
            }
            sb.append(if (valid) c else '_')
        }
        val result = sb.toString()
        // Reserved Prometheus prefix __ is invalid for user labels unless already sanitized
        return if (result.startsWith("__")) "_${result.trimStart('_')}" else result
    }

    fun escapeLabelValue(value: String): String {
        val sb = StringBuilder(value.length)
        for (c in value) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> {} // strip CR
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun escapeHelp(help: String): String {
        val sb = StringBuilder(help.length)
        for (c in help) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> {}
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    fun formatValue(value: Double): String {
        if (value.isNaN()) return "NaN"
        if (value == Double.POSITIVE_INFINITY) return "+Inf"
        if (value == Double.NEGATIVE_INFINITY) return "-Inf"
        val normalized = if (value == -0.0) 0.0 else value
        if (normalized % 1.0 == 0.0 && normalized >= -9.0e15 && normalized <= 9.0e15) {
            return normalized.toLong().toString()
        }
        if (kotlin.math.abs(normalized) in 1.0e-5..1.0e12) {
            val formatted = String.format(Locale.US, "%.6f", normalized)
            if (formatted.contains('.')) {
                return formatted.trimEnd('0').trimEnd('.')
            }
            return formatted
        }
        return String.format(Locale.US, "%s", normalized.toString())
    }
}
