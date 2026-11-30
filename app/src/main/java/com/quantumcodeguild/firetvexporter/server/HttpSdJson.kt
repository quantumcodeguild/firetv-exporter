package com.quantumcodeguild.firetvexporter.server

object HttpSdJson {
    fun build(
        lanIp: String,
        port: Int,
        deviceModel: String,
        instanceLabel: String
    ): String {
        val target = "$lanIp:$port"
        val sb = StringBuilder(256)
        sb.append("[{\"targets\":[\"")
        sb.append(escapeJson(target))
        sb.append("\"],\"labels\":{\"device\":\"")
        sb.append(escapeJson(deviceModel))
        sb.append("\",\"instance_label\":\"")
        sb.append(escapeJson(instanceLabel))
        sb.append("\"}}]\n")
        return sb.toString()
    }

    fun escapeJson(value: String): String {
        val sb = StringBuilder(value.length)
        for (c in value) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (c.code < 0x20) {
                        sb.append(String.format("\\u%04x", c.code))
                    } else {
                        sb.append(c)
                    }
                }
            }
        }
        return sb.toString()
    }
}
