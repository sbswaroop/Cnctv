package app.cnctv.data.repo

import app.cnctv.data.lang.LanguageClassifier
import app.cnctv.data.model.Channel
import app.cnctv.data.model.FilterMode
import app.cnctv.data.model.RawStreamSpec
import app.cnctv.data.model.RefreshInterval
import app.cnctv.data.model.StreamSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.net.HttpURLConnection
import java.net.URL

interface HttpStreamFetcher {
    fun openStream(url: String): InputStream
}

class DefaultHttpStreamFetcher : HttpStreamFetcher {
    override fun openStream(url: String): InputStream {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 25_000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "cnc-tv/1.0 (AndroidTV)")
        }
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            throw IllegalStateException("HTTP $code for $url")
        }
        return conn.inputStream
    }
}

class CatalogRepository(
    private val cacheFile: File,
    private val classifier: LanguageClassifier,
    private val fetcher: HttpStreamFetcher = DefaultHttpStreamFetcher()
) {

    private class MutableMergedChannel(
        val name: String,
        val normalizedName: String,
        val category: String,
        val isHd: Boolean,
        var poster: String,
        val languages: LinkedHashSet<String>,
        val sources: MutableList<StreamSource>
    )

    fun loadCachedCatalogs(): List<Channel> {
        if (!cacheFile.exists() || cacheFile.length() == 0L) return emptyList()
        return try {
            val result = ArrayList<Channel>(512)
            cacheFile.bufferedReader(Charsets.UTF_8).use { reader ->
                val firstLine = reader.readLine()?.trim() ?: return emptyList()
                if (firstLine.startsWith("[")) {
                    // Legacy JSONArray cache fallback
                    val rest = reader.readText()
                    val arr = JSONArray(firstLine + rest)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        deserializeChannel(obj)?.let(result::add)
                    }
                } else {
                    if (firstLine.isNotEmpty()) {
                        deserializeChannel(JSONObject(firstLine))?.let(result::add)
                    }
                    var line = reader.readLine()
                    while (line != null) {
                        val trimmed = line.trim()
                        if (trimmed.isNotEmpty()) {
                            deserializeChannel(JSONObject(trimmed))?.let(result::add)
                        }
                        line = reader.readLine()
                    }
                }
            }
            result.map { it }.let { loaded ->
                if (loaded.any { it.number >= 10000 }) {
                    val used = loaded.filter { it.number in 1..9999 }.map { it.number }.toHashSet()
                    var cursor = 101
                    loaded.map { ch ->
                        if (ch.number in 1..9999) ch
                        else {
                            while (cursor <= 9999 && !used.add(cursor)) cursor++
                            val num = if (cursor <= 9999) cursor++ else ch.number
                            ch.copy(number = num)
                        }
                    }.sortedWith(compareBy<Channel> { it.number }.thenBy { it.name })
                } else {
                    loaded
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun refreshFromManifests(manifestUrls: List<String>): Result<List<Channel>> {
        val mergedMap = LinkedHashMap<String, MutableMergedChannel>(1024)
        var anyError: Throwable? = null

        for (rawManifestUrl in manifestUrls) {
            val manifestUrl = rawManifestUrl.trim()
            if (manifestUrl.isEmpty()) continue
            try {
                val addonBase = deriveAddonBase(manifestUrl)
                val manifestText = fetcher.openStream(manifestUrl).use {
                    it.bufferedReader(Charsets.UTF_8).readText()
                }
                val manifestJson = JSONObject(manifestText)
                val catalogsArr = manifestJson.optJSONArray("catalogs") ?: continue

                for (i in 0 until catalogsArr.length()) {
                    val catObj = catalogsArr.optJSONObject(i) ?: continue
                    if (catObj.optString("type", "") != "tv") continue
                    val catalogId = catObj.optString("id", "").trim()
                    if (catalogId.isEmpty()) continue

                    val catalogUrl = "$addonBase/catalog/tv/$catalogId.json"
                    fetcher.openStream(catalogUrl).use { stream ->
                        BufferedReader(InputStreamReader(stream, Charsets.UTF_8), 32 * 1024).use { reader ->
                            streamMetasArray(reader) { metaObj ->
                                ingestMeta(metaObj, addonBase, mergedMap)
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                anyError = t
            }
        }

        if (anyError != null) {
            return Result.failure(anyError)
        }

        if (mergedMap.isEmpty()) {
            return Result.failure(anyError ?: IllegalStateException("No channels returned from manifest"))
        }

        val jioIndex = fetchJioNumberIndex()
        val usedNumbers = HashSet<Int>(mergedMap.size)
        val matchedNumbers = HashMap<String, Int>(mergedMap.size)
        var maxMatched = 0

        for ((normKey, m) in mergedMap) {
            val jioMeta = lookupJioMeta(m.name, jioIndex)
            if (jioMeta != null && jioMeta.orderNumber in 1..9999 && usedNumbers.add(jioMeta.orderNumber)) {
                matchedNumbers[normKey] = jioMeta.orderNumber
                if (jioMeta.orderNumber > maxMatched) maxMatched = jioMeta.orderNumber
                if (!jioMeta.language.isNullOrBlank() &&
                    ((m.languages.size == 1 && m.languages.first() == "Others") || !classifier.hasExactRule(m.name))
                ) {
                    m.languages.clear()
                    m.languages.add(jioMeta.language)
                }
            }
        }

        var fallbackCursor = if (maxMatched in 1 until 9999) maxOf(maxMatched + 1, 5000) else 101
        val channels = mergedMap.entries.map { (normKey, m) ->
            val chNumber = matchedNumbers[normKey] ?: run {
                var candidate = fallbackCursor
                var found = -1
                // Search 4-digit range first (fallbackCursor..9999), then 101..9999
                while (candidate <= 9999) {
                    if (usedNumbers.add(candidate)) {
                        found = candidate
                        fallbackCursor = if (candidate < 9999) candidate + 1 else 101
                        break
                    }
                    candidate++
                }
                if (found < 0) {
                    candidate = 101
                    while (candidate <= 9999) {
                        if (usedNumbers.add(candidate)) {
                            found = candidate
                            fallbackCursor = candidate + 1
                            break
                        }
                        candidate++
                    }
                }
                if (found < 0) {
                    candidate = 1
                    while (!usedNumbers.add(candidate)) candidate++
                    found = candidate
                }
                found
            }
            Channel(
                number = chNumber,
                name = m.name,
                normalizedName = m.normalizedName,
                category = m.category,
                languages = m.languages.toList(),
                isHd = m.isHd,
                poster = m.poster,
                sources = m.sources.toList()
            )
        }.sortedWith(compareBy<Channel> { it.number }.thenBy { it.name })

        saveCacheAtomically(channels)
        return Result.success(channels)
    }

    private data class JioMeta(val orderNumber: Int, val language: String?)

    private fun fetchJioNumberIndex(): Map<String, JioMeta> {
        return try {
            val jioCacheFile = File(cacheFile.parentFile, "jio_channel_index_v3.json")
            val now = System.currentTimeMillis()
            val text = if (jioCacheFile.exists() && jioCacheFile.length() > 0L &&
                (now - jioCacheFile.lastModified()) < JIO_CACHE_MAX_AGE_MS
            ) {
                jioCacheFile.readText(Charsets.UTF_8)
            } else {
                val fetched = fetcher.openStream(JIO_V30_CHANNEL_LIST_URL).use {
                    it.bufferedReader(Charsets.UTF_8).readText()
                }
                if (fetched.isNotBlank()) {
                    try {
                        jioCacheFile.parentFile?.mkdirs()
                        jioCacheFile.writeText(fetched, Charsets.UTF_8)
                    } catch (_: Exception) {
                    }
                }
                fetched
            }
            val arr = JSONObject(text).optJSONArray("result") ?: return emptyMap()
            val map = HashMap<String, JioMeta>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("channel_name", "").trim()
                val channelId = obj.optInt("channel_id", 0)
                val orderNum = obj.optInt("channel_order", 0)
                val stb = obj.optInt("stbChannelNumber", 0)
                val num = when {
                    channelId in 1..9999 -> channelId
                    orderNum in 1..9999 -> orderNum
                    stb in 1..9999 -> stb
                    else -> 0
                }
                if (name.isEmpty() || num <= 0) continue
                val langId = obj.optInt("channelLanguageId", 0).toString()
                val lang = JIO_LANG_MAP[langId]
                val key = alnumKey(name)
                if (key.isNotEmpty() && key !in map) {
                    map[key] = JioMeta(num, lang)
                }
            }
            map
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun lookupJioMeta(name: String, index: Map<String, JioMeta>): JioMeta? {
        if (index.isEmpty()) return null
        val exact = alnumKey(name)
        index[exact]?.let { return it }
        val noDigital = exact.removeSuffix("digital")
        if (noDigital != exact) index[noDigital]?.let { return it }
        val noSports = exact.replace("sonysportsten", "sonyten")
        if (noSports != exact) index[noSports]?.let { return it }
        return null
    }

    private fun alnumKey(s: String): String =
        s.lowercase().replace(ALNUM_REGEX, "")

    private fun ingestMeta(
        metaObj: JSONObject,
        addonBase: String,
        mergedMap: LinkedHashMap<String, MutableMergedChannel>
    ) {
        val rawId = metaObj.optString("id", "").trim()
        val name = metaObj.optString("name", "").trim()
        if (rawId.isEmpty() || name.isEmpty()) return

        val normalizedName = LanguageClassifier.normalizeKey(name)
        if (TEST_CHANNEL_NAMES.contains(normalizedName)) return

        val decoded = CncPayloadDecoder.decode(rawId) ?: return
        val (provider, specs) = decoded
        val rawCat = specs.firstOrNull { it.nation.isNotBlank() }?.nation ?: ""
        val category = normalizeCategory(rawCat)
        val poster = metaObj.optString("poster", "").ifBlank {
            specs.firstOrNull { it.poster.isNotBlank() }?.poster ?: ""
        }
        val isHd = isHdName(name)
        val langs = classifier.classify(name, category)
        val source = StreamSource(
            addonBase = addonBase,
            rawCncId = rawId,
            provider = provider,
            streams = specs
        )

        val existing = mergedMap[normalizedName]
        if (existing == null) {
            mergedMap[normalizedName] = MutableMergedChannel(
                name = name,
                normalizedName = normalizedName,
                category = category,
                isHd = isHd,
                poster = poster,
                languages = LinkedHashSet(langs),
                sources = mutableListOf(source)
            )
        } else {
            if (existing.poster.isBlank() && poster.isNotBlank()) {
                existing.poster = poster
            }
            existing.languages.addAll(langs)
            if (existing.sources.none { it.rawCncId == rawId }) {
                existing.sources.add(source)
            }
        }
    }

    fun buildCategories(
        channels: List<Channel>,
        excludedLanguages: Set<String>,
        hiddenCategories: Set<String> = emptySet(),
        categoryOrder: List<String> = emptyList()
    ): List<String> {
        val available = LinkedHashSet<String>()
        for (ch in channels) {
            if (hasVisibleLanguage(ch, excludedLanguages) && ch.category !in hiddenCategories) {
                available.add(ch.category)
            }
        }
        val ordered = ArrayList<String>(available.size)
        for (custom in categoryOrder) {
            if (available.remove(custom)) ordered.add(custom)
        }
        for (pref in PREFERRED_CATEGORY_ORDER) {
            if (available.remove(pref)) ordered.add(pref)
        }
        val remaining = available.filter { it != "Others" }.sorted()
        ordered.addAll(remaining)
        if (available.contains("Others")) ordered.add("Others")
        return ordered
    }

    fun buildLanguagesForCategory(
        channels: List<Channel>,
        category: String,
        excludedLanguages: Set<String>
    ): List<String> {
        val counts = LinkedHashMap<String, Int>()
        for (ch in channels) {
            if (!ch.category.equals(category, ignoreCase = true)) continue
            for (lang in ch.languages) {
                if (lang !in excludedLanguages) {
                    counts[lang] = (counts[lang] ?: 0) + 1
                }
            }
        }
        return counts.entries
            .sortedWith(
                compareBy<Map.Entry<String, Int>> { it.key == "Others" }
                    .thenBy {
                        when (it.key) {
                            "Hindi" -> 0
                            "English" -> 1
                            else -> 2
                        }
                    }
                    .thenByDescending { it.value }
                    .thenBy { it.key }
            )
            .map { it.key }
    }

    fun applyCustomNumbers(channels: List<Channel>, customNumbers: Map<String, Int>): List<Channel> {
        if (customNumbers.isEmpty()) return channels
        return channels.map { ch ->
            val override = customNumbers[ch.normalizedName]
            if (override != null && override in 1..9999) ch.copy(number = override) else ch
        }.sortedWith(compareBy<Channel> { it.number }.thenBy { it.name })
    }

    fun filterChannels(
        channels: List<Channel>,
        filterMode: FilterMode,
        excludedLanguages: Set<String>,
        favourites: Set<String>,
        recentNames: List<String>,
        hiddenChannels: Set<String> = emptySet(),
        customGroups: Map<String, List<String>> = emptyMap(),
        favouriteOrder: List<String> = emptyList(),
        deadChannels: Set<String> = emptySet(),
        hideDeadChannels: Boolean = false
    ): List<Channel> {
        val visibleBase = channels.filter { ch ->
            ch.normalizedName !in hiddenChannels &&
                (!hideDeadChannels || ch.normalizedName !in deadChannels)
        }
        return when (filterMode) {
            FilterMode.All -> visibleBase.filter { hasVisibleLanguage(it, excludedLanguages) }
            FilterMode.HdChannels -> visibleBase.filter { it.isHd && hasVisibleLanguage(it, excludedLanguages) }
            FilterMode.Favourites -> {
                val favChannels = visibleBase.filter {
                    it.normalizedName in favourites && hasVisibleLanguage(it, excludedLanguages)
                }
                if (favouriteOrder.isEmpty()) favChannels
                else {
                    val rank = favouriteOrder.withIndex().associate { (i, k) -> k to i }
                    favChannels.sortedWith(compareBy<Channel> { rank[it.normalizedName] ?: Int.MAX_VALUE }.thenBy { it.number })
                }
            }
            FilterMode.RecentlyViewed -> {
                val byKey = visibleBase.associateBy { it.normalizedName }
                recentNames.mapNotNull { key ->
                    val ch = byKey[key]
                    if (ch != null && hasVisibleLanguage(ch, excludedLanguages)) ch else null
                }
            }
            is FilterMode.Category -> {
                visibleBase.filter { ch ->
                    if (!ch.category.equals(filterMode.category, ignoreCase = true)) return@filter false
                    val lang = filterMode.language
                    if (lang == null || lang == "All") hasVisibleLanguage(ch, excludedLanguages)
                    else lang !in excludedLanguages && ch.languages.any { it.equals(lang, ignoreCase = true) }
                }
            }
            is FilterMode.CustomGroup -> {
                val members = customGroups[filterMode.groupName].orEmpty()
                if (members.isEmpty()) emptyList()
                else {
                    val byKey = visibleBase.associateBy { it.normalizedName }
                    members.mapNotNull { key -> byKey[key] }
                }
            }
            is FilterMode.Search -> {
                val q = filterMode.query.trim().lowercase()
                if (q.isEmpty()) emptyList()
                else visibleBase.filter {
                    it.name.lowercase().contains(q) && hasVisibleLanguage(it, excludedLanguages)
                }
            }
        }
    }

    private fun hasVisibleLanguage(channel: Channel, excludedLanguages: Set<String>): Boolean =
        channel.languages.any { it !in excludedLanguages }

    private fun saveCacheAtomically(channels: List<Channel>) {
        cacheFile.parentFile?.mkdirs()
        val tmp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
        tmp.bufferedWriter(Charsets.UTF_8).use { writer ->
            for (ch in channels) {
                writer.write(serializeChannel(ch).toString())
                writer.newLine()
            }
        }
        if (!tmp.renameTo(cacheFile)) {
            tmp.copyTo(cacheFile, overwrite = true)
            tmp.delete()
        }
    }

    private fun serializeChannel(ch: Channel): JSONObject = JSONObject().apply {
        put("number", ch.number)
        put("name", ch.name)
        put("normalizedName", ch.normalizedName)
        put("category", ch.category)
        put("isHd", ch.isHd)
        put("poster", ch.poster)
        put("languages", JSONArray(ch.languages))
        val srcArr = JSONArray()
        for (s in ch.sources) {
            val sObj = JSONObject().apply {
                put("addonBase", s.addonBase)
                put("rawCncId", s.rawCncId)
                put("provider", s.provider)
                val specArr = JSONArray()
                for (sp in s.streams) {
                    specArr.put(JSONObject().apply {
                        put("url", sp.url)
                        put("title", sp.title)
                        put("poster", sp.poster)
                        put("nation", sp.nation)
                        put("licenseUrl", sp.licenseUrl)
                        put("userAgent", sp.userAgent)
                        put("cookie", sp.cookie)
                        put("headers", JSONObject(sp.headers))
                    })
                }
                put("streams", specArr)
            }
            srcArr.put(sObj)
        }
        put("sources", srcArr)
    }

    private fun deserializeChannel(obj: JSONObject): Channel? {
        val name = obj.optString("name", "").trim()
        val normalizedName = obj.optString("normalizedName", "").trim()
        if (name.isEmpty() || normalizedName.isEmpty()) return null

        val langsArr = obj.optJSONArray("languages") ?: JSONArray()
        val langs = buildList(langsArr.length()) {
            for (i in 0 until langsArr.length()) {
                val l = langsArr.optString(i, "")
                if (l.isNotEmpty()) add(l)
            }
        }
        val srcArr = obj.optJSONArray("sources") ?: JSONArray()
        val sources = buildList(srcArr.length()) {
            for (i in 0 until srcArr.length()) {
                val sObj = srcArr.optJSONObject(i) ?: continue
                val specArr = sObj.optJSONArray("streams") ?: JSONArray()
                val specs = buildList(specArr.length()) {
                    for (j in 0 until specArr.length()) {
                        val sp = specArr.optJSONObject(j) ?: continue
                        val hdrObj = sp.optJSONObject("headers")
                        val hdrs = if (hdrObj != null) {
                            buildMap {
                                val keys = hdrObj.keys()
                                while (keys.hasNext()) {
                                    val k = keys.next()
                                    put(k, hdrObj.optString(k, ""))
                                }
                            }
                        } else emptyMap()
                        add(
                            RawStreamSpec(
                                url = sp.optString("url", ""),
                                title = sp.optString("title", ""),
                                poster = sp.optString("poster", ""),
                                nation = sp.optString("nation", ""),
                                licenseUrl = sp.optString("licenseUrl", ""),
                                userAgent = sp.optString("userAgent", ""),
                                cookie = sp.optString("cookie", ""),
                                headers = hdrs
                            )
                        )
                    }
                }
                add(
                    StreamSource(
                        addonBase = sObj.optString("addonBase", ""),
                        rawCncId = sObj.optString("rawCncId", ""),
                        provider = sObj.optString("provider", ""),
                        streams = specs
                    )
                )
            }
        }
        if (sources.isEmpty()) return null
        return Channel(
            number = obj.optInt("number", 0),
            name = name,
            normalizedName = normalizedName,
            category = obj.optString("category", "Others"),
            languages = langs.ifEmpty { listOf("Others") },
            isHd = obj.optBoolean("isHd", false),
            poster = obj.optString("poster", ""),
            sources = sources
        )
    }

    companion object {
        const val JIO_V30_CHANNEL_LIST_URL =
            "https://jiotv.data.cdn.jio.com/apis/v3.0/getMobileChannelList/get/?os=android&devicetype=phone&usertype=tvYR7NSNn7rymo3F"
        private const val JIO_CACHE_MAX_AGE_MS = 30L * 24L * 60L * 60L * 1000L

        private val ALNUM_REGEX = Regex("[^a-z0-9]")

        private val JIO_LANG_MAP = mapOf(
            "1" to "Hindi", "2" to "Marathi", "3" to "Punjabi", "4" to "Urdu",
            "5" to "Bengali", "6" to "English", "7" to "Malayalam", "8" to "Tamil",
            "9" to "Gujarati", "10" to "Odia", "11" to "Telugu", "12" to "Bhojpuri",
            "13" to "Kannada", "14" to "Assamese", "15" to "Nepali", "16" to "French"
        )

        private val TEST_CHANNEL_NAMES = setOf(
            "plus test 1",
            "plus test2 hd",
            "plustest3hd",
            "test tv+"
        )

        private val CATEGORY_ALIASES = mapOf(
            "business news" to "Business"
        )

        private val PREFERRED_CATEGORY_ORDER = listOf(
            "News",
            "Entertainment",
            "Movies",
            "Music",
            "Sports",
            "Kids",
            "Infotainment",
            "Lifestyle",
            "Devotional",
            "Educational",
            "Business",
            "Comedy",
            "Shopping"
        )

        private val HD_REGEX = Regex("(\\bHD\\+?\\b|\\bHD\\b|HD\\+?$)", RegexOption.IGNORE_CASE)

        fun shouldRefresh(
            nowMs: Long,
            lastSyncMs: Long,
            interval: RefreshInterval,
            hasCache: Boolean
        ): Boolean {
            if (!hasCache) return true
            if (interval == RefreshInterval.NEVER) return false
            return (nowMs - lastSyncMs) >= interval.maxAgeMs
        }

        fun deriveAddonBase(manifestUrl: String): String {
            val trimmed = manifestUrl.trim().trimEnd('/')
            return if (trimmed.endsWith("/manifest.json", ignoreCase = true)) {
                trimmed.dropLast("/manifest.json".length)
            } else {
                trimmed
            }
        }

        fun normalizeCategory(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return "Others"
            return CATEGORY_ALIASES[trimmed.lowercase()] ?: trimmed
        }

        fun isHdName(name: String): Boolean = HD_REGEX.containsMatchIn(name)

        /**
         * Streams `"metas": [ {...}, {...} ]` one JSON object at a time without loading the full
         * catalog file into memory as a single String/DOM tree.
         */
        internal fun streamMetasArray(reader: Reader, onMeta: (JSONObject) -> Unit) {
            val sb = StringBuilder(2048)
            val keyBuf = StringBuilder(32)
            var foundMetasArray = false
            var inString = false
            var escaped = false
            var arrayDepth = 0
            var objDepth = 0
            var readingKey = false
            var sawMetasKey = false
            var expectMetasArray = false

            var cInt = reader.read()
            while (cInt != -1) {
                val c = cInt.toChar()
                if (!foundMetasArray) {
                    if (inString) {
                        if (escaped) {
                            escaped = false
                        } else if (c == '\\') {
                            escaped = true
                        } else if (c == '"') {
                            inString = false
                            readingKey = false
                            sawMetasKey = (keyBuf.toString() == "metas")
                            expectMetasArray = false
                        } else if (readingKey) {
                            keyBuf.append(c)
                        }
                    } else {
                        when {
                            c == '"' -> {
                                inString = true
                                keyBuf.setLength(0)
                                readingKey = true
                                sawMetasKey = false
                                expectMetasArray = false
                            }
                            c == ':' && sawMetasKey -> {
                                expectMetasArray = true
                                sawMetasKey = false
                            }
                            c == '[' && expectMetasArray -> {
                                foundMetasArray = true
                                arrayDepth = 1
                            }
                            !c.isWhitespace() -> {
                                sawMetasKey = false
                                expectMetasArray = false
                            }
                        }
                    }
                    cInt = reader.read()
                    continue
                }

                // Inside "metas": [ ... ]
                if (objDepth > 0) {
                    sb.append(c)
                    if (inString) {
                        if (escaped) {
                            escaped = false
                        } else if (c == '\\') {
                            escaped = true
                        } else if (c == '"') {
                            inString = false
                        }
                    } else {
                        when (c) {
                            '"' -> inString = true
                            '{' -> objDepth++
                            '}' -> {
                                objDepth--
                                if (objDepth == 0) {
                                    try {
                                        onMeta(JSONObject(sb.toString()))
                                    } catch (_: Exception) {
                                        // Skip malformed individual entry
                                    }
                                    sb.setLength(0)
                                }
                            }
                        }
                    }
                } else {
                    if (inString) {
                        if (escaped) escaped = false
                        else if (c == '\\') escaped = true
                        else if (c == '"') inString = false
                    } else {
                        when (c) {
                            '"' -> inString = true
                            '{' -> {
                                objDepth = 1
                                sb.setLength(0)
                                sb.append('{')
                            }
                            '[' -> arrayDepth++
                            ']' -> {
                                arrayDepth--
                                if (arrayDepth <= 0) return
                            }
                        }
                    }
                }
                cInt = reader.read()
            }
        }
    }
}
