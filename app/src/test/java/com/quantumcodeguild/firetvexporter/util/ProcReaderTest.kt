package com.quantumcodeguild.firetvexporter.util

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

class ProcReaderTest {

    @Test
    fun `parses proc stat per-core with guest fields`() {
        val fixture = """
            cpu  100 20 30 400 10 5 6 7 8 9
            cpu0 50 10 15 200 5 2 3 4 4 5
            cpu1 50 10 15 200 5 3 3 3 4 4
            intr 12345
        """.trimIndent()

        val entries = ProcReader.parseProcStat(fixture, clockTicksPerSecond = 100L)
        assertEquals(2, entries.size)
        assertEquals("0", entries[0].core)
        assertEquals(0.5, entries[0].modes["user"]!!, 1e-6)
        assertEquals(0.04, entries[0].modes["guest"]!!, 1e-6)
        assertEquals(0.05, entries[0].modes["guest_nice"]!!, 1e-6)
        assertEquals("1", entries[1].core)
        assertEquals(2.0, entries[1].modes["idle"]!!, 1e-6)
    }

    @Test
    fun `parses proc stat aggregate fallback when per-core lines absent`() {
        val fixture = "cpu  200 0 100 700 0 0 0 0\n"
        val entries = ProcReader.parseProcStat(fixture, clockTicksPerSecond = 100L)
        assertEquals(1, entries.size)
        assertEquals("all", entries[0].core)
        assertEquals(2.0, entries[0].modes["user"]!!, 1e-6)
        assertEquals(1.0, entries[0].modes["system"]!!, 1e-6)
    }

    @Test
    fun `parses proc meminfo into bytes`() {
        val fixture = """
            MemTotal:        2048000 kB
            MemFree:          128000 kB
            MemAvailable:    1024000 kB
            Buffers:           16000 kB
            Cached:           512000 kB
            SwapCached:            0 kB
            SReclaimable:      32000 kB
            Shmem:              8000 kB
            SwapTotal:        512000 kB
            SwapFree:         256000 kB
        """.trimIndent()

        val map = ProcReader.parseMemInfo(fixture)
        assertEquals(2048000L * 1024L, map["MemTotal"])
        assertEquals(1024000L * 1024L, map["MemAvailable"])
        assertEquals(32000L * 1024L, map["SReclaimable"])
        assertEquals(8000L * 1024L, map["Shmem"])
        assertEquals(false, map.containsKey("SwapCached"))
    }

    @Test
    fun `parses proc loadavg and proc uptime and thermal temp`() {
        val load = ProcReader.parseLoadAvg("0.42 0.75 1.10 2/345 6789\n")
        assertNotNull(load)
        assertEquals(0.42, load!!.load1, 1e-6)
        assertEquals(0.75, load.load5, 1e-6)
        assertEquals(1.10, load.load15, 1e-6)

        val uptime = ProcReader.parseUptime("12345.67 45678.90\n")
        assertNotNull(uptime)
        assertEquals(12345.67, uptime!!, 1e-6)

        val temp = ProcReader.parseThermalTempCelsius("48500\n")
        assertNotNull(temp)
        assertEquals(48.5, temp!!, 1e-6)
    }

    @Test
    fun `handles malformed and truncated input without throwing`() {
        assertTrue(ProcReader.parseProcStat("cpu broken\ngarbage").isEmpty())
        assertNull(ProcReader.parseLoadAvg("0.42"))
        assertNull(ProcReader.parseLoadAvg("NaN 1.0 2.0"))
        assertNull(ProcReader.parseUptime("not_a_number"))
        assertNull(ProcReader.parseUptime("-10.0"))
        assertNull(ProcReader.parseThermalTempCelsius("abc"))
        assertNull(ProcReader.parseThermalTempCelsius(""))
        assertTrue(ProcReader.parseMemInfo("MemTotal: broken\nJustAColon:").isEmpty())
        assertNull(ProcReader.parseCpuInfoCores("no processors here"))
    }

    @Test
    fun `readTextFile enforces maxBytes cap`(@TempDir tempDir: Path) {
        val f = File(tempDir.toFile(), "big.txt")
        f.writeText("A".repeat(1024))
        val read = ProcReader.readTextFile(f, maxBytes = 128)
        assertNotNull(read)
        assertEquals(128, read!!.length)
    }
}
