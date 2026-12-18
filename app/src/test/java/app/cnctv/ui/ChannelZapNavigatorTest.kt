package app.cnctv.ui

import app.cnctv.data.model.Channel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChannelZapNavigatorTest {

    private fun ch(num: Int, name: String) = Channel(
        number = num,
        name = name,
        normalizedName = name.lowercase(),
        category = "Sports",
        languages = listOf("Hindi"),
        isHd = false,
        poster = "",
        sources = emptyList()
    )

    @Test
    fun stepForward_wraps_from_last_channel_to_first() {
        val list = listOf(ch(1, "A"), ch(2, "B"), ch(3, "C"))
        assertEquals("B", ChannelZapNavigator.step(list, current = list[0], delta = +1)?.name)
        assertEquals("A", ChannelZapNavigator.step(list, current = list[2], delta = +1)?.name)
        assertEquals("A", ChannelZapNavigator.step(list, current = null, delta = +1)?.name)
    }

    @Test
    fun stepBackward_wraps_from_first_channel_to_last() {
        val list = listOf(ch(1, "A"), ch(2, "B"), ch(3, "C"))
        assertEquals("C", ChannelZapNavigator.step(list, current = list[0], delta = -1)?.name)
        assertEquals("B", ChannelZapNavigator.step(list, current = list[2], delta = -1)?.name)
        assertNull(ChannelZapNavigator.step(emptyList(), current = null, delta = +1))
    }

    @Test
    fun filteredFallbackPool_excludes_hidden_languages_when_activeList_is_empty() {
        val all = listOf(
            ch(1, "Star Hindi").copy(languages = listOf("Hindi")),
            ch(2, "Sun Tamil").copy(languages = listOf("Tamil"))
        )
        val pool = ChannelZapNavigator.visiblePool(emptyList(), all, excludedLanguages = setOf("Tamil"))
        assertEquals(listOf("Star Hindi"), pool.map { it.name })
    }

    @Test
    fun buildTvGuideKeys_includes_settings_even_when_catalog_is_empty() {
        val keys = ChannelZapNavigator.buildTvGuideIds(categories = emptyList())
        assertEquals(listOf("recent", "all", "search", "fav", "hd", "settings"), keys)
    }

    @Test
    fun formatBannerTitle_uses_number_dot_name() {
        assertEquals("612. Disney", ChannelZapNavigator.formatBannerTitle(ch(612, "Disney")))
    }

    @Test
    fun findByChannelNumber_matches_exact_number() {
        val all = listOf(ch(10, "Ten"), ch(612, "Disney"))
        assertEquals("Disney", ChannelZapNavigator.findByChannelNumber(all, 612)?.name)
        assertNull(ChannelZapNavigator.findByChannelNumber(all, 999))
    }
}
