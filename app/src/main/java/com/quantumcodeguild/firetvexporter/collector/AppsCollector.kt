package com.quantumcodeguild.firetvexporter.collector

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.quantumcodeguild.firetvexporter.exposition.MetricFamily
import com.quantumcodeguild.firetvexporter.exposition.MetricSample
import com.quantumcodeguild.firetvexporter.exposition.MetricType
import com.quantumcodeguild.firetvexporter.util.AppLog

class AppsCollector : Collector {
    override fun name(): String = "apps"

    @Suppress("DEPRECATION")
    override fun collect(ctx: CollectorContext): List<MetricFamily> {
        val pm = ctx.appContext.packageManager
        val packages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0L))
        } else {
            pm.getInstalledPackages(0)
        }

        val families = mutableListOf<MetricFamily>()
        families.add(
            MetricFamily.gauge(
                name = "firetv_apps_installed_total",
                help = "Total number of installed packages visible to the exporter.",
                value = packages.size.toDouble()
            )
        )

        val installerCounts = LinkedHashMap<String, Int>()
        val detailedSamples = mutableListOf<MetricSample>()
        val includeDetailed = ctx.config.appsDetailed

        for (pkg in packages) {
            try {
                val pkgName = pkg.packageName ?: continue
                val installer = resolveInstaller(pm, pkgName)
                installerCounts[installer] = (installerCounts[installer] ?: 0) + 1

                if (includeDetailed) {
                    val appInfo = pkg.applicationInfo
                    val versionName = (pkg.versionName ?: "").take(64)
                    val versionCode = PackageInfoCompat.getLongVersionCode(pkg).toString()
                    val isSystem = if (appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0) "true" else "false"
                    val isEnabled = (appInfo?.enabled ?: true).toString()
                    val targetSdk = (appInfo?.targetSdkVersion ?: 0).toString()
                    val firstInstallSec = (pkg.firstInstallTime / 1000L).toString()
                    val lastUpdateSec = (pkg.lastUpdateTime / 1000L).toString()

                    detailedSamples.add(
                        MetricSample(
                            labels = linkedMapOf(
                                "package" to pkgName,
                                "version_name" to versionName,
                                "version_code" to versionCode,
                                "installer" to installer,
                                "is_system" to isSystem,
                                "is_enabled" to isEnabled,
                                "target_sdk" to targetSdk,
                                "first_install_seconds" to firstInstallSec,
                                "last_update_seconds" to lastUpdateSec
                            ),
                            value = 1.0
                        )
                    )
                }
            } catch (e: PackageManager.NameNotFoundException) {
                AppLog.d("AppsCollector package disappeared: ${e.message}")
            } catch (e: SecurityException) {
                AppLog.d("AppsCollector permission error for package: ${e.message}")
            }
        }

        if (installerCounts.isNotEmpty()) {
            families.add(
                MetricFamily(
                    name = "firetv_apps_by_installer",
                    help = "Number of installed packages grouped by installer package name.",
                    type = MetricType.GAUGE,
                    samples = installerCounts.map { (installer, count) ->
                        MetricSample(labels = mapOf("installer" to installer), value = count.toDouble())
                    }
                )
            )
        }

        if (includeDetailed && detailedSamples.isNotEmpty()) {
            families.add(
                MetricFamily(
                    name = "firetv_app_info",
                    help = "Detailed metadata for each installed application.",
                    type = MetricType.GAUGE,
                    samples = detailedSamples
                )
            )
        }

        return families
    }

    @Suppress("DEPRECATION")
    private fun resolveInstaller(pm: PackageManager, packageName: String): String {
        return try {
            val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pm.getInstallSourceInfo(packageName).installingPackageName
            } else {
                pm.getInstallerPackageName(packageName)
            }
            if (raw.isNullOrBlank()) "null" else raw
        } catch (_: PackageManager.NameNotFoundException) {
            "null"
        } catch (_: SecurityException) {
            "null"
        } catch (_: Exception) {
            "null"
        }
    }
}
