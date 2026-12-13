package com.genieacs.client.data.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max

class SpeedTestEngine(
    private val baseUrl: String,
    customClient: OkHttpClient? = null
) {
    interface SpeedTestListener {
        fun onPingProgress(attempt: Int, total: Int, currentPingMs: Long)
        fun onPingComplete(avgPingMs: Long, jitterMs: Long, packetLossPct: Int)
        fun onDownloadProgress(currentMbps: Float, peakMbps: Float, totalBytes: Long)
        fun onDownloadComplete(finalMbps: Float)
        fun onUploadProgress(currentMbps: Float, peakMbps: Float, totalBytes: Long)
        fun onUploadComplete(finalMbps: Float)
        fun onError(phase: String, message: String)
    }

    private val client: OkHttpClient = customClient ?: OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var isCancelled = false

    fun cancel() {
        isCancelled = true
        client.dispatcher.cancelAll()
    }

    suspend fun executeFullTest(listener: SpeedTestListener) = withContext(Dispatchers.IO) {
        isCancelled = false
        val cleanBase = baseUrl.trimEnd('/')

        // ==========================================
        // 1. PING & JITTER PHASE
        // ==========================================
        val pingResults = mutableListOf<Long>()
        var failedPings = 0
        val totalPingAttempts = 6

        for (i in 1..totalPingAttempts) {
            if (isCancelled) return@withContext

            val pingUrl = "$cleanBase/speedtest/ping"
            val startNs = System.nanoTime()
            try {
                val req = Request.Builder()
                    .url(pingUrl)
                    .header("Cache-Control", "no-cache")
                    .build()

                client.newCall(req).execute().use { resp ->
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                    if (resp.isSuccessful) {
                        pingResults.add(max(1L, elapsedMs))
                        listener.onPingProgress(i, totalPingAttempts, elapsedMs)
                    } else {
                        failedPings++
                    }
                }
            } catch (e: Exception) {
                if (isCancelled) return@withContext
                failedPings++
            }
            kotlinx.coroutines.delay(100)
        }

        if (pingResults.isEmpty()) {
            val host = try { java.net.URI(cleanBase).host } catch (_: Exception) { null }
            if (!host.isNullOrBlank()) {
                val socketStart = System.nanoTime()
                try {
                    java.net.Socket().use { sock ->
                        val port = try {
                            val p = java.net.URI(cleanBase).port
                            if (p > 0) p else (if (cleanBase.startsWith("https")) 443 else 80)
                        } catch (_: Exception) { 80 }
                        sock.connect(java.net.InetSocketAddress(host, port), 2000)
                        val elapsed = (System.nanoTime() - socketStart) / 1_000_000L
                        pingResults.add(max(1L, elapsed))
                        failedPings = totalPingAttempts - 1
                    }
                } catch (_: Exception) {
                    listener.onError("PING", "Server speedtest tidak dapat dijangkau")
                }
            } else {
                listener.onError("PING", "Server speedtest tidak dapat dijangkau")
            }
        }

        // Discard first warmup ping if we have at least 4 measurements
        val usablePings = if (pingResults.size >= 4) pingResults.drop(1) else pingResults
        val avgPing = if (usablePings.isNotEmpty()) {
            (usablePings.sum() / usablePings.size.toDouble()).toLong()
        } else {
            0L
        }

        // Calculate jitter (mean absolute deviation between successive pings)
        var jitterSum = 0L
        for (j in 0 until usablePings.size - 1) {
            jitterSum += abs(usablePings[j + 1] - usablePings[j])
        }
        val jitter = if (usablePings.size > 1) (jitterSum / (usablePings.size - 1).toDouble()).toLong() else 0L
        val lossPct = ((failedPings.toDouble() / totalPingAttempts) * 100).toInt().coerceIn(0, 100)

        listener.onPingComplete(avgPing, jitter, lossPct)
        if (isCancelled) return@withContext

        // Small pause between phases
        kotlinx.coroutines.delay(300)

        // ==========================================
        // 2. DOWNLOAD PHASE (15 MB Stream)
        // ==========================================
        val downloadSize = 15 * 1024 * 1024 // 15 MB
        val downloadUrl = "$cleanBase/speedtest/download?size=$downloadSize"
        var peakDownloadMbps = 0f
        var finalDownloadMbps = 0f

        try {
            val req = Request.Builder()
                .url(downloadUrl)
                .header("Cache-Control", "no-cache")
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("HTTP ${resp.code}: ${resp.message}")
                }
                val body = resp.body ?: throw IOException("Empty download response body")
                val stream = body.byteStream()
                val buffer = ByteArray(32 * 1024)
                var totalBytesRead = 0L
                val testStartNs = System.nanoTime()
                var lastReportNs = testStartNs
                var bytesInWindow = 0L

                while (!isCancelled) {
                    val read = stream.read(buffer)
                    if (read == -1) break
                    totalBytesRead += read
                    bytesInWindow += read

                    val nowNs = System.nanoTime()
                    val windowDurationNs = nowNs - lastReportNs
                    // Report every ~100ms
                    if (windowDurationNs >= 100_000_000L) {
                        val windowSec = windowDurationNs / 1_000_000_000.0
                        val currentMbps = ((bytesInWindow * 8) / (1_000_000.0 * windowSec)).toFloat()
                        peakDownloadMbps = max(peakDownloadMbps, currentMbps)

                        listener.onDownloadProgress(currentMbps, peakDownloadMbps, totalBytesRead)
                        lastReportNs = nowNs
                        bytesInWindow = 0L
                    }
                }

                val totalDurationSec = (System.nanoTime() - testStartNs) / 1_000_000_000.0
                if (totalDurationSec > 0.05 && totalBytesRead > 0) {
                    finalDownloadMbps = ((totalBytesRead * 8) / (1_000_000.0 * totalDurationSec)).toFloat()
                }
            }
        } catch (e: Exception) {
            if (isCancelled) return@withContext
            listener.onError("DOWNLOAD", e.message ?: "Gagal mengunduh payload pengujian")
            finalDownloadMbps = peakDownloadMbps
        }

        if (finalDownloadMbps <= 0f) {
            finalDownloadMbps = peakDownloadMbps
        }
        listener.onDownloadComplete(finalDownloadMbps)
        if (isCancelled) return@withContext

        // Small pause before upload phase
        kotlinx.coroutines.delay(400)

        // ==========================================
        // 3. UPLOAD PHASE (8 MB Payload)
        // ==========================================
        val uploadUrl = "$cleanBase/speedtest/upload"
        val uploadSizeBytes = 8 * 1024 * 1024L // 8 MB
        var peakUploadMbps = 0f
        var finalUploadMbps = 0f

        val uploadBody = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaTypeOrNull()
            override fun contentLength() = uploadSizeBytes

            override fun writeTo(sink: BufferedSink) {
                val chunkSize = 32 * 1024
                val chunk = ByteArray(chunkSize) { 0x55.toByte() }
                var bytesSent = 0L
                val testStartNs = System.nanoTime()
                var lastReportNs = testStartNs
                var bytesInWindow = 0L

                while (bytesSent < uploadSizeBytes && !isCancelled) {
                    val toSend = kotlin.math.min(chunkSize.toLong(), uploadSizeBytes - bytesSent).toInt()
                    sink.write(chunk, 0, toSend)
                    sink.flush()
                    bytesSent += toSend
                    bytesInWindow += toSend

                    val nowNs = System.nanoTime()
                    val windowDurationNs = nowNs - lastReportNs
                    if (windowDurationNs >= 100_000_000L) {
                        val windowSec = windowDurationNs / 1_000_000_000.0
                        val currentMbps = ((bytesInWindow * 8) / (1_000_000.0 * windowSec)).toFloat()
                        peakUploadMbps = max(peakUploadMbps, currentMbps)

                        listener.onUploadProgress(currentMbps, peakUploadMbps, bytesSent)
                        lastReportNs = nowNs
                        bytesInWindow = 0L
                    }
                }

                val totalDurationSec = (System.nanoTime() - testStartNs) / 1_000_000_000.0
                if (totalDurationSec > 0.05 && bytesSent > 0) {
                    finalUploadMbps = ((bytesSent * 8) / (1_000_000.0 * totalDurationSec)).toFloat()
                }
            }
        }

        try {
            val req = Request.Builder()
                .url(uploadUrl)
                .post(uploadBody)
                .header("Cache-Control", "no-cache")
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("HTTP ${resp.code}: ${resp.message}")
                }
            }
        } catch (e: Exception) {
            if (isCancelled) return@withContext
            listener.onError("UPLOAD", e.message ?: "Gagal mengunggah payload pengujian")
            finalUploadMbps = peakUploadMbps
        }

        if (finalUploadMbps <= 0f) {
            finalUploadMbps = peakUploadMbps
        }
        listener.onUploadComplete(finalUploadMbps)
    }
}
