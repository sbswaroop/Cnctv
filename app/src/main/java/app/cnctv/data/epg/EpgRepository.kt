package app.cnctv.data.epg

import app.cnctv.data.model.EpgNowNext
import app.cnctv.data.model.EpgProgram
import app.cnctv.data.repo.DefaultHttpStreamFetcher
import app.cnctv.data.repo.HttpStreamFetcher
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class EpgRepository(
    private val cacheFile: File,
    private val fetcher: HttpStreamFetcher = DefaultHttpStreamFetcher()
) {
    // Normalized channel lookup key -> sorted EpgProgram list
    private val scheduleByKey = ConcurrentHashMap<String, List<EpgProgram>>()

    fun hasData(): Boolean = scheduleByKey.isNotEmpty()

    fun channelCount(): Int = scheduleByKey.size

    fun clear() {
        scheduleByKey.clear()
        if (cacheFile.exists()) cacheFile.delete()
    }

    fun loadCache(): Int {
        if (!cacheFile.exists() || cacheFile.length() == 0L) return 0
        return try {
            val nowMs = System.currentTimeMillis()
            val minKeepMs = nowMs - 2L * 60L * 60L * 1000L
            val root = JSONObject(cacheFile.readText(Charsets.UTF_8))
            val keys = root.keys()
            val loaded = HashMap<String, List<EpgProgram>>(root.length())
            while (keys.hasNext()) {
                val k = keys.next()
                val arr = root.optJSONArray(k) ?: continue
                val progs = ArrayList<EpgProgram>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val endMs = o.optLong("e", 0L)
                    if (endMs < minKeepMs) continue
                    progs.add(
                        EpgProgram(
                            channelId = o.optString("c", k),
                            title = o.optString("t", ""),
                            description = o.optString("d", ""),
                            startMs = o.optLong("s", 0L),
                            endMs = endMs
                        )
                    )
                }
                if (progs.isNotEmpty()) {
                    progs.sortBy { it.startMs }
                    loaded[k] = progs
                }
            }
            scheduleByKey.clear()
            scheduleByKey.putAll(loaded)
            loaded.size
        } catch (_: Exception) {
            0
        }
    }

    fun refreshFromUrls(epgUrls: List<String>, nowMs: Long = System.currentTimeMillis()): Result<Int> {
        val urls = epgUrls.map { it.trim() }.filter { it.isNotEmpty() }
        if (urls.isEmpty()) return Result.success(0)

        val windowStart = nowMs - 2L * 60L * 60L * 1000L
        val windowEnd = nowMs + 36L * 60L * 60L * 1000L
        val merged = HashMap<String, MutableList<EpgProgram>>(512)
        var lastError: Throwable? = null

        for (url in urls) {
            try {
                val parsed = fetcher.openStream(url).use { stream ->
                    XmltvParser.parse(stream, windowStart, windowEnd)
                }
                for ((cid, progs) in parsed.programsByChannelId) {
                    if (progs.isEmpty()) continue
                    val aliasKeys = LinkedHashSet<String>()
                    val normCid = XmltvParser.normalizeLookupKey(cid)
                    if (normCid.isNotEmpty()) aliasKeys.add(normCid)
                    parsed.channelAliases[cid]?.let { aliasKeys.addAll(it) }
                    for (key in aliasKeys) {
                        merged.getOrPut(key) { ArrayList() }.addAll(progs)
                    }
                }
            } catch (t: Throwable) {
                lastError = t
            }
        }

        if (merged.isEmpty() && lastError != null) {
            return Result.failure(lastError)
        }

        val finalized = HashMap<String, List<EpgProgram>>(merged.size)
        for ((k, list) in merged) {
            val deduped = list.distinctBy { "${it.startMs}:${it.title}" }.sortedBy { it.startMs }
            finalized[k] = deduped
        }

        scheduleByKey.clear()
        scheduleByKey.putAll(finalized)
        saveCacheAtomically(finalized)
        return Result.success(finalized.size)
    }

    fun getNowNext(channelName: String, nowMs: Long = System.currentTimeMillis()): EpgNowNext? {
        val list = lookupPrograms(channelName) ?: return null
        var nowProg: EpgProgram? = null
        var nextProg: EpgProgram? = null
        for (p in list) {
            if (p.isLiveAt(nowMs)) {
                nowProg = p
            } else if (p.startMs >= nowMs) {
                nextProg = p
                break
            }
        }
        if (nowProg == null && nextProg == null) return null
        return EpgNowNext(nowProg, nextProg)
    }

    fun getUpcoming(channelName: String, nowMs: Long = System.currentTimeMillis(), limit: Int = 6): List<EpgProgram> {
        val list = lookupPrograms(channelName) ?: return emptyList()
        return list.filter { it.endMs > nowMs }.take(limit)
    }

    private fun lookupPrograms(channelName: String): List<EpgProgram>? {
        if (scheduleByKey.isEmpty()) return null
        val key = XmltvParser.normalizeLookupKey(channelName)
        if (key.isEmpty()) return null
        scheduleByKey[key]?.let { return it }
        return null
    }

    private fun saveCacheAtomically(data: Map<String, List<EpgProgram>>) {
        try {
            cacheFile.parentFile?.mkdirs()
            val root = JSONObject()
            for ((k, list) in data) {
                val arr = JSONArray()
                for (p in list) {
                    arr.put(JSONObject().apply {
                        put("c", p.channelId)
                        put("t", p.title)
                        put("d", p.description)
                        put("s", p.startMs)
                        put("e", p.endMs)
                    })
                }
                root.put(k, arr)
            }
            val tmp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (cacheFile.exists()) cacheFile.delete()
            if (!tmp.renameTo(cacheFile)) {
                tmp.copyTo(cacheFile, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }
}
