package app.cnctv.data.prefs

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import app.cnctv.data.model.AspectMode
import app.cnctv.data.model.BufferPreset
import app.cnctv.data.model.ProgramReminder
import app.cnctv.data.model.RefreshInterval
import app.cnctv.data.model.ScheduledRecording
import app.cnctv.data.model.TimeshiftPreset
import org.json.JSONArray
import org.json.JSONObject

class SettingsStore(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var manifestUrls: List<String>
        get() {
            val raw = prefs.getString(KEY_MANIFEST_URLS, null)
            if (raw.isNullOrBlank()) return emptyList()
            return raw.lines().map { resolveManifestInput(it) }.filter { it.isNotEmpty() }
        }
        set(value) {
            val joined = value.map { resolveManifestInput(it) }.filter { it.isNotEmpty() }.joinToString("\n")
            prefs.edit().putString(KEY_MANIFEST_URLS, joined).apply()
        }

    var epgUrls: List<String>
        get() {
            val raw = prefs.getString(KEY_EPG_URLS, null)
            if (raw.isNullOrBlank()) return emptyList()
            return raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        }
        set(value) {
            val joined = value.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
            prefs.edit().putString(KEY_EPG_URLS, joined).apply()
        }

    var epgLastSyncMs: Long
        get() = prefs.getLong(KEY_EPG_LAST_SYNC_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_EPG_LAST_SYNC_MS, value).apply()

    var refreshInterval: RefreshInterval
        get() = RefreshInterval.fromName(prefs.getString(KEY_REFRESH_INTERVAL, null))
        set(value) = prefs.edit().putString(KEY_REFRESH_INTERVAL, value.name).apply()

    var lastSyncMs: Long
        get() = prefs.getLong(KEY_LAST_SYNC_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_SYNC_MS, value).apply()

    var catalogSchemaVersion: Int
        get() = prefs.getInt(KEY_CATALOG_SCHEMA_VER, 0)
        set(value) = prefs.edit().putInt(KEY_CATALOG_SCHEMA_VER, value).apply()

    var excludedLanguages: Set<String>
        get() = prefs.getStringSet(KEY_EXCLUDED_LANGUAGES, emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet(KEY_EXCLUDED_LANGUAGES, value.toSet()).apply()

    var hiddenCategories: Set<String>
        get() = prefs.getStringSet(KEY_HIDDEN_CATEGORIES, emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet(KEY_HIDDEN_CATEGORIES, value.toSet()).apply()

    var categoryOrder: List<String>
        get() {
            val raw = prefs.getString(KEY_CATEGORY_ORDER, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i, "").trim()
                        if (s.isNotEmpty()) add(s)
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
        set(value) {
            val arr = JSONArray()
            value.forEach { arr.put(it) }
            prefs.edit().putString(KEY_CATEGORY_ORDER, arr.toString()).apply()
        }

    var noLanguageFilterMode: Boolean
        get() = prefs.getBoolean(KEY_NO_LANGUAGE_FILTER, false)
        set(value) = prefs.edit().putBoolean(KEY_NO_LANGUAGE_FILTER, value).apply()

    var bannerTimeoutSeconds: Int
        get() = prefs.getInt(KEY_BANNER_TIMEOUT_SEC, 8)
        set(value) = prefs.edit().putInt(KEY_BANNER_TIMEOUT_SEC, value).apply()

    var hasCompletedSetup: Boolean
        get() = prefs.getBoolean(KEY_SETUP_COMPLETED, false)
        set(value) = prefs.edit().putBoolean(KEY_SETUP_COMPLETED, value).apply()

    var accentColorHex: String
        get() = prefs.getString(KEY_ACCENT_COLOR_HEX, "#0A84FF") ?: "#0A84FF"
        set(value) = prefs.edit().putString(KEY_ACCENT_COLOR_HEX, value).apply()

    var chameleonEnabled: Boolean
        get() = prefs.getBoolean(KEY_CHAMELEON_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_CHAMELEON_ENABLED, value).apply()

    var bgOpacityPercent: Int
        get() = prefs.getInt(KEY_BG_OPACITY_PCT, 85)
        set(value) = prefs.edit().putInt(KEY_BG_OPACITY_PCT, value).apply()

    var overlayBlurRadius: Int
        get() = prefs.getInt(KEY_OVERLAY_BLUR_RADIUS, 0)
        set(value) = prefs.edit().putInt(KEY_OVERLAY_BLUR_RADIUS, value).apply()

    var defaultQualityHeight: Int
        get() = prefs.getInt(KEY_DEFAULT_QUALITY_HEIGHT, 0)
        set(value) = prefs.edit().putInt(KEY_DEFAULT_QUALITY_HEIGHT, value).apply()

    var preferredAudioLang: String
        get() = prefs.getString(KEY_PREFERRED_AUDIO_LANG, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PREFERRED_AUDIO_LANG, value).apply()

    var subtitlesEnabled: Boolean
        get() = prefs.getBoolean(KEY_SUBTITLES_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_SUBTITLES_ENABLED, value).apply()

    var preferredSubtitleLang: String
        get() = prefs.getString(KEY_PREFERRED_SUBTITLE_LANG, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PREFERRED_SUBTITLE_LANG, value).apply()

    var bufferPreset: BufferPreset
        get() = BufferPreset.fromName(prefs.getString(KEY_BUFFER_PRESET, null))
        set(value) = prefs.edit().putString(KEY_BUFFER_PRESET, value.name).apply()

    var timeshiftPreset: TimeshiftPreset
        get() = TimeshiftPreset.fromName(prefs.getString(KEY_TIMESHIFT_PRESET, null))
        set(value) = prefs.edit().putString(KEY_TIMESHIFT_PRESET, value.name).apply()

    var autoReconnectEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_RECONNECT, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_RECONNECT, value).apply()

    var liveDelaySeconds: Int
        get() = prefs.getInt(KEY_LIVE_DELAY_SEC, 0)
        set(value) = prefs.edit().putInt(KEY_LIVE_DELAY_SEC, value).apply()

    var aspectMode: AspectMode
        get() = AspectMode.fromName(prefs.getString(KEY_ASPECT_MODE, null))
        set(value) = prefs.edit().putString(KEY_ASPECT_MODE, value.name).apply()

    var favourites: Set<String>
        get() = prefs.getStringSet(KEY_FAVOURITES, emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet(KEY_FAVOURITES, value.toSet()).apply()

    var recentlyViewed: List<String>
        get() {
            val raw = prefs.getString(KEY_RECENTLY_VIEWED, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i, "")
                        if (s.isNotEmpty()) add(s)
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
        set(value) {
            val arr = JSONArray()
            value.take(MAX_RECENT).forEach { arr.put(it) }
            prefs.edit().putString(KEY_RECENTLY_VIEWED, arr.toString()).apply()
        }

    var lastChannelNormalizedName: String?
        get() = prefs.getString(KEY_LAST_CHANNEL, null)
        set(value) = prefs.edit().putString(KEY_LAST_CHANNEL, value).apply()

    var programReminders: List<ProgramReminder>
        get() {
            val raw = prefs.getString(KEY_PROGRAM_REMINDERS, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id", "")
                        val chNorm = obj.optString("channelNormalizedName", "")
                        val chName = obj.optString("channelName", "")
                        val title = obj.optString("programTitle", "")
                        val startMs = obj.optLong("startMs", 0L)
                        if (id.isNotEmpty() && chNorm.isNotEmpty() && startMs > 0L) {
                            add(ProgramReminder(id, chNorm, chName, title, startMs))
                        }
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
        set(value) {
            val arr = JSONArray()
            for (r in value) {
                arr.put(JSONObject().apply {
                    put("id", r.id)
                    put("channelNormalizedName", r.channelNormalizedName)
                    put("channelName", r.channelName)
                    put("programTitle", r.programTitle)
                    put("startMs", r.startMs)
                })
            }
            prefs.edit().putString(KEY_PROGRAM_REMINDERS, arr.toString()).apply()
        }


    var dvrPreRollMinutes: Int
        get() = prefs.getInt(KEY_DVR_PRE_ROLL_MIN, 1)
        set(value) = prefs.edit().putInt(KEY_DVR_PRE_ROLL_MIN, value.coerceIn(0, 15)).apply()

    var dvrPostRollMinutes: Int
        get() = prefs.getInt(KEY_DVR_POST_ROLL_MIN, 2)
        set(value) = prefs.edit().putInt(KEY_DVR_POST_ROLL_MIN, value.coerceIn(0, 30)).apply()

    var dvrMaxStorageGb: Int
        get() = prefs.getInt(KEY_DVR_MAX_STORAGE_GB, 0)
        set(value) = prefs.edit().putInt(KEY_DVR_MAX_STORAGE_GB, value.coerceAtLeast(0)).apply()

    var recordingTreeUri: String
        get() = prefs.getString(KEY_RECORDING_TREE_URI, "") ?: ""
        set(value) = prefs.edit().putString(KEY_RECORDING_TREE_URI, value.trim()).apply()

    var scheduledRecordings: List<ScheduledRecording>
        get() {
            val raw = prefs.getString(KEY_SCHEDULED_RECORDINGS, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id", "")
                        val chNorm = o.optString("channelNormalizedName", "")
                        val chName = o.optString("channelName", "")
                        val title = o.optString("programTitle", "")
                        val startMs = o.optLong("startMs", 0L)
                        val durMin = o.optInt("durationMinutes", 30)
                        if (id.isNotEmpty() && chNorm.isNotEmpty() && startMs > 0L) {
                            add(
                                ScheduledRecording(
                                    id = id,
                                    channelNormalizedName = chNorm,
                                    channelName = chName,
                                    programTitle = title,
                                    startMs = startMs,
                                    durationMinutes = durMin,
                                    preRollMinutes = o.optInt("preRollMinutes", 1),
                                    postRollMinutes = o.optInt("postRollMinutes", 2),
                                    status = o.optString("status", "SCHEDULED")
                                )
                            )
                        }
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
        set(value) {
            val arr = JSONArray()
            for (s in value) {
                arr.put(JSONObject().apply {
                    put("id", s.id)
                    put("channelNormalizedName", s.channelNormalizedName)
                    put("channelName", s.channelName)
                    put("programTitle", s.programTitle)
                    put("startMs", s.startMs)
                    put("durationMinutes", s.durationMinutes)
                    put("preRollMinutes", s.preRollMinutes)
                    put("postRollMinutes", s.postRollMinutes)
                    put("status", s.status)
                })
            }
            prefs.edit().putString(KEY_SCHEDULED_RECORDINGS, arr.toString()).apply()
        }

    fun getRecordingResumePosition(uriOrPath: String): Long {
        val raw = prefs.getString(KEY_RECORDING_RESUME_POS, null) ?: return 0L
        return try {
            JSONObject(raw).optLong(uriOrPath, 0L)
        } catch (_: Exception) {
            0L
        }
    }

    fun setRecordingResumePosition(uriOrPath: String, positionMs: Long) {
        if (uriOrPath.isBlank()) return
        val obj = try {
            val raw = prefs.getString(KEY_RECORDING_RESUME_POS, null)
            if (raw.isNullOrBlank()) JSONObject() else JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
        if (positionMs <= 3_000L) {
            obj.remove(uriOrPath)
        } else {
            obj.put(uriOrPath, positionMs)
        }
        prefs.edit().putString(KEY_RECORDING_RESUME_POS, obj.toString()).apply()
    }


    var hiddenChannels: Set<String>
        get() = prefs.getStringSet(KEY_HIDDEN_CHANNELS, emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet(KEY_HIDDEN_CHANNELS, value.toSet()).apply()

    var customGroups: Map<String, List<String>>
        get() {
            val raw = prefs.getString(KEY_CUSTOM_GROUPS, null) ?: return emptyMap()
            return try {
                val obj = JSONObject(raw)
                val map = LinkedHashMap<String, List<String>>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val gName = keys.next().trim()
                    val arr = obj.optJSONArray(gName) ?: continue
                    val list = buildList(arr.length()) {
                        for (i in 0 until arr.length()) {
                            val item = arr.optString(i, "").trim()
                            if (item.isNotEmpty()) add(item)
                        }
                    }
                    if (gName.isNotEmpty()) map[gName] = list
                }
                map
            } catch (_: Exception) {
                emptyMap()
            }
        }
        set(value) {
            val obj = JSONObject()
            for ((gName, members) in value) {
                if (gName.isBlank()) continue
                val arr = JSONArray()
                members.distinct().forEach { arr.put(it) }
                obj.put(gName.trim(), arr)
            }
            prefs.edit().putString(KEY_CUSTOM_GROUPS, obj.toString()).apply()
        }

    var customChannelNumbers: Map<String, Int>
        get() {
            val raw = prefs.getString(KEY_CUSTOM_CHANNEL_NUMBERS, null) ?: return emptyMap()
            return try {
                val obj = JSONObject(raw)
                val map = LinkedHashMap<String, Int>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val num = obj.optInt(k, 0)
                    if (num in 1..9999) map[k] = num
                }
                map
            } catch (_: Exception) {
                emptyMap()
            }
        }
        set(value) {
            val obj = JSONObject()
            for ((k, num) in value) {
                if (num in 1..9999) obj.put(k, num)
            }
            prefs.edit().putString(KEY_CUSTOM_CHANNEL_NUMBERS, obj.toString()).apply()
        }

    var favouriteOrder: List<String>
        get() {
            val raw = prefs.getString(KEY_FAVOURITE_ORDER, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i, "").trim()
                        if (s.isNotEmpty()) add(s)
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
        set(value) {
            val arr = JSONArray()
            value.distinct().forEach { arr.put(it) }
            prefs.edit().putString(KEY_FAVOURITE_ORDER, arr.toString()).apply()
        }

    var parentalPinHash: String
        get() = prefs.getString(KEY_PARENTAL_PIN_HASH, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PARENTAL_PIN_HASH, value.trim()).apply()

    var lockedCategories: Set<String>
        get() = prefs.getStringSet(KEY_LOCKED_CATEGORIES, emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet(KEY_LOCKED_CATEGORIES, value.toSet()).apply()

    var lockedChannels: Set<String>
        get() = prefs.getStringSet(KEY_LOCKED_CHANNELS, emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet(KEY_LOCKED_CHANNELS, value.toSet()).apply()

    var lockSettingsWithPin: Boolean
        get() = prefs.getBoolean(KEY_LOCK_SETTINGS_PIN, false)
        set(value) = prefs.edit().putBoolean(KEY_LOCK_SETTINGS_PIN, value).apply()

    var remoteRulesUrl: String
        get() = prefs.getString(KEY_REMOTE_RULES_URL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_REMOTE_RULES_URL, value.trim()).apply()

    var tvLauncherRowEnabled: Boolean
        get() = prefs.getBoolean(KEY_TV_LAUNCHER_ROW_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_TV_LAUNCHER_ROW_ENABLED, value).apply()

    var tvLauncherChannelId: Long
        get() = prefs.getLong(KEY_TV_LAUNCHER_CHANNEL_ID, -1L)
        set(value) = prefs.edit().putLong(KEY_TV_LAUNCHER_CHANNEL_ID, value).apply()

    var deadChannels: Set<String>
        get() = prefs.getStringSet(KEY_DEAD_CHANNELS, emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet(KEY_DEAD_CHANNELS, value.toSet()).apply()

    var hideDeadChannels: Boolean
        get() = prefs.getBoolean(KEY_HIDE_DEAD_CHANNELS, false)
        set(value) = prefs.edit().putBoolean(KEY_HIDE_DEAD_CHANNELS, value).apply()

    fun toggleChannelHidden(normalizedName: String): Boolean {
        val current = hiddenChannels.toMutableSet()
        val hidden = if (current.contains(normalizedName)) {
            current.remove(normalizedName)
            false
        } else {
            current.add(normalizedName)
            true
        }
        hiddenChannels = current
        return hidden
    }

    fun setCustomChannelNumber(normalizedName: String, number: Int?) {
        val map = customChannelNumbers.toMutableMap()
        if (number == null || number !in 1..9999) {
            map.remove(normalizedName)
        } else {
            map[normalizedName] = number
        }
        customChannelNumbers = map
    }

    fun toggleChannelInGroup(groupName: String, normalizedName: String): Boolean {
        val trimmed = groupName.trim()
        if (trimmed.isEmpty()) return false
        val groups = customGroups.toMutableMap()
        val members = groups[trimmed]?.toMutableList() ?: mutableListOf()
        val added = if (members.contains(normalizedName)) {
            members.remove(normalizedName)
            false
        } else {
            members.add(normalizedName)
            true
        }
        groups[trimmed] = members
        customGroups = groups
        return added
    }

    fun deleteCustomGroup(groupName: String) {
        val groups = customGroups.toMutableMap()
        groups.remove(groupName)
        customGroups = groups
    }

    fun getPreferredSource(normalizedChannelName: String): String? {
        val raw = prefs.getString(KEY_PREFERRED_SOURCES, null) ?: return null
        return try {
            val obj = JSONObject(raw)
            obj.optString(normalizedChannelName, "").ifBlank { null }
        } catch (_: Exception) {
            null
        }
    }

    fun setPreferredSource(normalizedChannelName: String, provider: String) {
        if (provider.isBlank()) return
        val obj = try {
            val raw = prefs.getString(KEY_PREFERRED_SOURCES, null)
            if (raw.isNullOrBlank()) JSONObject() else JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
        if (provider.equals(DEFAULT_FIRST_PROVIDER, ignoreCase = true)) {
            if (obj.has(normalizedChannelName)) {
                obj.remove(normalizedChannelName)
                prefs.edit().putString(KEY_PREFERRED_SOURCES, obj.toString()).apply()
            }
        } else {
            obj.put(normalizedChannelName, provider)
            prefs.edit().putString(KEY_PREFERRED_SOURCES, obj.toString()).apply()
        }
    }

    fun toggleFavourite(normalizedName: String): Boolean {
        val current = favourites.toMutableSet()
        val added = if (current.contains(normalizedName)) {
            current.remove(normalizedName)
            false
        } else {
            current.add(normalizedName)
            true
        }
        favourites = current
        return added
    }

    fun recordRecentlyViewed(normalizedName: String) {
        val list = recentlyViewed.toMutableList()
        list.remove(normalizedName)
        list.add(0, normalizedName)
        recentlyViewed = list.take(MAX_RECENT)
        lastChannelNormalizedName = normalizedName
    }

    fun resetManifestUrls() {
        manifestUrls = listOf(decodeDefaultManifestUrl())
    }

    companion object {
        private const val DEFAULT_MANIFEST_B64 =
            "aHR0cHM6Ly9jbmN2ZXJzZS5kcGRucy5vcmcvdS9wX2Y3YjhiZDk3MzUyenBwL21hbmlmZXN0Lmpzb24="
        const val DEFAULT_FIRST_PROVIDER = "JioTvPlus"

        fun decodeDefaultManifestUrl(): String =
            String(Base64.decode(DEFAULT_MANIFEST_B64, Base64.DEFAULT), Charsets.UTF_8).trim()

        fun resolveManifestInput(raw: String): String {
            val trimmed = raw.trim()
            return when (trimmed.lowercase()) {
                "cnc", "jio", "mega" -> decodeDefaultManifestUrl()
                else -> trimmed
            }
        }

        private const val PREFS_NAME = "cnctv_settings"
        private const val KEY_MANIFEST_URLS = "manifest_urls"
        private const val KEY_EPG_URLS = "epg_urls"
        private const val KEY_EPG_LAST_SYNC_MS = "epg_last_sync_ms"
        private const val KEY_REFRESH_INTERVAL = "refresh_interval"
        private const val KEY_LAST_SYNC_MS = "last_sync_ms"
        private const val KEY_CATALOG_SCHEMA_VER = "catalog_schema_ver"
        private const val KEY_EXCLUDED_LANGUAGES = "excluded_languages"
        private const val KEY_HIDDEN_CATEGORIES = "hidden_categories"
        private const val KEY_CATEGORY_ORDER = "category_order"
        private const val KEY_NO_LANGUAGE_FILTER = "no_language_filter"
        private const val KEY_BANNER_TIMEOUT_SEC = "banner_timeout_sec"
        private const val KEY_SETUP_COMPLETED = "setup_completed"
        private const val KEY_ACCENT_COLOR_HEX = "accent_color_hex"
        private const val KEY_CHAMELEON_ENABLED = "chameleon_enabled"
        private const val KEY_BG_OPACITY_PCT = "bg_opacity_pct"
        private const val KEY_OVERLAY_BLUR_RADIUS = "overlay_blur_radius"
        private const val KEY_DEFAULT_QUALITY_HEIGHT = "default_quality_height"
        private const val KEY_PREFERRED_AUDIO_LANG = "preferred_audio_lang"
        private const val KEY_SUBTITLES_ENABLED = "subtitles_enabled"
        private const val KEY_PREFERRED_SUBTITLE_LANG = "preferred_subtitle_lang"
        private const val KEY_BUFFER_PRESET = "buffer_preset"
        private const val KEY_TIMESHIFT_PRESET = "timeshift_preset"
        private const val KEY_AUTO_RECONNECT = "auto_reconnect"
        private const val KEY_LIVE_DELAY_SEC = "live_delay_sec"
        private const val KEY_ASPECT_MODE = "aspect_mode"
        private const val KEY_FAVOURITES = "favourites"
        private const val KEY_RECENTLY_VIEWED = "recently_viewed"
        private const val KEY_LAST_CHANNEL = "last_channel"
        private const val KEY_PREFERRED_SOURCES = "preferred_sources"
        private const val KEY_PROGRAM_REMINDERS = "program_reminders"
        private const val KEY_DVR_PRE_ROLL_MIN = "dvr_pre_roll_min"
        private const val KEY_DVR_POST_ROLL_MIN = "dvr_post_roll_min"
        private const val KEY_DVR_MAX_STORAGE_GB = "dvr_max_storage_gb"
        private const val KEY_RECORDING_TREE_URI = "recording_tree_uri"
        private const val KEY_SCHEDULED_RECORDINGS = "scheduled_recordings"
        private const val KEY_RECORDING_RESUME_POS = "recording_resume_pos"
        private const val KEY_HIDDEN_CHANNELS = "hidden_channels"
        private const val KEY_CUSTOM_GROUPS = "custom_groups"
        private const val KEY_CUSTOM_CHANNEL_NUMBERS = "custom_channel_numbers"
        private const val KEY_FAVOURITE_ORDER = "favourite_order"
        private const val KEY_PARENTAL_PIN_HASH = "parental_pin_hash"
        private const val KEY_LOCKED_CATEGORIES = "locked_categories"
        private const val KEY_LOCKED_CHANNELS = "locked_channels"
        private const val KEY_LOCK_SETTINGS_PIN = "lock_settings_pin"
        private const val KEY_REMOTE_RULES_URL = "remote_rules_url"
        private const val KEY_TV_LAUNCHER_ROW_ENABLED = "tv_launcher_row_enabled"
        private const val KEY_TV_LAUNCHER_CHANNEL_ID = "tv_launcher_channel_id"
        private const val KEY_DEAD_CHANNELS = "dead_channels"
        private const val KEY_HIDE_DEAD_CHANNELS = "hide_dead_channels"
        private const val MAX_RECENT = 30
    }
}
