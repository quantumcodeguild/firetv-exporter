package com.quantumcodeguild.firetvexporter.exposition

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PrometheusWriterTest {

    @Test
    fun `emits HELP and TYPE before samples and appends _total to counters`() {
        val counter = MetricFamily(
            name = "firetv_requests",
            help = "Total requests",
            type = MetricType.COUNTER,
            samples = listOf(MetricSample(mapOf("code" to "200"), 5.0))
        )
        val out = PrometheusWriter.write(listOf(counter))
        val expected = """
            # HELP firetv_requests_total Total requests
            # TYPE firetv_requests_total counter
            firetv_requests_total{code="200"} 5

        """.trimIndent()
        assertEquals(expected, out)
    }

    @Test
    fun `sanitizes metric names and label names and escapes label values`() {
        val family = MetricFamily(
            name = "9bad-metric.name",
            help = "Line1\nLine2\\end",
            type = MetricType.GAUGE,
            samples = listOf(
                MetricSample(
                    labels = mapOf("1bad-key" to "val\"with\\slash\nnewline"),
                    value = 42.5
                )
            )
        )
        val out = PrometheusWriter.write(listOf(family))
        assertTrue(out.contains("# HELP _bad_metric_name Line1\\nLine2\\\\end"))
        assertTrue(out.contains("# TYPE _bad_metric_name gauge"))
        assertTrue(out.contains("_bad_metric_name{_bad_key=\"val\\\"with\\\\slash\\nnewline\"} 42.5"))
    }

    @Test
    fun `sorts families and samples deterministically and applies global labels with lower precedence`() {
        val fB = MetricFamily(
            name = "firetv_b",
            help = "Metric B",
            type = MetricType.GAUGE,
            samples = listOf(
                MetricSample(mapOf("zone" to "z2"), 2.0),
                MetricSample(mapOf("zone" to "z1", "room" to "override"), 1.0)
            )
        )
        val fA = MetricFamily(
            name = "firetv_a",
            help = "Metric A",
            type = MetricType.GAUGE,
            samples = listOf(MetricSample(emptyMap(), 3.0))
        )
        val out = PrometheusWriter.write(
            families = listOf(fB, fA),
            globalLabels = mapOf("room" to "living_room", "env" to "home")
        )

        val expected = """
            # HELP firetv_a Metric A
            # TYPE firetv_a gauge
            firetv_a{env="home",room="living_room"} 3
            # HELP firetv_b Metric B
            # TYPE firetv_b gauge
            firetv_b{env="home",room="living_room",zone="z2"} 2
            firetv_b{env="home",room="override",zone="z1"} 1

        """.trimIndent()
        assertEquals(expected, out)
    }

    @Test
    fun `omits NaN and Infinite samples cleanly`() {
        val family = MetricFamily(
            name = "firetv_temp",
            help = "Temperature",
            type = MetricType.GAUGE,
            samples = listOf(
                MetricSample(mapOf("sensor" to "bad"), Double.NaN),
                MetricSample(mapOf("sensor" to "inf"), Double.POSITIVE_INFINITY),
                MetricSample(mapOf("sensor" to "ok"), 36.25)
            )
        )
        val out = PrometheusWriter.write(listOf(family))
        assertFalse(out.contains("bad"))
        assertFalse(out.contains("inf"))
        assertTrue(out.contains("firetv_temp{sensor=\"ok\"} 36.25"))
    }
}
