package app.cnctv.player

import app.cnctv.data.model.Channel
import org.json.JSONObject

sealed class PlaybackCandidate {
    abstract val url: String
    abstract val userAgent: String
    abstract val cookie: String
    abstract val headers: Map<String, String>
    abstract val sourceIndex: Int
    abstract val provider: String

    data class DirectDashClearKey(
        override val url: String,
        val licenseUrl: String,
        override val userAgent: String,
        override val cookie: String,
        override val headers: Map<String, String>,
        override val sourceIndex: Int,
        override val provider: String = "JioTvPlus"
    ) : PlaybackCandidate()

    data class DirectDashWidevine(
        override val url: String,
        val licenseUrl: String,
        override val userAgent: String,
        override val cookie: String,
        override val headers: Map<String, String>,
        override val sourceIndex: Int,
        override val provider: String = "JioHotstar2"
    ) : PlaybackCandidate()

    data class DirectHls(
        override val url: String,
        override val userAgent: String,
        override val cookie: String,
        override val headers: Map<String, String>,
        override val sourceIndex: Int,
        override val provider: String = "JioTvPlus"
    ) : PlaybackCandidate()

    data class BridgeProxyHls(
        override val url: String,
        override val userAgent: String,
        override val cookie: String,
        override val headers: Map<String, String>,
        override val sourceIndex: Int,
        override val provider: String = "Bridge"
    ) : PlaybackCandidate()
}

object StreamResolver {

    const val JTV_DEFAULT_UA =
        "OTT Navigator/1.7.1.4 (Linux;Android 13; en; 1fin92n)"

    fun orderSourcesForChannel(
        channel: Channel,
        preferredProvider: String? = null
    ): List<Pair<Int, app.cnctv.data.model.StreamSource>> {
        return channel.sources.mapIndexed { idx, src -> idx to src }
            .sortedBy { (_, src) ->
                when {
                    !preferredProvider.isNullOrBlank() &&
                        src.provider.equals(preferredProvider, ignoreCase = true) -> 0
                    src.provider.equals("JioTvPlus", ignoreCase = true) -> 1
                    src.provider.equals("JioHotstar2", ignoreCase = true) -> 2
                    else -> 3
                }
            }
    }

    fun buildDirectCandidates(
        channel: Channel,
        preferredProvider: String? = null
    ): List<PlaybackCandidate> {
        val result = ArrayList<PlaybackCandidate>()
        for ((sourceIdx, source) in orderSourcesForChannel(channel, preferredProvider)) {
            val dashList = ArrayList<PlaybackCandidate>()
            val hlsList = ArrayList<PlaybackCandidate>()

            for (spec in source.streams) {
                val url = spec.url.trim()
                if (url.isEmpty()) continue
                val defaultUa = if (source.provider.equals("JioTvPlus", ignoreCase = true)) {
                    JTV_DEFAULT_UA
                } else {
                    ""
                }
                val ua = spec.userAgent.ifBlank { defaultUa }
                val isDash = url.contains(".mpd", ignoreCase = true)

                if (isDash) {
                    val isWidevine = source.provider.contains("Hotstar", ignoreCase = true) ||
                        spec.licenseUrl.contains("hotstar", ignoreCase = true) ||
                        spec.cookie.isNotBlank()
                    if (isWidevine && spec.licenseUrl.isNotBlank()) {
                        dashList.add(
                            PlaybackCandidate.DirectDashWidevine(
                                url = url,
                                licenseUrl = spec.licenseUrl,
                                userAgent = ua,
                                cookie = spec.cookie,
                                headers = spec.headers,
                                sourceIndex = sourceIdx,
                                provider = source.provider
                            )
                        )
                    } else {
                        dashList.add(
                            PlaybackCandidate.DirectDashClearKey(
                                url = url,
                                licenseUrl = spec.licenseUrl,
                                userAgent = ua,
                                cookie = spec.cookie,
                                headers = spec.headers,
                                sourceIndex = sourceIdx,
                                provider = source.provider
                            )
                        )
                    }
                } else {
                    hlsList.add(
                        PlaybackCandidate.DirectHls(
                            url = url,
                            userAgent = ua,
                            cookie = spec.cookie,
                            headers = spec.headers,
                            sourceIndex = sourceIdx,
                            provider = source.provider
                        )
                    )
                }
            }

            result.addAll(dashList)
            result.addAll(hlsList)
        }
        return result
    }

    fun parseBridgeStreamResponse(
        json: String,
        sourceIndex: Int = 0,
        provider: String = "Bridge"
    ): List<PlaybackCandidate> {
        val root = JSONObject(json)
        val arr = root.optJSONArray("streams") ?: return emptyList()
        val proxyCandidates = ArrayList<PlaybackCandidate>()
        val hlsCandidates = ArrayList<PlaybackCandidate>()

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.has("externalUrl") && obj.optString("url", "").isBlank()) continue
            val url = obj.optString("url", "").trim()
            if (url.isEmpty()) continue

            val reqHeaders = obj.optJSONObject("behaviorHints")
                ?.optJSONObject("proxyHeaders")
                ?.optJSONObject("request")
            val headersMap = LinkedHashMap<String, String>()
            var ua = ""
            var cookie = ""
            if (reqHeaders != null) {
                val keys = reqHeaders.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = reqHeaders.optString(k, "")
                    if (v.isNotEmpty()) {
                        if (k.equals("User-Agent", ignoreCase = true)) ua = v
                        else if (k.equals("Cookie", ignoreCase = true)) cookie = v
                        else headersMap[k] = v
                    }
                }
            }

            val isBridgeProxy = url.contains("/d/live.m3u8") || url.startsWith("http://13.")
            if (isBridgeProxy) {
                proxyCandidates.add(
                    PlaybackCandidate.BridgeProxyHls(
                        url = url,
                        userAgent = ua,
                        cookie = cookie,
                        headers = headersMap,
                        sourceIndex = sourceIndex,
                        provider = provider
                    )
                )
            } else {
                hlsCandidates.add(
                    PlaybackCandidate.DirectHls(
                        url = url,
                        userAgent = ua,
                        cookie = cookie,
                        headers = headersMap,
                        sourceIndex = sourceIndex,
                        provider = provider
                    )
                )
            }
        }
        return proxyCandidates + hlsCandidates
    }
}

class PlaybackSession {
    private var generation: Long = 0L
    private var orderedBridgeIndices: List<Int> = emptyList()
    private var nextBridgePos: Int = 0

    @Synchronized
    fun startNewTune(ch: Channel, preferredProvider: String? = null): Long {
        generation++
        orderedBridgeIndices = StreamResolver.orderSourcesForChannel(ch, preferredProvider).map { it.first }
        nextBridgePos = 0
        return generation
    }

    @Synchronized
    fun invalidate(): Long {
        generation++
        return generation
    }

    @Synchronized
    fun isActiveGeneration(gen: Long): Boolean = gen == generation

    @Synchronized
    fun nextBridgeSourceIndex(gen: Long): Int {
        if (gen != generation) return -1
        if (nextBridgePos >= orderedBridgeIndices.size) return -1
        return orderedBridgeIndices[nextBridgePos++]
    }
}
