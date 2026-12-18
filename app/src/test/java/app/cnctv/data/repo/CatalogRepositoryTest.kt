package app.cnctv.data.repo

import app.cnctv.data.lang.LanguageClassifier
import app.cnctv.data.model.FilterMode
import app.cnctv.data.model.RefreshInterval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.Base64

class CatalogRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val classifier = LanguageClassifier(
        """
        {
          "star plus": ["Hindi"],
          "star plus hd": ["Hindi"],
          "discovery channel": ["Hindi", "English", "Bengali"],
          "sun tv": ["Tamil"]
        }
        """.trimIndent()
    )

    private fun cncId(provider: String, jsonPayload: String): String {
        val raw = "$provider::$jsonPayload"
        return "cnc:" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw.toByteArray(Charsets.UTF_8))
    }

    private fun fakeFetcher(responses: Map<String, Result<String>>): HttpStreamFetcher =
        object : HttpStreamFetcher {
            override fun openStream(url: String): InputStream {
                val res = responses[url] ?: throw IllegalArgumentException("Unexpected URL: $url")
                return ByteArrayInputStream(res.getOrThrow().toByteArray(Charsets.UTF_8))
            }
        }

    @Test
    fun merges_duplicate_channel_names_across_catalogs_preserving_fallback_sources() {
        val base = "https://example.org/u/tok"
        val manifest = """{"catalogs":[{"type":"tv","id":"cat_hs"},{"type":"tv","id":"cat_jtv"}]}"""
        val idHs = cncId("JioHotstar2", """{"url":"https://hs.example/star.mpd","title":"Star Plus","poster":"p1","nation":"Entertainment","licenseUrl":"https://hs.example/lic","userAgent":"HS","cookie":"c=1","headers":{}}""")
        val idJtv = cncId("JioTvPlus", """[{"url":"https://jtv.example/star.mpd","title":"Star Plus","poster":"p2","nation":"Entertainment","licenseUrl":"https://jtv.example/ck","userAgent":"","cookie":"","headers":{}}]""")
        val catHs = """{"metas":[{"id":"$idHs","type":"tv","name":"Star Plus","poster":"p1"}]}"""
        val catJtv = """{"metas":[{"id":"$idJtv","type":"tv","name":"Star Plus","poster":"p2"}]}"""

        val repo = CatalogRepository(
            cacheFile = tempFolder.newFile("cache.json"),
            classifier = classifier,
            fetcher = fakeFetcher(
                mapOf(
                    "$base/manifest.json" to Result.success(manifest),
                    "$base/catalog/tv/cat_hs.json" to Result.success(catHs),
                    "$base/catalog/tv/cat_jtv.json" to Result.success(catJtv)
                )
            )
        )

        val result = repo.refreshFromManifests(listOf("$base/manifest.json"))
        assertTrue(result.isSuccess)
        val channels = result.getOrThrow()
        assertEquals(1, channels.size)
        assertEquals("Star Plus", channels[0].name)
        assertEquals(2, channels[0].sources.size)
        assertEquals("JioHotstar2", channels[0].sources[0].provider)
        assertEquals("JioTvPlus", channels[0].sources[1].provider)
    }

    @Test
    fun keeps_hd_and_sd_channels_separate_when_merging() {
        val base = "https://example.org/u/tok"
        val manifest = """{"catalogs":[{"type":"tv","id":"cat_jtv"}]}"""
        val idSd = cncId("JioTvPlus", """[{"url":"https://jtv.example/sd.m3u8","nation":"Entertainment"}]""")
        val idHd = cncId("JioTvPlus", """[{"url":"https://jtv.example/hd.m3u8","nation":"Entertainment"}]""")
        val cat = """{"metas":[{"id":"$idSd","name":"Star Plus","poster":"p1"},{"id":"$idHd","name":"Star Plus HD","poster":"p2"}]}"""

        val repo = CatalogRepository(
            cacheFile = tempFolder.newFile("cache.json"),
            classifier = classifier,
            fetcher = fakeFetcher(
                mapOf(
                    "$base/manifest.json" to Result.success(manifest),
                    "$base/catalog/tv/cat_jtv.json" to Result.success(cat)
                )
            )
        )

        val channels = repo.refreshFromManifests(listOf("$base/manifest.json")).getOrThrow()
        assertEquals(2, channels.size)
        assertFalse(channels[0].isHd)
        assertTrue(channels[1].isHd)
    }

    @Test
    fun filters_out_test_channels_and_maps_unknown_category_and_language_to_others() {
        val base = "https://example.org/u/tok"
        val manifest = """{"catalogs":[{"type":"tv","id":"cat_jtv"}]}"""
        val idTest = cncId("JioTvPlus", """[{"url":"https://jtv.example/t.m3u8","nation":"News"}]""")
        val idUnknown = cncId("JioTvPlus", """[{"url":"https://jtv.example/u.m3u8","nation":""}]""")
        val idBizNews = cncId("JioTvPlus", """[{"url":"https://jtv.example/b.m3u8","nation":"Business News"}]""")
        val cat = """{"metas":[
            {"id":"$idTest","name":"Plus Test2 HD","poster":""},
            {"id":"$idUnknown","name":"Zeta Mystery TV","poster":""},
            {"id":"$idBizNews","name":"R Business","poster":""}
        ]}"""

        val repo = CatalogRepository(
            cacheFile = tempFolder.newFile("cache.json"),
            classifier = classifier,
            fetcher = fakeFetcher(
                mapOf(
                    "$base/manifest.json" to Result.success(manifest),
                    "$base/catalog/tv/cat_jtv.json" to Result.success(cat)
                )
            )
        )

        val channels = repo.refreshFromManifests(listOf("$base/manifest.json")).getOrThrow()
        assertEquals(2, channels.size)
        val unknown = channels.first { it.name == "Zeta Mystery TV" }
        assertEquals("Others", unknown.category)
        assertEquals(listOf("Others"), unknown.languages)
        val biz = channels.first { it.name == "R Business" }
        assertEquals("Business", biz.category)
    }

    @Test
    fun excludes_languages_while_keeping_multilang_channel_with_non_excluded_language() {
        val base = "https://example.org/u/tok"
        val manifest = """{"catalogs":[{"type":"tv","id":"cat_jtv"}]}"""
        val idDisc = cncId("JioTvPlus", """[{"url":"https://jtv.example/d.m3u8","nation":"Infotainment"}]""")
        val idSun = cncId("JioTvPlus", """[{"url":"https://jtv.example/s.mpd","nation":"Entertainment"}]""")
        val cat = """{"metas":[
            {"id":"$idDisc","name":"Discovery Channel","poster":""},
            {"id":"$idSun","name":"Sun TV","poster":""}
        ]}"""

        val repo = CatalogRepository(
            cacheFile = tempFolder.newFile("cache.json"),
            classifier = classifier,
            fetcher = fakeFetcher(
                mapOf(
                    "$base/manifest.json" to Result.success(manifest),
                    "$base/catalog/tv/cat_jtv.json" to Result.success(cat)
                )
            )
        )

        val channels = repo.refreshFromManifests(listOf("$base/manifest.json")).getOrThrow()
        val excluded = setOf("Tamil", "Bengali")

        val entLangs = repo.buildLanguagesForCategory(channels, "Entertainment", excluded)
        assertEquals(emptyList<String>(), entLangs)

        val infoLangs = repo.buildLanguagesForCategory(channels, "Infotainment", excluded)
        assertEquals(listOf("Hindi", "English"), infoLangs)

        val hindiInfotainment = repo.filterChannels(
            channels = channels,
            filterMode = FilterMode.Category("Infotainment", "Hindi"),
            excludedLanguages = excluded,
            favourites = emptySet(),
            recentNames = emptyList()
        )
        assertEquals(listOf("Discovery Channel"), hindiInfotainment.map { it.name })
    }

    @Test
    fun no_language_filter_mode_combines_only_non_excluded_languages_for_category() {
        val base = "https://example.org/u/tok"
        val manifest = """{"catalogs":[{"type":"tv","id":"cat_jtv"}]}"""
        val idStar = cncId("JioTvPlus", """[{"url":"https://jtv.example/sp.m3u8","nation":"Entertainment"}]""")
        val idSun = cncId("JioTvPlus", """[{"url":"https://jtv.example/sun.mpd","nation":"Entertainment"}]""")
        val cat = """{"metas":[
            {"id":"$idStar","name":"Star Plus","poster":""},
            {"id":"$idSun","name":"Sun TV","poster":""}
        ]}"""

        val repo = CatalogRepository(
            cacheFile = tempFolder.newFile("cache.json"),
            classifier = classifier,
            fetcher = fakeFetcher(
                mapOf(
                    "$base/manifest.json" to Result.success(manifest),
                    "$base/catalog/tv/cat_jtv.json" to Result.success(cat)
                )
            )
        )

        val channels = repo.refreshFromManifests(listOf("$base/manifest.json")).getOrThrow()
        val combined = repo.filterChannels(
            channels = channels,
            filterMode = FilterMode.Category("Entertainment", language = null),
            excludedLanguages = setOf("Tamil"),
            favourites = emptySet(),
            recentNames = emptyList()
        )
        assertEquals(listOf("Star Plus"), combined.map { it.name })
    }

    @Test
    fun preserves_existing_cache_when_manifest_refresh_fails_or_returns_empty() {
        val cacheFile = tempFolder.newFile("cache.json")
        val base = "https://example.org/u/tok"
        val manifest = """{"catalogs":[{"type":"tv","id":"cat_jtv"}]}"""
        val idStar = cncId("JioTvPlus", """[{"url":"https://jtv.example/sp.m3u8","nation":"Entertainment"}]""")
        val cat = """{"metas":[{"id":"$idStar","name":"Star Plus","poster":"p1"}]}"""

        val goodRepo = CatalogRepository(
            cacheFile = cacheFile,
            classifier = classifier,
            fetcher = fakeFetcher(
                mapOf(
                    "$base/manifest.json" to Result.success(manifest),
                    "$base/catalog/tv/cat_jtv.json" to Result.success(cat)
                )
            )
        )
        assertTrue(goodRepo.refreshFromManifests(listOf("$base/manifest.json")).isSuccess)

        val failingRepo = CatalogRepository(
            cacheFile = cacheFile,
            classifier = classifier,
            fetcher = fakeFetcher(
                mapOf(
                    "$base/manifest.json" to Result.failure(RuntimeException("network down"))
                )
            )
        )
        val failRes = failingRepo.refreshFromManifests(listOf("$base/manifest.json"))
        assertTrue(failRes.isFailure)

        val cached = failingRepo.loadCachedCatalogs()
        assertEquals(1, cached.size)
        assertEquals("Star Plus", cached[0].name)
    }

    @Test
    fun preserves_existing_cache_when_one_of_multiple_manifests_fails() {
        val cacheFile = tempFolder.newFile("cache_partial.json")
        val base1 = "https://example.org/u/m1"
        val base2 = "https://example.org/u/m2"
        val idStar = cncId("JioTvPlus", """[{"url":"https://jtv.example/sp.m3u8","nation":"Entertainment"}]""")
        val idSun = cncId("JioTvPlus", """[{"url":"https://jtv.example/sun.mpd","nation":"Entertainment"}]""")
        val manifest1 = """{"catalogs":[{"type":"tv","id":"c1"}]}"""
        val manifest2 = """{"catalogs":[{"type":"tv","id":"c2"}]}"""
        val cat1 = """{"metas":[{"id":"$idStar","name":"Star Plus","poster":"p1"}]}"""
        val cat2 = """{"metas":[{"id":"$idSun","name":"Sun TV","poster":"p2"}]}"""

        val initialRepo = CatalogRepository(
            cacheFile = cacheFile,
            classifier = classifier,
            fetcher = fakeFetcher(
                mapOf(
                    "$base1/manifest.json" to Result.success(manifest1),
                    "$base1/catalog/tv/c1.json" to Result.success(cat1),
                    "$base2/manifest.json" to Result.success(manifest2),
                    "$base2/catalog/tv/c2.json" to Result.success(cat2)
                )
            )
        )
        assertEquals(2, initialRepo.refreshFromManifests(listOf("$base1/manifest.json", "$base2/manifest.json")).getOrThrow().size)

        val partialFailRepo = CatalogRepository(
            cacheFile = cacheFile,
            classifier = classifier,
            fetcher = fakeFetcher(
                mapOf(
                    "$base1/manifest.json" to Result.success(manifest1),
                    "$base1/catalog/tv/c1.json" to Result.success(cat1),
                    "$base2/manifest.json" to Result.failure(RuntimeException("m2 down"))
                )
            )
        )
        val partialRes = partialFailRepo.refreshFromManifests(listOf("$base1/manifest.json", "$base2/manifest.json"))
        assertTrue(partialRes.isFailure)
        assertEquals(2, partialFailRepo.loadCachedCatalogs().size)
    }

    @Test
    fun streamMetasArray_ignores_string_value_named_metas_before_real_metas_array() {
        val idStar = cncId("JioTvPlus", """[{"url":"https://jtv.example/sp.m3u8","nation":"Entertainment"}]""")
        val trickyJson = """{"description":"metas","other":[1,2,3],"metas":[{"id":"$idStar","name":"Star Plus","poster":"p1"}]}"""
        val parsedNames = mutableListOf<String>()
        CatalogRepository.streamMetasArray(trickyJson.reader()) { obj ->
            parsedNames.add(obj.getString("name"))
        }
        assertEquals(listOf("Star Plus"), parsedNames)
    }

    @Test
    fun assigns_jiotv_stb_channel_numbers_and_sorts_ascending() {
        val base = "https://example.org/u/tok"
        val manifest = """{"catalogs":[{"type":"tv","id":"cat_jtv"}]}"""
        val idSab = cncId("JioTvPlus", """[{"url":"https://jtv.example/sab.m3u8","nation":"Entertainment"}]""")
        val idColors = cncId("JioTvPlus", """[{"url":"https://jtv.example/col.m3u8","nation":"Entertainment"}]""")
        val idExtra = cncId("JioTvPlus", """[{"url":"https://jtv.example/ex.m3u8","nation":"Entertainment"}]""")
        val cat = """{"metas":[
            {"id":"$idSab","name":"Sony SAB","poster":""},
            {"id":"$idExtra","name":"Unlisted Channel","poster":""},
            {"id":"$idColors","name":"Colors HD","poster":""}
        ]}"""
        val jioList = """{"result":[
            {"channel_id":144,"channel_name":"Colors HD","stbChannelNumber":1304,"channelLanguageId":1},
            {"channel_id":154,"channel_name":"Sony SAB","stbChannelNumber":1313,"channelLanguageId":1}
        ]}"""

        val repo = CatalogRepository(
            cacheFile = tempFolder.newFile("cache_nums.json"),
            classifier = classifier,
            fetcher = fakeFetcher(
                mapOf(
                    "$base/manifest.json" to Result.success(manifest),
                    "$base/catalog/tv/cat_jtv.json" to Result.success(cat),
                    CatalogRepository.JIO_V30_CHANNEL_LIST_URL to Result.success(jioList)
                )
            )
        )

        val channels = repo.refreshFromManifests(listOf("$base/manifest.json")).getOrThrow()
        assertEquals(listOf("Colors HD", "Sony SAB", "Unlisted Channel"), channels.map { it.name })
        assertEquals(144, channels[0].number)
        assertEquals(154, channels[1].number)
        assertTrue(channels[2].number in 1..9999)
    }

    @Test
    fun ignores_sentinel_stb_numbers_above_9999_and_keeps_fallback_in_4_digit_range() {
        val base = "https://example.org/u/tok"
        val manifest = """{"catalogs":[{"type":"tv","id":"cat_jtv"}]}"""
        val idAaj = cncId("JioTvPlus", """[{"url":"https://jtv.example/aaj.m3u8","nation":"News"}]""")
        val idSentinel = cncId("JioTvPlus", """[{"url":"https://jtv.example/sent.m3u8","nation":"News"}]""")
        val idExtra = cncId("JioTvPlus", """[{"url":"https://jtv.example/ex.m3u8","nation":"News"}]""")
        val cat = """{"metas":[
            {"id":"$idAaj","name":"Aaj Tak","poster":""},
            {"id":"$idSentinel","name":"Test Sentinel","poster":""},
            {"id":"$idExtra","name":"Extra Channel","poster":""}
        ]}"""
        val jioList = """{"result":[
            {"channel_id":173,"channel_name":"Aaj Tak","stbChannelNumber":1001,"channelLanguageId":1},
            {"channel_id":1062,"channel_name":"Test Sentinel","stbChannelNumber":100001,"channelLanguageId":1},
            {"channel_id":3542,"channel_name":"TV5 Chefs","stbChannelNumber":9999,"channelLanguageId":1}
        ]}"""

        val repo = CatalogRepository(
            cacheFile = tempFolder.newFile("cache_sentinel.json"),
            classifier = classifier,
            fetcher = fakeFetcher(
                mapOf(
                    "$base/manifest.json" to Result.success(manifest),
                    "$base/catalog/tv/cat_jtv.json" to Result.success(cat),
                    CatalogRepository.JIO_V30_CHANNEL_LIST_URL to Result.success(jioList)
                )
            )
        )

        val channels = repo.refreshFromManifests(listOf("$base/manifest.json")).getOrThrow()
        assertEquals(173, channels.first { it.name == "Aaj Tak" }.number)
        assertTrue(channels.all { it.number in 1..9999 })
    }

    @Test
    fun buildCategories_respects_hidden_categories_and_custom_order() {
        val base = "https://example.org/u/tok"
        val manifest = """{"catalogs":[{"type":"tv","id":"cat_jtv"}]}"""
        val id1 = cncId("JioTvPlus", """[{"url":"https://jtv.example/1.m3u8","nation":"News"}]""")
        val id2 = cncId("JioTvPlus", """[{"url":"https://jtv.example/2.m3u8","nation":"Sports"}]""")
        val id3 = cncId("JioTvPlus", """[{"url":"https://jtv.example/3.m3u8","nation":"Movies"}]""")
        val cat = """{"metas":[
            {"id":"$id1","name":"Aaj Tak","poster":""},
            {"id":"$id2","name":"Star Sports","poster":""},
            {"id":"$id3","name":"Star Gold","poster":""}
        ]}"""

        val repo = CatalogRepository(
            cacheFile = tempFolder.newFile("cache_cats.json"),
            classifier = classifier,
            fetcher = fakeFetcher(
                mapOf(
                    "$base/manifest.json" to Result.success(manifest),
                    "$base/catalog/tv/cat_jtv.json" to Result.success(cat)
                )
            )
        )

        val channels = repo.refreshFromManifests(listOf("$base/manifest.json")).getOrThrow()
        val ordered = repo.buildCategories(
            channels = channels,
            excludedLanguages = emptySet(),
            hiddenCategories = setOf("Movies"),
            categoryOrder = listOf("Sports", "News")
        )
        assertEquals(listOf("Sports", "News"), ordered)
    }
}
