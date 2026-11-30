package com.quantumcodeguild.firetvexporter.service

import java.util.concurrent.CopyOnWriteArraySet

data class ExporterStatusSnapshot(
    val isRunning: Boolean = false,
    val lanIp: String = "127.0.0.1",
    val port: Int = 9100,
    val lastScrapeTimeMillis: Long = 0L,
    val lastError: String? = null
)

object ExporterState {
    @Volatile
    var snapshot: ExporterStatusSnapshot = ExporterStatusSnapshot()
        private set

    private val listeners = CopyOnWriteArraySet<(ExporterStatusSnapshot) -> Unit>()

    fun update(newSnapshot: ExporterStatusSnapshot) {
        snapshot = newSnapshot
        for (listener in listeners) {
            try {
                listener(newSnapshot)
            } catch (_: Throwable) {
            }
        }
    }

    fun addListener(listener: (ExporterStatusSnapshot) -> Unit) {
        listeners.add(listener)
        listener(snapshot)
    }

    fun removeListener(listener: (ExporterStatusSnapshot) -> Unit) {
        listeners.remove(listener)
    }
}
