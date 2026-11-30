package com.quantumcodeguild.firetvexporter.util

object UnitConverters {
    fun jiffiesToSeconds(jiffies: Long, clockTicksPerSecond: Long = 100L): Double {
        val tck = if (clockTicksPerSecond > 0L) clockTicksPerSecond else 100L
        return jiffies.toDouble() / tck.toDouble()
    }

    fun kibToBytes(kib: Long): Long {
        return kib * 1024L
    }

    fun millidegreesToCelsius(milliC: Double): Double {
        return milliC / 1000.0
    }

    fun millisToSeconds(millis: Long): Double {
        return millis.toDouble() / 1000.0
    }
}
