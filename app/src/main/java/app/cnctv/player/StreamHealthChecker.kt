package app.cnctv.player

import app.cnctv.data.model.Channel
import app.cnctv.data.model.StreamHealthResult
import app.cnctv.data.model.StreamHealthStatus
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class StreamHealthChecker(
    private val maxThreads: Int = 6,
    private val timeoutMs: Int = 4_500
) {
    private val cancelled = AtomicBoolean(false)

    fun cancel() { cancelled.set(true) }

    fun checkSingleChannel(channel: Channel): StreamHealthResult {
        val candidates = StreamResolver.buildDirectCandidates(channel)
        if (candidates.isEmpty()) {
            return StreamHealthResult(channel.normalizedName, StreamHealthStatus.DEAD, -1L, System.currentTimeMillis())
        }
        var bestLatency = Long.MAX_VALUE
        for (cand in candidates.take(3)) {
            if (cancelled.get()) break
            val latency = probeUrl(cand.url, cand.userAgent, cand.cookie, cand.headers)
            if (latency >= 0L) {
                if (latency < bestLatency) bestLatency = latency
                return StreamHealthResult(channel.normalizedName, StreamHealthStatus.HEALTHY, bestLatency, System.currentTimeMillis())
            }
        }
        return StreamHealthResult(channel.normalizedName, StreamHealthStatus.DEAD, -1L, System.currentTimeMillis())
    }

    fun checkBatch(
        channels: List<Channel>,
        onProgress: (checked: Int, total: Int, result: StreamHealthResult) -> Unit = { _, _, _ -> }
    ): List<StreamHealthResult> {
        cancelled.set(false)
        if (channels.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(maxThreads.coerceIn(1, 8))
        return try {
            val futures = channels.map { ch -> pool.submit(Callable { checkSingleChannel(ch) }) }
            val results = ArrayList<StreamHealthResult>(channels.size)
            futures.forEachIndexed { idx, future ->
                if (cancelled.get()) return@forEachIndexed
                try {
                    val res = future.get()
                    results.add(res)
                    onProgress(idx + 1, channels.size, res)
                } catch (_: Exception) {}
            }
            results
        } finally {
            pool.shutdownNow()
        }
    }

    private fun probeUrl(urlStr: String, ua: String, cookie: String, headers: Map<String, String>): Long {
        val start = System.currentTimeMillis()
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                requestMethod = "HEAD"
                setRequestProperty("User-Agent", ua.ifBlank { StreamResolver.JTV_DEFAULT_UA })
                if (cookie.isNotBlank()) setRequestProperty("Cookie", cookie)
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            var code = conn.responseCode
            if (code == 405 || code == 403) {
                conn.disconnect()
                conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    instanceFollowRedirects = true
                    requestMethod = "GET"
                    setRequestProperty("Range", "bytes=0-1023")
                    setRequestProperty("User-Agent", ua.ifBlank { StreamResolver.JTV_DEFAULT_UA })
                    if (cookie.isNotBlank()) setRequestProperty("Cookie", cookie)
                    headers.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                code = conn.responseCode
            }
            if (code in 200..399) System.currentTimeMillis() - start else -1L
        } catch (_: Exception) {
            -1L
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    companion object {
        fun deduplicateChannelStreams(channels: List<Channel>): Pair<List<Channel>, Int> {
            var removedStreams = 0
            val cleaned = channels.map { ch ->
                val seenUrls = HashSet<String>()
                val dedupedSources = ch.sources.mapNotNull { src ->
                    val uniqueSpecs = src.streams.filter { spec ->
                        val key = spec.url.trim().lowercase()
                        if (key.isEmpty()) false
                        else if (seenUrls.add(key)) true
                        else { removedStreams++; false }
                    }
                    if (uniqueSpecs.isEmpty() && src.streams.isNotEmpty()) null
                    else src.copy(streams = uniqueSpecs)
                }
                ch.copy(sources = dedupedSources.ifEmpty { ch.sources })
            }
            return cleaned to removedStreams
        }
    }
}
