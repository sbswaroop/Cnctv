package app.cnctv.ui

import app.cnctv.data.model.Channel

object ChannelZapNavigator {
    fun step(list: List<Channel>, current: Channel?, delta: Int): Channel? {
        if (list.isEmpty()) return null
        if (current == null) return list.first()
        val idx = list.indexOfFirst { it.normalizedName == current.normalizedName }
        if (idx < 0) return list.first()
        val next = ((idx + delta) % list.size + list.size) % list.size
        return list[next]
    }

    fun visiblePool(
        activeList: List<Channel>,
        allChannels: List<Channel>,
        excludedLanguages: Set<String>
    ): List<Channel> {
        if (activeList.isNotEmpty()) return activeList
        return allChannels.filter { ch -> ch.languages.any { it !in excludedLanguages } }
    }

    fun buildTvGuideIds(categories: List<String>): List<String> = buildList(categories.size + 6) {
        add("recent")
        add("all")
        add("search")
        add("fav")
        add("hd")
        for (cat in categories) add("cat:$cat")
        add("settings")
    }

    fun formatBannerTitle(channel: Channel): String = "${channel.number}. ${channel.name}"

    fun findByChannelNumber(channels: List<Channel>, number: Int): Channel? =
        channels.firstOrNull { it.number == number }
}
