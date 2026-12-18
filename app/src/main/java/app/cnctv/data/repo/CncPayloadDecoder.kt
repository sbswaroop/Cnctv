package app.cnctv.data.repo

import app.cnctv.data.model.RawStreamSpec
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

object CncPayloadDecoder {

    private val B64_LOOKUP = IntArray(256) { -1 }.apply {
        for (c in 'A'..'Z') this[c.code] = c - 'A'
        for (c in 'a'..'z') this[c.code] = c - 'a' + 26
        for (c in '0'..'9') this[c.code] = c - '0' + 52
        this['+'.code] = 62
        this['-'.code] = 62
        this['/'.code] = 63
        this['_'.code] = 63
    }

    fun decode(rawId: String): Pair<String, List<RawStreamSpec>>? {
        if (!rawId.startsWith("cnc:")) return null
        val b64Part = rawId.substring(4)
        val decodedBytes = decodeBase64Flexible(b64Part) ?: return null
        val decodedStr = String(decodedBytes, Charsets.UTF_8)
        val sepIdx = decodedStr.indexOf("::")
        if (sepIdx <= 0) return null

        val provider = decodedStr.substring(0, sepIdx).trim()
        val jsonText = decodedStr.substring(sepIdx + 2).trim()
        if (provider.isEmpty() || jsonText.isEmpty()) return null

        return try {
            val parsed = JSONTokener(jsonText).nextValue()
            val specs = when (parsed) {
                is JSONArray -> buildList(parsed.length()) {
                    for (i in 0 until parsed.length()) {
                        val obj = parsed.optJSONObject(i) ?: continue
                        parseSpec(obj)?.let(::add)
                    }
                }
                is JSONObject -> listOfNotNull(parseSpec(parsed))
                else -> emptyList()
            }
            if (specs.isEmpty()) null else Pair(provider, specs)
        } catch (_: Exception) {
            null
        }
    }

    private fun parseSpec(obj: JSONObject): RawStreamSpec? {
        val url = obj.optString("url", "").trim()
        if (url.isEmpty()) return null
        val headersObj = obj.optJSONObject("headers")
        val headers = if (headersObj != null && headersObj.length() > 0) {
            buildMap(headersObj.length()) {
                val keys = headersObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = headersObj.optString(k, "")
                    if (v.isNotEmpty()) put(k, v)
                }
            }
        } else {
            emptyMap()
        }
        return RawStreamSpec(
            url = url,
            title = obj.optString("title", ""),
            poster = obj.optString("poster", ""),
            nation = obj.optString("nation", ""),
            licenseUrl = obj.optString("licenseUrl", ""),
            userAgent = obj.optString("userAgent", ""),
            cookie = obj.optString("cookie", ""),
            headers = headers
        )
    }

    /**
     * Pure-Kotlin Base64 decoder supporting standard (+/) and URL-safe (-_) alphabets
     * with or without '=' padding, compatible with Android API 24+ and JVM unit tests.
     */
    internal fun decodeBase64Flexible(input: String): ByteArray? {
        val cleanLen = input.indexOf('=').let { if (it >= 0) it else input.length }
        if (cleanLen == 0) return null
        val out = ByteArray((cleanLen * 3) / 4)
        var outIdx = 0
        var buffer = 0
        var bitsLeft = 0

        for (i in 0 until cleanLen) {
            val ch = input[i]
            if (ch == '\n' || ch == '\r' || ch == ' ') continue
            val code = ch.code
            if (code >= 256) return null
            val v = B64_LOOKUP[code]
            if (v < 0) return null
            buffer = (buffer shl 6) or v
            bitsLeft += 6
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                if (outIdx < out.size) {
                    out[outIdx++] = ((buffer shr bitsLeft) and 0xFF).toByte()
                }
            }
        }
        return if (outIdx == out.size) out else out.copyOf(outIdx)
    }
}
