package app.cnctv.player

import app.cnctv.data.model.Channel
import app.cnctv.data.model.RawStreamSpec
import app.cnctv.data.model.StreamSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamResolverTest {

    @Test
    fun prefers_dash_clearkey_over_hls_for_jioTvPlus_and_sets_ott_navigator_ua() {
        val channel = Channel(
            number = 1,
            name = "IND 24",
            normalizedName = "ind 24",
            category = "News",
            languages = listOf("Hindi"),
            isHd = false,
            poster = "",
            sources = listOf(
                StreamSource(
                    addonBase = "https://cncverse.dpdns.org/u/tok",
                    rawCncId = "cnc:abc",
                    provider = "JioTvPlus",
                    streams = listOf(
                        RawStreamSpec(
                            url = "https://sxcce.dpdns.org/jtv/301007.m3u8",
                            title = "IND 24",
                            poster = "",
                            nation = "News",
                            licenseUrl = "",
                            userAgent = "",
                            cookie = "",
                            headers = emptyMap()
                        ),
                        RawStreamSpec(
                            url = "https://sxcce.dpdns.org/jtv/sun/301007.mpd",
                            title = "IND 24",
                            poster = "",
                            nation = "News",
                            licenseUrl = "https://sxcce.dpdns.org/jtv/ck/301007",
                            userAgent = "",
                            cookie = "",
                            headers = emptyMap()
                        )
                    )
                )
            )
        )

        val candidates = StreamResolver.buildDirectCandidates(channel)
        assertEquals(2, candidates.size)
        val first = candidates[0] as PlaybackCandidate.DirectDashClearKey
        assertEquals("https://sxcce.dpdns.org/jtv/sun/301007.mpd", first.url)
        assertEquals("https://sxcce.dpdns.org/jtv/ck/301007", first.licenseUrl)
        assertEquals(StreamResolver.JTV_DEFAULT_UA, first.userAgent)

        val second = candidates[1] as PlaybackCandidate.DirectHls
        assertEquals("https://sxcce.dpdns.org/jtv/301007.m3u8", second.url)
        assertEquals(StreamResolver.JTV_DEFAULT_UA, second.userAgent)
    }

    @Test
    fun builds_widevine_candidate_with_hotstar_ua_and_cookie_for_jioHotstar2() {
        val channel = Channel(
            number = 2,
            name = "Star Suvarna",
            normalizedName = "star suvarna",
            category = "Entertainment",
            languages = listOf("Kannada"),
            isHd = false,
            poster = "",
            sources = listOf(
                StreamSource(
                    addonBase = "https://cncverse.dpdns.org/u/tok",
                    rawCncId = "cnc:hs1",
                    provider = "JioHotstar2",
                    streams = listOf(
                        RawStreamSpec(
                            url = "https://livetv.hotstar.com/mp1/index.mpd",
                            title = "Star Suvarna",
                            poster = "",
                            nation = "Entertainment",
                            licenseUrl = "https://alex4528.site/jiohotstar/license?id=126",
                            userAgent = "Hotstar;in.startv.hotstar/25",
                            cookie = "hdntl=exp=999",
                            headers = emptyMap()
                        )
                    )
                )
            )
        )

        val candidates = StreamResolver.buildDirectCandidates(channel)
        assertEquals(1, candidates.size)
        val wv = candidates[0] as PlaybackCandidate.DirectDashWidevine
        assertEquals("https://livetv.hotstar.com/mp1/index.mpd", wv.url)
        assertEquals("https://alex4528.site/jiohotstar/license?id=126", wv.licenseUrl)
        assertEquals("Hotstar;in.startv.hotstar/25", wv.userAgent)
        assertEquals("hdntl=exp=999", wv.cookie)
    }

    @Test
    fun orders_direct_candidates_across_merged_sources_before_any_bridge_call() {
        val channel = Channel(
            number = 3,
            name = "Star Plus",
            normalizedName = "star plus",
            category = "Entertainment",
            languages = listOf("Hindi"),
            isHd = false,
            poster = "",
            sources = listOf(
                StreamSource(
                    addonBase = "https://cncverse.dpdns.org/u/tok",
                    rawCncId = "cnc:hs",
                    provider = "JioHotstar2",
                    streams = listOf(
                        RawStreamSpec("https://hs.example/a.mpd", "Star Plus", "", "Entertainment", "https://hs.example/lic", "HS", "c=1", emptyMap())
                    )
                ),
                StreamSource(
                    addonBase = "https://cncverse.dpdns.org/u/tok",
                    rawCncId = "cnc:jtv",
                    provider = "JioTvPlus",
                    streams = listOf(
                        RawStreamSpec("https://sxcce.dpdns.org/jtv/302084.m3u8", "Star Plus", "", "Entertainment", "", "", "", emptyMap())
                    )
                )
            )
        )

        val candidates = StreamResolver.buildDirectCandidates(channel)
        assertEquals(2, candidates.size)
        // Default priority: JioTvPlus first, then JioHotstar2
        assertTrue(candidates[0] is PlaybackCandidate.DirectHls)
        assertTrue(candidates[1] is PlaybackCandidate.DirectDashWidevine)
    }

    @Test
    fun parseBridgeStreamResponse_strips_donation_externalUrl_and_returns_proxy_hls() {
        val responseJson = """
            {
              "streams": [
                {
                  "title": "support",
                  "name": "support the project!",
                  "externalUrl": "https://cncverse.pages.dev"
                },
                {
                  "title": "HLS",
                  "name": "Auto",
                  "url": "https://sxcce.dpdns.org/jtv/301007.m3u8",
                  "behaviorHints": {
                    "proxyHeaders": {
                      "request": {
                        "User-Agent": "OTT Navigator/1.7.1.4"
                      }
                    }
                  }
                },
                {
                  "title": "DASH proxy",
                  "name": "1080p",
                  "url": "http://13.140.224.57:8095/d/live.m3u8?t=tok123"
                }
              ]
            }
        """.trimIndent()

        val bridgeStreams = StreamResolver.parseBridgeStreamResponse(responseJson)
        assertEquals(2, bridgeStreams.size)
        // Prefer bridge proxy HLS (pre-decrypted 1080p multi-bitrate) first as fallback
        assertTrue(bridgeStreams[0] is PlaybackCandidate.BridgeProxyHls)
        assertEquals("http://13.140.224.57:8095/d/live.m3u8?t=tok123", bridgeStreams[0].url)
        assertEquals("https://sxcce.dpdns.org/jtv/301007.m3u8", bridgeStreams[1].url)
        assertEquals("OTT Navigator/1.7.1.4", bridgeStreams[1].userAgent)
    }

    @Test
    fun playback_session_isolates_generations_and_advances_all_bridge_sources() {
        val ch = Channel(
            number = 1,
            name = "Star Plus",
            normalizedName = "star plus",
            category = "Entertainment",
            languages = listOf("Hindi"),
            isHd = false,
            poster = "",
            sources = listOf(
                StreamSource("https://a.org/u/t", "cnc:1", "JioHotstar2", emptyList()),
                StreamSource("https://a.org/u/t", "cnc:2", "JioTvPlus", emptyList())
            )
        )
        val session = PlaybackSession()
        val g1 = session.startNewTune(ch)
        assertTrue(session.isActiveGeneration(g1))

        // Next source to fetch for bridge fallback follows JioTvPlus (idx 1) then JioHotstar2 (idx 0)
        assertEquals(1, session.nextBridgeSourceIndex(g1))
        assertEquals(0, session.nextBridgeSourceIndex(g1))
        assertEquals(-1, session.nextBridgeSourceIndex(g1))

        // Rapid zap invalidates g1
        val g2 = session.startNewTune(ch)
        assertTrue(!session.isActiveGeneration(g1))
        assertEquals(-1, session.nextBridgeSourceIndex(g1))
        assertEquals(1, session.nextBridgeSourceIndex(g2))
    }

    @Test
    fun orders_jioTvPlus_before_jioHotstar2_by_default_and_honors_preferred_provider() {
        val channel = Channel(
            number = 10,
            name = "Star Plus",
            normalizedName = "star plus",
            category = "Entertainment",
            languages = listOf("Hindi"),
            isHd = false,
            poster = "",
            sources = listOf(
                StreamSource(
                    "https://a.org/u/t", "cnc:hs", "JioHotstar2",
                    listOf(RawStreamSpec("https://hs.example/a.mpd", "Star Plus", "", "Entertainment", "https://hs.example/lic", "HS", "c=1", emptyMap()))
                ),
                StreamSource(
                    "https://a.org/u/t", "cnc:jtv", "JioTvPlus",
                    listOf(RawStreamSpec("https://sxcce.dpdns.org/jtv/302084.m3u8", "Star Plus", "", "Entertainment", "", "", "", emptyMap()))
                )
            )
        )

        val defaultOrder = StreamResolver.buildDirectCandidates(channel, preferredProvider = null)
        assertEquals("JioTvPlus", defaultOrder[0].provider)
        assertEquals("JioHotstar2", defaultOrder[1].provider)

        val preferredOrder = StreamResolver.buildDirectCandidates(channel, preferredProvider = "JioHotstar2")
        assertEquals("JioHotstar2", preferredOrder[0].provider)
        assertEquals("JioTvPlus", preferredOrder[1].provider)
    }
}
