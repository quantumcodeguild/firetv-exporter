package com.quantumcodeguild.firetvexporter.server

import android.content.Context
import android.os.Build
import com.quantumcodeguild.firetvexporter.BuildConfig
import com.quantumcodeguild.firetvexporter.collector.CollectorRegistry
import com.quantumcodeguild.firetvexporter.config.Defaults
import com.quantumcodeguild.firetvexporter.config.ExporterConfig
import com.quantumcodeguild.firetvexporter.exposition.PrometheusWriter
import com.quantumcodeguild.firetvexporter.util.AppLog
import com.quantumcodeguild.firetvexporter.util.NetworkUtils
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class MetricsServer(
    private val appContext: Context,
    private val config: ExporterConfig,
    private val registry: CollectorRegistry,
    private val ipProvider: () -> String = { NetworkUtils.getLanIpAddress() },
    private val onBindError: ((String) -> Unit)? = null
) {
    companion object {
        private const val MAX_REQUEST_LINE_BYTES = 8 * 1024
        private const val MAX_HEADERS_BYTES = 16 * 1024
        private const val SOCKET_TIMEOUT_MS = 10_000
    }

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var workerPool: ExecutorService? = null

    private val cacheLock = Any()
    private var cachedPayload: String? = null
    private var cachedAtMs: Long = 0L

    @Volatile
    var actualPort: Int = config.port
        private set

    @Volatile
    var lastBindError: String? = null
        private set

    fun isRunning(): Boolean = running.get()

    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) {
            return true
        }
        lastBindError = null

        val socket = try {
            ServerSocket().apply {
                reuseAddress = true
                val bindAddr = InetAddress.getByName(config.bindAddress)
                bind(InetSocketAddress(bindAddr, config.port))
            }
        } catch (e: IOException) {
            val msg = "Failed to bind ${config.bindAddress}:${config.port}: ${e.message}"
            lastBindError = msg
            running.set(false)
            AppLog.e(msg, e)
            onBindError?.invoke(msg)
            return false
        } catch (e: Exception) {
            val msg = "Server start error: ${e.message}"
            lastBindError = msg
            running.set(false)
            AppLog.e(msg, e)
            onBindError?.invoke(msg)
            return false
        }

        serverSocket = socket
        actualPort = socket.localPort

        val threadCounter = AtomicInteger(1)
        workerPool = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "firetv-http-${threadCounter.getAndIncrement()}").apply {
                isDaemon = true
            }
        }

        acceptThread = Thread({
            AppLog.i("MetricsServer listening on ${config.bindAddress}:$actualPort")
            while (running.get() && !socket.isClosed) {
                try {
                    val client = socket.accept()
                    workerPool?.execute { handleClient(client) }
                } catch (_: SocketException) {
                    if (!running.get()) break
                } catch (e: IOException) {
                    if (running.get()) {
                        AppLog.w("Accept error: ${e.message}")
                    }
                }
            }
        }, "firetv-http-accept").apply {
            isDaemon = true
            start()
        }

        return true
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) {
            return
        }
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        workerPool?.shutdownNow()
        workerPool = null
        acceptThread = null
        AppLog.i("MetricsServer stopped")
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            try {
                sock.soTimeout = SOCKET_TIMEOUT_MS
                val input = BufferedInputStream(sock.getInputStream(), 4096)
                val output = sock.getOutputStream()

                val requestLine = readLineBounded(input, MAX_REQUEST_LINE_BYTES)
                if (requestLine == null) {
                    writeResponse(output, 400, "Bad Request", "text/plain; charset=utf-8", "Bad Request\n")
                    return
                }

                val parts = requestLine.split(' ')
                if (parts.size != 3 || !parts[2].startsWith("HTTP/")) {
                    writeResponse(output, 400, "Bad Request", "text/plain; charset=utf-8", "Bad Request\n")
                    return
                }

                val method = parts[0].uppercase(Locale.US)
                val rawTarget = parts[1]

                val headers = readHeadersBounded(input, MAX_HEADERS_BYTES)
                if (headers == null) {
                    writeResponse(output, 400, "Bad Request", "text/plain; charset=utf-8", "Bad Request\n")
                    return
                }

                if (method != "GET") {
                    writeResponse(
                        output = output,
                        statusCode = 405,
                        reason = "Method Not Allowed",
                        contentType = "text/plain; charset=utf-8",
                        body = "Method Not Allowed\n",
                        extraHeaders = mapOf("Allow" to "GET")
                    )
                    return
                }

                val qIdx = rawTarget.indexOf('?')
                val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
                val queryStr = if (qIdx >= 0) rawTarget.substring(qIdx + 1) else ""
                val queryParams = parseQueryParams(queryStr)

                if (path != "/healthz" && !isAuthorized(headers)) {
                    writeResponse(
                        output = output,
                        statusCode = 401,
                        reason = "Unauthorized",
                        contentType = "text/plain; charset=utf-8",
                        body = "Unauthorized\n",
                        extraHeaders = mapOf("WWW-Authenticate" to "Bearer")
                    )
                    return
                }

                routeRequest(path, queryParams, output)
            } catch (e: RequestTooLargeException) {
                try {
                    writeResponse(sock.getOutputStream(), 400, "Bad Request", "text/plain; charset=utf-8", "Request Too Large\n")
                } catch (_: Exception) {
                }
            } catch (e: MalformedRequestException) {
                try {
                    writeResponse(sock.getOutputStream(), 400, "Bad Request", "text/plain; charset=utf-8", "Bad Request\n")
                } catch (_: Exception) {
                }
            } catch (e: Exception) {
                AppLog.d("Client handler error: ${e.message}")
            }
        }
    }

    private fun routeRequest(
        path: String,
        queryParams: Map<String, String>,
        output: OutputStream
    ) {
        when (path) {
            "/healthz" -> {
                writeResponse(output, 200, "OK", "text/plain; charset=utf-8", "ok\n")
            }
            "/favicon.ico" -> {
                writeResponse(output, 204, "No Content", "text/plain; charset=utf-8", "")
            }
            "/metrics" -> {
                val filterParam = queryParams["collector"]
                val collectorFilter = if (!filterParam.isNullOrBlank()) {
                    val valid = Defaults.ALL_COLLECTORS.toSet()
                    filterParam.split(',')
                        .map { it.trim().lowercase(Locale.US) }
                        .filter { it in valid }
                        .toSet()
                } else {
                    null
                }
                val force = queryParams["force"].equals("true", ignoreCase = true)

                // Record 200 ahead of render so self-metrics reflect this scrape
                registry.stats.recordHttpStatus(200)
                val body = renderMetrics(collectorFilter, force)
                writeResponseWithoutStat(
                    output = output,
                    statusCode = 200,
                    reason = "OK",
                    contentType = "text/plain; version=0.0.4; charset=utf-8",
                    body = body
                )
            }
            "/http_sd", "/sd" -> {
                val lanIp = ipProvider()
                val model = try {
                    Build.MODEL ?: "FireTV"
                } catch (_: Throwable) {
                    "FireTV"
                }
                val json = HttpSdJson.build(
                    lanIp = lanIp,
                    port = actualPort,
                    deviceModel = model,
                    instanceLabel = config.mdnsInstanceName
                )
                writeResponse(output, 200, "OK", "application/json; charset=utf-8", json)
            }
            "/version" -> {
                val versionJson = buildVersionJson()
                writeResponse(output, 200, "OK", "application/json; charset=utf-8", versionJson)
            }
            "/" -> {
                val lanIp = ipProvider()
                val html = StatusPage.render(
                    config = config,
                    stats = registry.stats,
                    lanIp = lanIp,
                    actualPort = actualPort
                )
                writeResponse(output, 200, "OK", "text/html; charset=utf-8", html)
            }
            else -> {
                writeResponse(output, 404, "Not Found", "text/plain; charset=utf-8", "Not Found\n")
            }
        }
    }

    private fun renderMetrics(collectorFilter: Set<String>?, force: Boolean): String {
        val ttlMs = config.cacheTtlSeconds * 1000L
        if (ttlMs > 0L && collectorFilter == null) {
            synchronized(cacheLock) {
                val now = System.currentTimeMillis()
                val existing = cachedPayload
                if (!force && existing != null && (now - cachedAtMs) < ttlMs) {
                    registry.stats.incrementCacheHit()
                    return existing
                }
                registry.stats.incrementCacheMiss()
                val families = registry.collectAll(appContext, config, null)
                val rendered = PrometheusWriter.write(families, config.extraLabels)
                cachedPayload = rendered
                cachedAtMs = System.currentTimeMillis()
                return rendered
            }
        }

        synchronized(cacheLock) {
            val families = registry.collectAll(appContext, config, collectorFilter)
            return PrometheusWriter.write(families, config.extraLabels)
        }
    }

    private fun buildVersionJson(): String {
        val sdkInt = try {
            Build.VERSION.SDK_INT
        } catch (_: Throwable) {
            0
        }
        val kotlinVer = KotlinVersion.CURRENT.toString()
        val uptime = String.format(Locale.US, "%.3f", registry.stats.uptimeSeconds())
        return "{\"version\":\"${HttpSdJson.escapeJson(BuildConfig.VERSION_NAME)}\"," +
            "\"versionCode\":${BuildConfig.VERSION_CODE}," +
            "\"kotlin\":\"${HttpSdJson.escapeJson(kotlinVer)}\"," +
            "\"sdk\":$sdkInt," +
            "\"uptimeSeconds\":$uptime}\n"
    }

    private fun isAuthorized(headers: Map<String, String>): Boolean {
        val expected = config.authToken
        if (expected.isEmpty()) return true
        val authHeader = headers["authorization"] ?: return false
        val spaceIdx = authHeader.indexOf(' ')
        if (spaceIdx <= 0) return false
        val scheme = authHeader.substring(0, spaceIdx)
        if (!scheme.equals("Bearer", ignoreCase = true)) return false
        val provided = authHeader.substring(spaceIdx + 1).trim()
        return MessageDigest.isEqual(
            provided.toByteArray(Charsets.UTF_8),
            expected.toByteArray(Charsets.UTF_8)
        )
    }

    private fun writeResponse(
        output: OutputStream,
        statusCode: Int,
        reason: String,
        contentType: String,
        body: String,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        registry.stats.recordHttpStatus(statusCode)
        writeResponseWithoutStat(output, statusCode, reason, contentType, body, extraHeaders)
    }

    private fun writeResponseWithoutStat(
        output: OutputStream,
        statusCode: Int,
        reason: String,
        contentType: String,
        body: String,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val headerSb = StringBuilder(256)
        headerSb.append("HTTP/1.1 ").append(statusCode).append(' ').append(reason).append("\r\n")
        headerSb.append("Content-Type: ").append(contentType).append("\r\n")
        headerSb.append("Content-Length: ").append(bodyBytes.size).append("\r\n")
        headerSb.append("Connection: close\r\n")
        headerSb.append("Cache-Control: no-store\r\n")
        headerSb.append("X-Content-Type-Options: nosniff\r\n")
        for ((k, v) in extraHeaders) {
            headerSb.append(k).append(": ").append(v).append("\r\n")
        }
        headerSb.append("\r\n")
        output.write(headerSb.toString().toByteArray(Charsets.US_ASCII))
        if (bodyBytes.isNotEmpty() && statusCode != 204) {
            output.write(bodyBytes)
        }
        output.flush()
    }

    private fun readLineBounded(input: BufferedInputStream, maxBytes: Int): String? {
        val buf = ByteArrayOutputStream(128)
        var count = 0
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (count == 0) null else buf.toString(Charsets.US_ASCII.name()).trimEnd('\r')
            }
            if (b == '\n'.code) {
                return buf.toString(Charsets.US_ASCII.name()).trimEnd('\r')
            }
            count++
            if (count > maxBytes) {
                throw RequestTooLargeException()
            }
            buf.write(b)
        }
    }

    private fun readHeadersBounded(input: BufferedInputStream, maxTotalBytes: Int): Map<String, String>? {
        val headers = LinkedHashMap<String, String>()
        var totalBytes = 0
        while (true) {
            val remaining = maxTotalBytes - totalBytes
            if (remaining <= 0) {
                throw RequestTooLargeException()
            }
            val line = readLineBounded(input, remaining) ?: return null
            totalBytes += line.length + 2
            if (line.isEmpty()) {
                return headers
            }
            val colonIdx = line.indexOf(':')
            if (colonIdx <= 0) {
                throw MalformedRequestException()
            }
            val name = line.substring(0, colonIdx).trim().lowercase(Locale.US)
            val value = line.substring(colonIdx + 1).trim()
            headers[name] = value
        }
    }

    private fun parseQueryParams(queryStr: String): Map<String, String> {
        if (queryStr.isEmpty()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (pair in queryStr.split('&')) {
            if (pair.isEmpty()) continue
            val eqIdx = pair.indexOf('=')
            val key = if (eqIdx >= 0) pair.substring(0, eqIdx) else pair
            val value = if (eqIdx >= 0) pair.substring(eqIdx + 1) else ""
            try {
                map[URLDecoder.decode(key, "UTF-8")] = URLDecoder.decode(value, "UTF-8")
            } catch (_: Exception) {
                map[key] = value
            }
        }
        return map
    }

    private class RequestTooLargeException : RuntimeException()
    private class MalformedRequestException : RuntimeException()
}
