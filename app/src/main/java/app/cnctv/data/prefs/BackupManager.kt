package app.cnctv.data.prefs

import app.cnctv.data.model.AspectMode
import app.cnctv.data.model.BufferPreset
import app.cnctv.data.model.RefreshInterval
import app.cnctv.data.model.TimeshiftPreset
import org.json.JSONArray
import org.json.JSONObject

object BackupManager {

    const val SCHEMA_VERSION = 2

    fun exportToJson(settings: SettingsStore): String {
        val root = JSONObject()
        root.put("schemaVersion", SCHEMA_VERSION)
        root.put("exportedAtMs", System.currentTimeMillis())
        root.put("manifestUrls", JSONArray(settings.manifestUrls))
        root.put("epgUrls", JSONArray(settings.epgUrls))
        root.put("refreshInterval", settings.refreshInterval.name)
        root.put("excludedLanguages", JSONArray(settings.excludedLanguages.toList()))
        root.put("hiddenCategories", JSONArray(settings.hiddenCategories.toList()))
        root.put("hiddenChannels", JSONArray(settings.hiddenChannels.toList()))
        root.put("categoryOrder", JSONArray(settings.categoryOrder))
        root.put("noLanguageFilterMode", settings.noLanguageFilterMode)
        root.put("bannerTimeoutSeconds", settings.bannerTimeoutSeconds)
        root.put("accentColorHex", settings.accentColorHex)
        root.put("bgOpacityPercent", settings.bgOpacityPercent)
        root.put("overlayBlurRadius", settings.overlayBlurRadius)
        root.put("defaultQualityHeight", settings.defaultQualityHeight)
        root.put("preferredAudioLang", settings.preferredAudioLang)
        root.put("subtitlesEnabled", settings.subtitlesEnabled)
        root.put("preferredSubtitleLang", settings.preferredSubtitleLang)
        root.put("bufferPreset", settings.bufferPreset.name)
        root.put("timeshiftPreset", settings.timeshiftPreset.name)
        root.put("autoReconnectEnabled", settings.autoReconnectEnabled)
        root.put("liveDelaySeconds", settings.liveDelaySeconds)
        root.put("aspectMode", settings.aspectMode.name)
        root.put("favourites", JSONArray(settings.favourites.toList()))
        root.put("favouriteOrder", JSONArray(settings.favouriteOrder))
        root.put("dvrPreRollMinutes", settings.dvrPreRollMinutes)
        root.put("dvrPostRollMinutes", settings.dvrPostRollMinutes)
        root.put("dvrMaxStorageGb", settings.dvrMaxStorageGb)
        root.put("remoteRulesUrl", settings.remoteRulesUrl)
        root.put("tvLauncherRowEnabled", settings.tvLauncherRowEnabled)
        root.put("hideDeadChannels", settings.hideDeadChannels)

        val groupsObj = JSONObject()
        for ((gName, members) in settings.customGroups) groupsObj.put(gName, JSONArray(members))
        root.put("customGroups", groupsObj)

        val numsObj = JSONObject()
        for ((k, num) in settings.customChannelNumbers) numsObj.put(k, num)
        root.put("customChannelNumbers", numsObj)

        return root.toString(2)
    }

    fun importFromJson(jsonText: String, settings: SettingsStore): Result<Int> {
        return try {
            val root = JSONObject(jsonText)
            var appliedFields = 0

            root.optJSONArray("manifestUrls")?.let { arr ->
                val list = jsonArrayToStrings(arr)
                if (list.isNotEmpty()) { settings.manifestUrls = list; appliedFields++ }
            }
            root.optJSONArray("epgUrls")?.let { settings.epgUrls = jsonArrayToStrings(it); appliedFields++ }
            if (root.has("refreshInterval")) { settings.refreshInterval = RefreshInterval.fromName(root.optString("refreshInterval")); appliedFields++ }
            root.optJSONArray("excludedLanguages")?.let { settings.excludedLanguages = jsonArrayToStrings(it).toSet(); appliedFields++ }
            root.optJSONArray("hiddenCategories")?.let { settings.hiddenCategories = jsonArrayToStrings(it).toSet(); appliedFields++ }
            root.optJSONArray("hiddenChannels")?.let { settings.hiddenChannels = jsonArrayToStrings(it).toSet(); appliedFields++ }
            root.optJSONArray("categoryOrder")?.let { settings.categoryOrder = jsonArrayToStrings(it); appliedFields++ }
            if (root.has("noLanguageFilterMode")) { settings.noLanguageFilterMode = root.optBoolean("noLanguageFilterMode", false); appliedFields++ }
            if (root.has("bannerTimeoutSeconds")) { settings.bannerTimeoutSeconds = root.optInt("bannerTimeoutSeconds", 8); appliedFields++ }
            if (root.has("accentColorHex")) {
                val hex = root.optString("accentColorHex", "").trim()
                if (hex.startsWith("#")) { settings.accentColorHex = hex; appliedFields++ }
            }
            if (root.has("bgOpacityPercent")) { settings.bgOpacityPercent = root.optInt("bgOpacityPercent", 85).coerceIn(0, 100); appliedFields++ }
            if (root.has("overlayBlurRadius")) { settings.overlayBlurRadius = root.optInt("overlayBlurRadius", 0); appliedFields++ }
            if (root.has("defaultQualityHeight")) { settings.defaultQualityHeight = root.optInt("defaultQualityHeight", 0); appliedFields++ }
            if (root.has("preferredAudioLang")) { settings.preferredAudioLang = root.optString("preferredAudioLang", ""); appliedFields++ }
            if (root.has("subtitlesEnabled")) { settings.subtitlesEnabled = root.optBoolean("subtitlesEnabled", false); appliedFields++ }
            if (root.has("preferredSubtitleLang")) { settings.preferredSubtitleLang = root.optString("preferredSubtitleLang", ""); appliedFields++ }
            if (root.has("bufferPreset")) { settings.bufferPreset = BufferPreset.fromName(root.optString("bufferPreset")); appliedFields++ }
            if (root.has("timeshiftPreset")) { settings.timeshiftPreset = TimeshiftPreset.fromName(root.optString("timeshiftPreset")); appliedFields++ }
            if (root.has("autoReconnectEnabled")) { settings.autoReconnectEnabled = root.optBoolean("autoReconnectEnabled", true); appliedFields++ }
            if (root.has("liveDelaySeconds")) { settings.liveDelaySeconds = root.optInt("liveDelaySeconds", 0); appliedFields++ }
            if (root.has("aspectMode")) { settings.aspectMode = AspectMode.fromName(root.optString("aspectMode")); appliedFields++ }
            root.optJSONArray("favourites")?.let { settings.favourites = jsonArrayToStrings(it).toSet(); appliedFields++ }
            root.optJSONArray("favouriteOrder")?.let { settings.favouriteOrder = jsonArrayToStrings(it); appliedFields++ }
            if (root.has("dvrPreRollMinutes")) { settings.dvrPreRollMinutes = root.optInt("dvrPreRollMinutes", 1); appliedFields++ }
            if (root.has("dvrPostRollMinutes")) { settings.dvrPostRollMinutes = root.optInt("dvrPostRollMinutes", 2); appliedFields++ }
            if (root.has("dvrMaxStorageGb")) { settings.dvrMaxStorageGb = root.optInt("dvrMaxStorageGb", 0); appliedFields++ }
            if (root.has("remoteRulesUrl")) { settings.remoteRulesUrl = root.optString("remoteRulesUrl", ""); appliedFields++ }
            if (root.has("tvLauncherRowEnabled")) { settings.tvLauncherRowEnabled = root.optBoolean("tvLauncherRowEnabled", true); appliedFields++ }
            if (root.has("hideDeadChannels")) { settings.hideDeadChannels = root.optBoolean("hideDeadChannels", false); appliedFields++ }
            root.optJSONObject("customGroups")?.let { obj ->
                val map = LinkedHashMap<String, List<String>>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    obj.optJSONArray(k)?.let { arr -> map[k] = jsonArrayToStrings(arr) }
                }
                settings.customGroups = map
                appliedFields++
            }
            root.optJSONObject("customChannelNumbers")?.let { obj ->
                val map = LinkedHashMap<String, Int>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val num = obj.optInt(k, 0)
                    if (num in 1..9999) map[k] = num
                }
                settings.customChannelNumbers = map
                appliedFields++
            }

            if (appliedFields == 0) {
                Result.failure(IllegalArgumentException("Backup JSON contains no recognized cnc tv settings"))
            } else {
                Result.success(appliedFields)
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun validateBackupJson(jsonText: String): Boolean {
        return try {
            val obj = JSONObject(jsonText)
            obj.has("manifestUrls") || obj.has("schemaVersion") || obj.has("favourites") || obj.has("customGroups")
        } catch (_: Exception) {
            false
        }
    }

    private fun jsonArrayToStrings(arr: JSONArray): List<String> = buildList(arr.length()) {
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "").trim()
            if (s.isNotEmpty()) add(s)
        }
    }
}
