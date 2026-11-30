package com.quantumcodeguild.firetvexporter

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quantumcodeguild.firetvexporter.collector.AppsCollector
import com.quantumcodeguild.firetvexporter.collector.CollectorContext
import com.quantumcodeguild.firetvexporter.collector.CollectorRegistry
import com.quantumcodeguild.firetvexporter.collector.ExporterStats
import com.quantumcodeguild.firetvexporter.collector.StorageCollector
import com.quantumcodeguild.firetvexporter.config.ExporterConfig
import com.quantumcodeguild.firetvexporter.discovery.MdnsAdvertiser
import com.quantumcodeguild.firetvexporter.server.MetricsServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

@RunWith(AndroidJUnit4::class)
class ExporterInstrumentationTest {

    @Test
    fun appsCollectorReturnsInstalledPackagesIncludingSelf() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val collector = AppsCollector()
        val ctx = CollectorContext(context, ExporterConfig(), ExporterStats())

        val families = collector.collect(ctx)
        val totalFamily = families.first { it.name == "firetv_apps_installed_total" }
        assertTrue(totalFamily.samples.first().value >= 1.0)

        val appInfoFamily = families.first { it.name == "firetv_app_info" }
        assertTrue(appInfoFamily.samples.any { it.labels["package"] == context.packageName })
    }

    @Test
    fun storageCollectorReturnsPositiveTotalForConfiguredMount() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val collector = StorageCollector()
        val config = ExporterConfig(storageMounts = listOf("/data"))
        val ctx = CollectorContext(context, config, ExporterStats())

        val families = collector.collect(ctx)
        val bytesFamily = families.first { it.name == "firetv_storage_bytes" }
        val totalSample = bytesFamily.samples.first {
            it.labels["mount"] == "/data" && it.labels["type"] == "total"
        }
        assertTrue(totalSample.value > 0.0)
    }

    @Test
    fun metricsServerServesHealthzMetricsAndEnforcesAuth() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val config = ExporterConfig(
            port = 0,
            bindAddress = "127.0.0.1",
            authToken = "test-token-123"
        )
        val registry = CollectorRegistry.createDefault()
        val server = MetricsServer(context, config, registry, ipProvider = { "127.0.0.1" })

        assertTrue(server.start())
        try {
            val port = server.actualPort
            assertTrue(port > 0)

            // /healthz never requires auth
            val healthConn = URL("http://127.0.0.1:$port/healthz").openConnection() as HttpURLConnection
            assertEquals(200, healthConn.responseCode)
            val healthBody = healthConn.inputStream.bufferedReader().readText()
            assertEquals("ok\n", healthBody)
            healthConn.disconnect()

            // /metrics without auth returns 401
            val unauthConn = URL("http://127.0.0.1:$port/metrics").openConnection() as HttpURLConnection
            assertEquals(401, unauthConn.responseCode)
            unauthConn.disconnect()

            // /metrics with valid bearer token returns 200 and contains firetv_exporter_info
            val authConn = (URL("http://127.0.0.1:$port/metrics").openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer test-token-123")
            }
            assertEquals(200, authConn.responseCode)
            val metricsBody = authConn.inputStream.bufferedReader().readText()
            assertTrue(metricsBody.contains("firetv_exporter_info"))
            authConn.disconnect()
        } finally {
            server.stop()
        }
    }

    @Test
    fun mdnsAdvertiserDoesNotCrashOnStartStop() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val advertiser = MdnsAdvertiser(context)
        advertiser.start(ExporterConfig(mdnsEnabled = true), 9100)
        Thread.sleep(200)
        advertiser.stop()
    }

    @Test
    fun exporterConfigPropertiesOverrideSharedPreferences() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("test_exporter_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().putInt(ExporterConfig.KEY_PORT, 9111).apply()

        val propFile = File(context.cacheDir, "test_exporter.properties")
        propFile.writeText("port=9222\n")
        try {
            val loaded = ExporterConfig.load(prefs, propFile)
            assertEquals(9222, loaded.port)
        } finally {
            propFile.delete()
            prefs.edit().clear().apply()
        }
    }
}
