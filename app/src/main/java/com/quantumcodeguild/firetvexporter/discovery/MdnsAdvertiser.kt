package com.quantumcodeguild.firetvexporter.discovery

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import com.quantumcodeguild.firetvexporter.BuildConfig
import com.quantumcodeguild.firetvexporter.config.ExporterConfig
import com.quantumcodeguild.firetvexporter.util.AppLog
import com.quantumcodeguild.firetvexporter.util.NetworkUtils
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo

class MdnsAdvertiser(
    private val context: Context
) {
    private val active = AtomicBoolean(false)
    private val lock = Any()
    private var jmdns: JmDNS? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var workerThread: Thread? = null

    fun start(config: ExporterConfig, port: Int) {
        if (!config.mdnsEnabled) {
            AppLog.i("mDNS advertisement disabled by configuration")
            return
        }
        if (!active.compareAndSet(false, true)) {
            return
        }

        workerThread = Thread({
            synchronized(lock) {
                if (!active.get()) return@synchronized
                acquireMulticastLock()
                try {
                    val ipStr = NetworkUtils.getLanIpAddress()
                    val addr = InetAddress.getByName(ipStr)
                    val dns = JmDNS.create(addr, config.mdnsInstanceName.replace(' ', '-'))
                    jmdns = dns

                    val model = try {
                        Build.MODEL ?: "FireTV"
                    } catch (_: Throwable) {
                        "FireTV"
                    }

                    val txtProps = mapOf(
                        "path" to "/metrics",
                        "sd" to "/http_sd",
                        "model" to model,
                        "version" to BuildConfig.VERSION_NAME,
                        "device" to config.mdnsInstanceName
                    )
                    val primaryService = ServiceInfo.create(
                        "_firetv-exporter._tcp.local.",
                        config.mdnsInstanceName,
                        port,
                        0,
                        0,
                        txtProps
                    )
                    dns.registerService(primaryService)
                    AppLog.i("mDNS registered _firetv-exporter._tcp.local. as '${config.mdnsInstanceName}' on $ipStr:$port")

                    try {
                        val promService = ServiceInfo.create(
                            "_prometheus-http._tcp.local.",
                            config.mdnsInstanceName,
                            port,
                            0,
                            0,
                            mapOf("path" to "/metrics")
                        )
                        dns.registerService(promService)
                        AppLog.i("mDNS registered _prometheus-http._tcp.local. on $ipStr:$port")
                    } catch (t: Throwable) {
                        AppLog.d("mDNS _prometheus-http._tcp.local. registration skipped: ${t.message}")
                    }
                } catch (t: Throwable) {
                    AppLog.w("mDNS advertisement failed (best-effort, continuing): ${t.message}")
                    cleanupInternal()
                    active.set(false)
                }
            }
        }, "firetv-mdns-start").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        active.set(false)
        Thread({
            synchronized(lock) {
                cleanupInternal()
            }
        }, "firetv-mdns-stop").apply {
            isDaemon = true
            start()
        }
    }

    private fun acquireMulticastLock() {
        try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wm != null) {
                val mLock = wm.createMulticastLock("FireTvExporterMdns")
                mLock.setReferenceCounted(false)
                mLock.acquire()
                multicastLock = mLock
            }
        } catch (t: Throwable) {
            AppLog.d("MulticastLock unavailable: ${t.message}")
            multicastLock = null
        }
    }

    private fun cleanupInternal() {
        try {
            jmdns?.unregisterAllServices()
        } catch (_: Throwable) {
        }
        try {
            jmdns?.close()
        } catch (_: Throwable) {
        }
        jmdns = null

        try {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        } catch (_: Throwable) {
        }
        multicastLock = null
    }
}
