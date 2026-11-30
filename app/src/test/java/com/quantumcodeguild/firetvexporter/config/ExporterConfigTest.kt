package com.quantumcodeguild.firetvexporter.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

class ExporterConfigTest {

    @Test
    fun `parses properties text ignoring comments and unknown keys`() {
        val propsText = """
            # Comment line
            ! Another comment
            port = 9200
            bindAddress = 127.0.0.1
            mdnsEnabled = false
            authToken = super=secret=token
            extraLabels = room=living_room,rack=tv1
            enabledCollectors = cpu,memory,unknown_collector
            unknownKey = ignoredValue
            malformedLineWithoutEquals
        """.trimIndent()

        val map = ExporterConfig.parsePropertiesText(propsText)
        val (cfg, overridden) = ExporterConfig.applyOverrides(ExporterConfig(), map)

        assertEquals(9200, cfg.port)
        assertEquals("127.0.0.1", cfg.bindAddress)
        assertFalse(cfg.mdnsEnabled)
        assertEquals("super=secret=token", cfg.authToken)
        assertEquals(mapOf("room" to "living_room", "rack" to "tv1"), cfg.extraLabels)
        assertEquals(setOf("cpu", "memory"), cfg.enabledCollectors)
        assertFalse("unknownKey" in overridden)
    }

    @Test
    fun `properties file overrides defaults and masks authToken in toString`(@TempDir tempDir: Path) {
        val propFile = File(tempDir.toFile(), "exporter.properties")
        propFile.writeText(
            """
            port=9155
            authToken=my-secret-bearer
            cacheTtlSeconds=15
            """.trimIndent()
        )

        val cfg = ExporterConfig.load(prefs = null, propertiesFile = propFile)
        assertEquals(9155, cfg.port)
        assertEquals(15, cfg.cacheTtlSeconds)
        assertEquals("my-secret-bearer", cfg.authToken)

        val rendered = cfg.toString()
        assertFalse(rendered.contains("my-secret-bearer"))
        assertTrue(rendered.contains("***REDACTED***"))
    }
}
