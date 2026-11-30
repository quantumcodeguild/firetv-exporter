package com.quantumcodeguild.firetvexporter.server

import android.os.Build
import com.quantumcodeguild.firetvexporter.BuildConfig
import com.quantumcodeguild.firetvexporter.collector.ExporterStats
import com.quantumcodeguild.firetvexporter.config.ExporterConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object StatusPage {
    fun render(
        config: ExporterConfig,
        stats: ExporterStats,
        lanIp: String,
        actualPort: Int
    ): String {
        val lastScrapeStr = if (stats.lastScrapeTimeMillis > 0L) {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("UTC")
            fmt.format(Date(stats.lastScrapeTimeMillis))
        } else {
            "Never"
        }

        val labelsStr = if (config.extraLabels.isEmpty()) {
            "(none)"
        } else {
            config.extraLabels.entries.joinToString(", ") { "${it.key}=${it.value}" }
        }

        val collectorsStr = config.enabledCollectors.sorted().joinToString(", ")
        val deviceModel = try {
            "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})"
        } catch (_: Throwable) {
            "Fire TV"
        }

        val snippet = """
scrape_configs:
  - job_name: firetv
    http_sd_configs:
      - url: http://$lanIp:$actualPort/http_sd
    relabel_configs:
      - source_labels: [__address__]
        target_label: instance
        """.trimIndent()

        return """
<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>FireTV Prometheus Exporter</title>
  <style>
    body { font-family: system-ui, -apple-system, sans-serif; background: #101418; color: #e6edf3; margin: 24px; line-height: 1.5; }
    .card { background: #161b22; border: 1px solid #30363d; border-radius: 8px; padding: 16px 20px; max-width: 820px; margin-bottom: 16px; }
    h1 { margin-top: 0; font-size: 1.5rem; color: #58a6ff; }
    h2 { margin-top: 0; font-size: 1.1rem; color: #79c0ff; }
    a { color: #58a6ff; text-decoration: none; margin-right: 16px; }
    a:hover { text-decoration: underline; }
    table { width: 100%; border-collapse: collapse; }
    th, td { text-align: left; padding: 6px 8px; border-bottom: 1px solid #21262d; }
    th { color: #8b949e; width: 200px; font-weight: 600; }
    pre { background: #0d1117; border: 1px solid #30363d; padding: 12px; border-radius: 6px; overflow-x: auto; font-size: 0.9rem; }
  </style>
</head>
<body>
  <div class="card">
    <h1>FireTV Prometheus Exporter</h1>
    <p>
      <a href="/metrics">/metrics</a>
      <a href="/http_sd">/http_sd</a>
      <a href="/healthz">/healthz</a>
      <a href="/version">/version</a>
    </p>
  </div>
  <div class="card">
    <h2>Exporter Status</h2>
    <table>
      <tr><th>Version</th><td>${esc(BuildConfig.VERSION_NAME)} (${BuildConfig.VERSION_CODE})</td></tr>
      <tr><th>Device</th><td>${esc(deviceModel)}</td></tr>
      <tr><th>Listen Address</th><td>${esc("${config.bindAddress}:$actualPort")} (LAN: ${esc("$lanIp:$actualPort")})</td></tr>
      <tr><th>mDNS Name</th><td>${esc(config.mdnsInstanceName)} (enabled=${config.mdnsEnabled})</td></tr>
      <tr><th>Global Labels</th><td>${esc(labelsStr)}</td></tr>
      <tr><th>Enabled Collectors</th><td>${esc(collectorsStr)}</td></tr>
      <tr><th>Last Scrape</th><td>${esc(lastScrapeStr)} (${String.format(Locale.US, "%.3fs", stats.lastScrapeDurationSeconds)})</td></tr>
      <tr><th>Last Error</th><td>${esc(stats.lastErrorMessage ?: "None")}</td></tr>
    </table>
  </div>
  <div class="card">
    <h2>Prometheus Configuration (HTTP SD)</h2>
    <pre>${esc(snippet)}</pre>
  </div>
</body>
</html>
        """.trimIndent()
    }

    private fun esc(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) {
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&#39;")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }
}
