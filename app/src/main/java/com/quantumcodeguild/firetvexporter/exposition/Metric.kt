package com.quantumcodeguild.firetvexporter.exposition

enum class MetricType(val text: String) {
    COUNTER("counter"),
    GAUGE("gauge")
}

data class MetricSample(
    val labels: Map<String, String> = emptyMap(),
    val value: Double,
    val timestampMs: Long? = null
)

data class MetricFamily(
    val name: String,
    val help: String,
    val type: MetricType,
    val samples: List<MetricSample>
) {
    companion object {
        fun gauge(
            name: String,
            help: String,
            value: Double,
            labels: Map<String, String> = emptyMap(),
            timestampMs: Long? = null
        ): MetricFamily = MetricFamily(
            name = name,
            help = help,
            type = MetricType.GAUGE,
            samples = listOf(MetricSample(labels = labels, value = value, timestampMs = timestampMs))
        )

        fun counter(
            name: String,
            help: String,
            value: Double,
            labels: Map<String, String> = emptyMap()
        ): MetricFamily = MetricFamily(
            name = name,
            help = help,
            type = MetricType.COUNTER,
            samples = listOf(MetricSample(labels = labels, value = value, timestampMs = null))
        )
    }
}
