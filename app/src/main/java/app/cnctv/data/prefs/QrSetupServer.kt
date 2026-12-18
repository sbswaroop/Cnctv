package app.cnctv.data.prefs

import android.os.Handler
import android.os.Looper
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class QrConfigPayload(
    val manifestUrls: List<String>,
    val epgUrls: List<String>,
    val backupJson: String
)

class QrSetupServer(
    private val onPayloadReceived: (QrConfigPayload) -> Unit
) {
    private val running = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var serverSocket: ServerSocket? = null
    private var activePort: Int = 8765

    fun isRunning(): Boolean = running.get()

    fun start(): String? {
        if (running.get()) return buildAccessUrl()
        val ip = resolveLocalIpv4() ?: return null
        return try {
            val socket = try { ServerSocket(8765) } catch (_: Exception) { ServerSocket(0) }
            serverSocket = socket
            activePort = socket.localPort
            running.set(true)
            executor.execute { acceptLoop(socket) }
            "http://$ip:$activePort/"
        } catch (_: Exception) {
            running.set(false)
            null
        }
    }

    fun stop() {
        running.set(false)
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
    }

    fun release() {
        stop()
        executor.shutdownNow()
    }

    fun buildAccessUrl(): String? {
        val ip = resolveLocalIpv4() ?: return null
        return "http://$ip:$activePort/"
    }

    private fun acceptLoop(server: ServerSocket) {
        while (running.get() && !server.isClosed) {
            try {
                val client = server.accept()
                handleClient(client)
            } catch (_: Exception) {
                if (!running.get()) break
            }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 5_000
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
            val requestLine = reader.readLine() ?: return
            var contentLength = 0
            var line = reader.readLine()
            while (!line.isNullOrEmpty()) {
                if (line.lowercase().startsWith("content-length:")) {
                    contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                }
                line = reader.readLine()
            }

            if (requestLine.startsWith("POST ")) {
                val buf = CharArray(contentLength.coerceIn(0, 262_144))
                var readTotal = 0
                while (readTotal < buf.size) {
                    val r = reader.read(buf, readTotal, buf.size - readTotal)
                    if (r < 0) break
                    readTotal += r
                }
                val body = String(buf, 0, readTotal)
                val fields = parseFormUrlEncoded(body)
                val manifests = fields["manifests"].orEmpty().lines()
                    .map { SettingsStore.resolveManifestInput(it) }
                    .filter { it.isNotEmpty() }
                val epgs = fields["epgs"].orEmpty().lines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                val backupJson = fields["backup"].orEmpty().trim()
                val payload = QrConfigPayload(manifests, epgs, backupJson)
                mainHandler.post { onPayloadReceived(payload) }
                writeHttpResponse(
                    s,
                    "200 OK",
                    "<html><body style='background:#0b0e13;color:#fff;font-family:sans-serif;padding:24px;'><h2>Configuration Sent!</h2><p>Your TV has received the settings. You can close this page.</p><a href='/' style='color:#0a84ff;'>Back</a></body></html>"
                )
            } else {
                writeHttpResponse(s, "200 OK", HTML_FORM)
            }
        }
    }

    private fun writeHttpResponse(socket: Socket, status: String, html: String) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $status\r\n" +
            "Content-Type: text/html; charset=UTF-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        val os = socket.getOutputStream()
        os.write(header.toByteArray(Charsets.UTF_8))
        os.write(bytes)
        os.flush()
    }

    companion object {
        fun parseFormUrlEncoded(body: String): Map<String, String> {
            if (body.isBlank()) return emptyMap()
            val map = LinkedHashMap<String, String>()
            for (pair in body.split("&")) {
                val idx = pair.indexOf('=')
                if (idx <= 0) continue
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                map[k] = v
            }
            return map
        }

        fun resolveLocalIpv4(): String? {
            return try {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return null
                while (ifaces.hasMoreElements()) {
                    val iface = ifaces.nextElement()
                    if (!iface.isUp || iface.isLoopback) continue
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            val host = addr.hostAddress
                            if (!host.isNullOrBlank()) return host
                        }
                    }
                }
                null
            } catch (_: Exception) {
                null
            }
        }

        private val HTML_FORM = """
            <!DOCTYPE html>
            <html><head><meta name="viewport" content="width=device-width,initial-scale=1">
            <title>cnc tv Quick Setup</title>
            <style>
            body{background:#0b0e13;color:#f8fafc;font-family:system-ui,sans-serif;max-width:560px;margin:0 auto;padding:20px;}
            h1{font-size:22px;margin-bottom:6px;}p{color:#94a3b8;font-size:14px;}
            label{display:block;margin-top:16px;font-weight:600;font-size:14px;}
            textarea{width:100%;box-sizing:border-box;background:#1e293b;color:#fff;border:1px solid #334155;border-radius:8px;padding:10px;margin-top:6px;font-size:14px;}
            button{margin-top:18px;width:100%;padding:14px;background:#0a84ff;color:#fff;border:none;border-radius:10px;font-size:16px;font-weight:700;}
            </style></head><body>
            <h1>cnc tv Phone Setup</h1>
            <p>Send Manifest URLs, XMLTV EPG URLs, or a full Backup JSON directly to your TV.</p>
            <form method="POST" action="/">
            <label>Addon Manifest URLs (one per line)</label>
            <textarea name="manifests" rows="3" placeholder="https://.../manifest.json"></textarea>
            <label>XMLTV EPG URLs (optional, one per line)</label>
            <textarea name="epgs" rows="2" placeholder="https://.../epg.xml.gz"></textarea>
            <label>Full Backup JSON (optional — overrides above)</label>
            <textarea name="backup" rows="5" placeholder='{"schemaVersion":2,...}'></textarea>
            <button type="submit">Send to TV</button>
            </form></body></html>
        """.trimIndent()
    }
}
