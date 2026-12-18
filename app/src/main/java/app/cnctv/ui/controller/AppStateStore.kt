package app.cnctv.ui.controller

import app.cnctv.data.model.Channel
import app.cnctv.data.model.FilterMode
import app.cnctv.data.prefs.SettingsStore
import app.cnctv.data.repo.CatalogRepository

class AppStateStore(private val settings: SettingsStore) {
    var allChannels: List<Channel> = emptyList()
        private set
    var activeZapList: List<Channel> = emptyList()
    var searchPreviewResults: List<Channel> = emptyList()
    var currentChannel: Channel? = null
    var activeFilterMode: FilterMode = FilterMode.All
    var activeFilterLabel: String = "All"
    var selectedCategory: String? = null
    var cameFromLanguagePicker: Boolean = false
    var isSearchMode: Boolean = false

    fun updateCatalog(rawChannels: List<Channel>, repository: CatalogRepository) {
        allChannels = repository.applyCustomNumbers(rawChannels, settings.customChannelNumbers)
        recomputeActiveZapList(repository)
    }

    fun reapplyCustomNumbers(repository: CatalogRepository) {
        allChannels = repository.applyCustomNumbers(allChannels, settings.customChannelNumbers)
        currentChannel?.let { cur ->
            allChannels.firstOrNull { it.normalizedName == cur.normalizedName }?.let { currentChannel = it }
        }
        recomputeActiveZapList(repository)
    }

    fun recomputeActiveZapList(repository: CatalogRepository): List<Channel> {
        activeZapList = filterWithCurrentSettings(repository, activeFilterMode)
        return activeZapList
    }

    fun filterWithCurrentSettings(repository: CatalogRepository, mode: FilterMode): List<Channel> {
        return repository.filterChannels(
            channels = allChannels,
            filterMode = mode,
            excludedLanguages = settings.excludedLanguages,
            favourites = settings.favourites,
            recentNames = settings.recentlyViewed,
            hiddenChannels = settings.hiddenChannels,
            customGroups = settings.customGroups,
            favouriteOrder = settings.favouriteOrder,
            deadChannels = settings.deadChannels,
            hideDeadChannels = settings.hideDeadChannels
        )
    }

    fun findByNormalizedName(normalizedName: String): Channel? =
        allChannels.firstOrNull { it.normalizedName.equals(normalizedName, ignoreCase = true) }
}
