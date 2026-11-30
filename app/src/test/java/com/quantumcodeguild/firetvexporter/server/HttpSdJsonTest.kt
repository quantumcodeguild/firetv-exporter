package com.quantumcodeguild.firetvexporter.server

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HttpSdJsonTest {

    @Test
    fun `produces valid single-target JSON array with current IP`() {
        val json = HttpSdJson.build(
            lanIp = "192.168.1.42",
            port = 9100,
            deviceModel = "AFTMM",
            instanceLabel = "Living Room FireTV"
        )
        assertEquals(
            "[{\"targets\":[\"192.168.1.42:9100\"],\"labels\":{\"device\":\"AFTMM\",\"instance_label\":\"Living Room FireTV\"}}]\n",
            json
        )
    }

    @Test
    fun `escapes quotes and backslashes in labels`() {
        val json = HttpSdJson.build(
            lanIp = "10.0.0.5",
            port = 9200,
            deviceModel = "Model\"X\\",
            instanceLabel = "Name\n1"
        )
        assertTrue(json.contains("\"device\":\"Model\\\"X\\\\\""))
        assertTrue(json.contains("\"instance_label\":\"Name\\n1\""))
    }
}
