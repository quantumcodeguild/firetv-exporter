package com.quantumcodeguild.firetvexporter.collector

import android.os.StatFs
import android.system.Os
import com.quantumcodeguild.firetvexporter.exposition.MetricFamily
import com.quantumcodeguild.firetvexporter.exposition.MetricSample
import com.quantumcodeguild.firetvexporter.exposition.MetricType
import com.quantumcodeguild.firetvexporter.util.AppLog
import java.io.File

class StorageCollector : Collector {
    override fun name(): String = "storage"

    override fun collect(ctx: CollectorContext): List<MetricFamily> {
        val byteSamples = mutableListOf<MetricSample>()
        val fileSamples = mutableListOf<MetricSample>()

        for (mount in ctx.config.storageMounts) {
            try {
                val dir = File(mount)
                if (!dir.exists()) continue

                val stat = StatFs(mount)
                val totalBytes = stat.totalBytes
                val freeBytes = stat.freeBytes
                val availBytes = stat.availableBytes

                byteSamples.add(MetricSample(mapOf("mount" to mount, "type" to "total"), totalBytes.toDouble()))
                byteSamples.add(MetricSample(mapOf("mount" to mount, "type" to "free"), freeBytes.toDouble()))
                byteSamples.add(MetricSample(mapOf("mount" to mount, "type" to "available"), availBytes.toDouble()))

                val (totalFiles, freeFiles) = readInodeCounts(mount, stat)
                fileSamples.add(MetricSample(mapOf("mount" to mount, "type" to "total"), totalFiles.toDouble()))
                fileSamples.add(MetricSample(mapOf("mount" to mount, "type" to "free"), freeFiles.toDouble()))
            } catch (e: Exception) {
                AppLog.d("StorageCollector skipped mount $mount: ${e.message}")
            }
        }

        val families = mutableListOf<MetricFamily>()
        if (byteSamples.isNotEmpty()) {
            families.add(
                MetricFamily(
                    name = "firetv_storage_bytes",
                    help = "Filesystem storage capacity and usage in bytes.",
                    type = MetricType.GAUGE,
                    samples = byteSamples
                )
            )
        }
        if (fileSamples.isNotEmpty()) {
            families.add(
                MetricFamily(
                    name = "firetv_storage_files",
                    help = "Filesystem file nodes (inodes) or blocks total and free.",
                    type = MetricType.GAUGE,
                    samples = fileSamples
                )
            )
        }
        return families
    }

    private fun readInodeCounts(mount: String, fallbackStat: StatFs): Pair<Long, Long> {
        return try {
            val vfs = Os.statvfs(mount)
            if (vfs.f_files > 0L) {
                vfs.f_files to vfs.f_ffree
            } else {
                fallbackStat.blockCountLong to fallbackStat.freeBlocksLong
            }
        } catch (_: Throwable) {
            fallbackStat.blockCountLong to fallbackStat.freeBlocksLong
        }
    }
}
