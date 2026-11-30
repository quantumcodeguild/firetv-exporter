package com.quantumcodeguild.firetvexporter.util

import android.util.Log
import com.quantumcodeguild.firetvexporter.config.Defaults
import java.security.MessageDigest

object AppLog {
    fun d(message: String) {
        try {
            Log.d(Defaults.LOG_TAG, message)
        } catch (_: Throwable) {
            // Ignored in JVM unit tests where android.util.Log is unmocked
        }
    }

    fun i(message: String) {
        try {
            Log.i(Defaults.LOG_TAG, message)
        } catch (_: Throwable) {
        }
    }

    fun w(message: String, tr: Throwable? = null) {
        try {
            if (tr != null) {
                Log.w(Defaults.LOG_TAG, message, tr)
            } else {
                Log.w(Defaults.LOG_TAG, message)
            }
        } catch (_: Throwable) {
        }
    }

    fun e(message: String, tr: Throwable? = null) {
        try {
            if (tr != null) {
                Log.e(Defaults.LOG_TAG, message, tr)
            } else {
                Log.e(Defaults.LOG_TAG, message)
            }
        } catch (_: Throwable) {
        }
    }

    fun maskSecret(value: String): String {
        return if (value.isEmpty()) "" else "***REDACTED***"
    }

    fun sha256Hex16(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        val hex = StringBuilder(16)
        for (i in 0 until 8) {
            val b = digest[i].toInt() and 0xFF
            if (b < 0x10) hex.append('0')
            hex.append(Integer.toHexString(b))
        }
        return hex.toString()
    }
}
