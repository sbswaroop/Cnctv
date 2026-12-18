package app.cnctv

import app.cnctv.data.lang.LanguageClassifier
import app.cnctv.data.model.Channel
import app.cnctv.data.model.FilterMode
import app.cnctv.data.model.RawStreamSpec
import app.cnctv.data.model.StreamSource
import app.cnctv.data.prefs.BackupManager
import app.cnctv.data.prefs.ParentalControlManager
import app.cnctv.data.prefs.QrSetupServer
import app.cnctv.data.repo.CatalogRepository
import app.cnctv.data.repo.ChannelRulesManager
import app.cnctv.player.StreamHealthChecker
import app.cnctv.tv.TvLauncherChannelPublisher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class Milestone3EnhancementsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sampleChannel(num: Int, name: String, urls: List<String> = listOf("https://ex.com/$num.m3u8")): Channel =
        Channel(
            number = num,
            name = name,
            normalizedName = name.lowercase(),
            category = "Sports",
            languages = listOf("Hindi"),
            isHd = false,
            poster = "",
            sources = listOf(
                StreamSource(
                    addonBase = "https://ex.com",
                    rawCncId = "cnc:$num",
                    provider = "JioTvPlus",
                    streams = urls.map { u -> RawStreamSpec(u, name, "", "Sports", "", "", "", emptyMap()) }
                )
            )
        )

    @Test
    fun parental_pin_hash_is_deterministic_and_distinct() {
        val h1 = ParentalControlManager.hashPin("1234")
        val h2 = ParentalControlManager.hashPin("1234")
        val h3 = ParentalControlManager.hashPin("4321")
        assertEquals(64, h1.length)
        assertEquals(h1, h2)
        assertNotEquals(h1, h3)
    }

    @Test
    fun remote_channel_rules_validator_accepts_valid_and_rejects_malformed() {
        assertTrue(ChannelRulesManager.isValidRulesJson("""{"aaj tak":["Hindi"],"bbc":["English"]}"""))
        assertFalse(ChannelRulesManager.isValidRulesJson("{}"))
        assertFalse(ChannelRulesManager.isValidRulesJson("""{"aaj tak":[]}"""))
        assertFalse(ChannelRulesManager.isValidRulesJson("not json"))
    }

    @Test
    fun backup_validator_and_qr_form_parser_work_cleanly() {
        assertTrue(BackupManager.validateBackupJson("""{"schemaVersion":2,"manifestUrls":["https://a/manifest.json"]}"""))
        assertFalse(BackupManager.validateBackupJson("""{"unrelated":true}"""))

        val parsed = QrSetupServer.parseFormUrlEncoded("manifests=https%3A%2F%2Fa.org%2Fmanifest.json&epgs=https%3A%2F%2Fb.org%2Fepg.xml")
        assertEquals("https://a.org/manifest.json", parsed["manifests"])
        assertEquals("https://b.org/epg.xml", parsed["epgs"])
    }

    @Test
    fun catalog_supports_custom_groups_hidden_channels_dead_channels_and_renumbering() {
        val repo = CatalogRepository(tempFolder.newFile("c.json"), LanguageClassifier("""{"a":["Hindi"]}"""))
        val c1 = sampleChannel(10, "Star Sports 1")
        val c2 = sampleChannel(20, "Sony Ten 1")
        val c3 = sampleChannel(30, "Dead Feed")

        val renumbered = repo.applyCustomNumbers(listOf(c1, c2, c3), mapOf("sony ten 1" to 5))
        assertEquals(listOf("Sony Ten 1", "Star Sports 1", "Dead Feed"), renumbered.map { it.name })
        assertEquals(5, renumbered.first().number)

        val groupFiltered = repo.filterChannels(
            channels = renumbered,
            filterMode = FilterMode.CustomGroup("Match Day"),
            excludedLanguages = emptySet(),
            favourites = emptySet(),
            recentNames = emptyList(),
            hiddenChannels = setOf("star sports 1"),
            customGroups = mapOf("Match Day" to listOf("star sports 1", "sony ten 1")),
            deadChannels = setOf("dead feed"),
            hideDeadChannels = true
        )
        assertEquals(listOf("Sony Ten 1"), groupFiltered.map { it.name })
    }

    @Test
    fun deduplicate_streams_removes_duplicate_urls_and_tv_launcher_selects_recent_then_favs() {
        val c1 = sampleChannel(1, "Alpha", listOf("https://ex.com/live.m3u8", "https://ex.com/live.m3u8", "https://ex.com/alt.m3u8"))
        val c2 = sampleChannel(2, "Beta")
        val (cleaned, removed) = StreamHealthChecker.deduplicateChannelStreams(listOf(c1, c2))
        assertEquals(1, removed)
        assertEquals(2, cleaned[0].sources[0].streams.size)

        val home = TvLauncherChannelPublisher.selectHomeChannels(
            allChannels = listOf(c1, c2),
            favourites = setOf("alpha"),
            recentNames = listOf("beta")
        )
        assertEquals(listOf("Beta", "Alpha"), home.map { it.name })
    }
}
