package com.quantumcodeguild.firetvexporter.collector

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import com.quantumcodeguild.firetvexporter.exposition.MetricFamily

class DisplayCollector : Collector {
    override fun name(): String = "display"

    @Suppress("DEPRECATION")
    override fun collect(ctx: CollectorContext): List<MetricFamily> {
        val families = mutableListOf<MetricFamily>()
        val context = ctx.appContext

        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager

        var widthPx: Int? = null
        var heightPx: Int? = null
        var densityDpi: Int? = null
        var refreshRateHz: Double? = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            try {
                val bounds = wm.currentWindowMetrics.bounds
                widthPx = bounds.width()
                heightPx = bounds.height()
            } catch (_: Exception) {
            }
        }

        val defaultDisplay: Display? = try {
            dm?.getDisplay(Display.DEFAULT_DISPLAY) ?: wm?.defaultDisplay
        } catch (_: Exception) {
            null
        }

        if ((widthPx == null || heightPx == null || densityDpi == null) && defaultDisplay != null) {
            try {
                val metrics = DisplayMetrics()
                defaultDisplay.getRealMetrics(metrics)
                if (widthPx == null) widthPx = metrics.widthPixels
                if (heightPx == null) heightPx = metrics.heightPixels
                densityDpi = metrics.densityDpi
            } catch (_: Exception) {
            }
        }

        if (densityDpi == null) {
            try {
                densityDpi = context.resources.displayMetrics.densityDpi
            } catch (_: Exception) {
            }
        }

        if (defaultDisplay != null) {
            try {
                val rate = defaultDisplay.refreshRate.toDouble()
                if (rate.isFinite() && rate > 0.0) {
                    refreshRateHz = rate
                }
            } catch (_: Exception) {
            }
        }

        if (widthPx != null && widthPx > 0) {
            families.add(
                MetricFamily.gauge(
                    name = "firetv_display_width_pixels",
                    help = "Display width in pixels.",
                    value = widthPx.toDouble()
                )
            )
        }
        if (heightPx != null && heightPx > 0) {
            families.add(
                MetricFamily.gauge(
                    name = "firetv_display_height_pixels",
                    help = "Display height in pixels.",
                    value = heightPx.toDouble()
                )
            )
        }
        if (refreshRateHz != null) {
            families.add(
                MetricFamily.gauge(
                    name = "firetv_display_refresh_rate_hz",
                    help = "Display refresh rate in Hertz.",
                    value = refreshRateHz
                )
            )
        }
        if (densityDpi != null && densityDpi > 0) {
            families.add(
                MetricFamily.gauge(
                    name = "firetv_display_density_dpi",
                    help = "Display density in DPI.",
                    value = densityDpi.toDouble()
                )
            )
        }

        val hdmiConnected = checkHdmiConnected(context)
        if (hdmiConnected != null) {
            families.add(
                MetricFamily.gauge(
                    name = "firetv_hdmi_connected",
                    help = "Whether an HDMI CEC playback/TV connection is reported (1=connected, 0=disconnected).",
                    value = if (hdmiConnected) 1.0 else 0.0
                )
            )
        }

        return families
    }

    @android.annotation.SuppressLint("WrongConstant")
    private fun checkHdmiConnected(context: Context): Boolean? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return try {
            val hdmiManager = context.getSystemService("hdmi_control") ?: return null
            val cls = hdmiManager.javaClass
            val getPlaybackClient = cls.methods.firstOrNull { it.name == "getPlaybackClient" && it.parameterCount == 0 }
            val playbackClient = getPlaybackClient?.invoke(hdmiManager)
            if (playbackClient != null) {
                return true
            }
            val getConnectedDevices = cls.methods.firstOrNull { it.name == "getConnectedDevices" && it.parameterCount == 0 }
            val devices = getConnectedDevices?.invoke(hdmiManager) as? Collection<*>
            if (devices != null) {
                return devices.isNotEmpty()
            }
            null
        } catch (_: Throwable) {
            null
        }
    }
}
