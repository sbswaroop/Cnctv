package app.cnctv.ui.dialog

import android.app.ActivityManager
import android.app.AlertDialog
import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.cnctv.R
import app.cnctv.data.model.AspectMode
import app.cnctv.data.model.BufferPreset
import app.cnctv.data.model.RefreshInterval
import app.cnctv.data.model.TimeshiftPreset
import app.cnctv.data.prefs.SettingsStore
import app.cnctv.ui.AccentStyler
import app.cnctv.ui.adapter.SimplePillAdapter
import app.cnctv.ui.adapter.SimplePillItem
import app.cnctv.ui.controller.SleepTimerController
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsOverlay(
    private val context: Context,
    private val rootView: View,
    private val settings: SettingsStore,
    private val onRequestRefresh: () -> Unit,
    private val onRequestEpgRefresh: () -> Unit = {},
    private val onFiltersChanged: () -> Unit,
    private val onPlaybackSettingsChanged: () -> Unit,
    private val onBufferSettingsChanged: () -> Unit,
    private val onAutoReconnectChanged: (Boolean) -> Unit = {},
    private val onSleepTimerCycle: () -> Unit = {},
    private val onAccentChanged: (Int) -> Unit,
    private val onOpacityChanged: (Int) -> Unit,
    private val onBlurChanged: (Int) -> Unit,
    private val onToggleChameleon: () -> Unit,
    private val onOpenRecordings: () -> Unit = {},
    private val onPickRecordingFolder: () -> Unit = {},
    private val onOpenParentalPinSetup: () -> Unit = {},
    private val onClearParentalPin: () -> Unit = {},
    private val onToggleParentalSettingsLock: () -> Unit = {},
    private val onExportBackup: () -> Unit = {},
    private val onImportBackup: () -> Unit = {},
    private val onOpenQrSetup: () -> Unit = {},
    private val onUpdateRemoteRules: () -> Unit = {},
    private val onRunHealthCheck: () -> Unit = {},
    private val onDeduplicateStreams: () -> Unit = {},
    private val onToggleTvLauncherRow: () -> Unit = {},
    private val onOpenDonate: () -> Unit,
    private val onClearCache: () -> Unit,
    private val onClose: () -> Unit
) {

    interface Host {
        fun getAllDiscoveredLanguages(): List<String>
        fun getAllDiscoveredCategories(): List<String>
        fun getChannelCountSummary(): String
        fun getSleepTimerLabel(): String = "Off"
        fun getEpgSummary(): String = "Not configured"
        fun isParentalPinSet(): Boolean = false
        fun hasRemoteRulesOverride(): Boolean = false
    }

    private enum class Page {
        ROOT,
        MANIFEST,
        DISPLAY,
        PLAYBACK,
        DVR_STORAGE,
        PARENTAL,
        LOCKED_CATEGORIES,
        CUSTOM_GROUPS,
        HIDDEN_CHANNELS,
        BACKUP_TOOLS,
        HIDDEN_LANGUAGES,
        CATEGORIES,
        PREFERRED_AUDIO,
        ACCENT_COLOR
    }

    private var host: Host? = null
    private var currentPage: Page = Page.ROOT
    private var movingCategory: String? = null
    private var movingEnteredAtMs: Long = 0L
    private var movingConfirmedAtMs: Long = 0L
    private var swallowKeyUpAfterLongPress: Boolean = false
    private var swallowKeyUpAfterConfirm: Boolean = false

    private val backBtn: ImageView = rootView.findViewById(R.id.settingsBackBtn)
    private val headerTitle: TextView = rootView.findViewById(R.id.settingsHeaderTitle)
    private val detailHint: TextView = rootView.findViewById(R.id.settingsDetailHint)
    private val recycler: RecyclerView = rootView.findViewById(R.id.settingsRecyclerView)

    private val adapter = SimplePillAdapter(
        onItemClick = { item -> handleItemClick(item) },
        onItemFocused = { item ->
            if (movingCategory == null) {
                detailHint.text = item.detailHint
            }
        },
        onItemLongClick = { item -> handleItemLongClick(item) },
        onItemKey = { item, keyCode, event -> handleItemKey(item, keyCode, event) }
    )

    init {
        recycler.layoutManager = LinearLayoutManager(context)
        recycler.itemAnimator = null
        recycler.adapter = adapter
        backBtn.setOnClickListener { handleBack() }
    }

    fun attachHost(h: Host) {
        host = h
    }

    fun applyAccent(color: Int) {
        adapter.setAccentColor(color)
        val r = 14f * context.resources.displayMetrics.density
        backBtn.background = AccentStyler.pillBackground(color, r)
    }

    fun isVisible(): Boolean = rootView.visibility == View.VISIBLE

    fun show() {
        rootView.visibility = View.VISIBLE
        navigateTo(Page.ROOT)
    }

    fun hide() {
        movingCategory = null
        swallowKeyUpAfterLongPress = false
        swallowKeyUpAfterConfirm = false
        currentPage = Page.ROOT
        rootView.visibility = View.GONE
    }

    fun handleBack(): Boolean {
        if (!isVisible()) return false
        if (movingCategory != null) {
            val prevCat = movingCategory
            movingCategory = null
            swallowKeyUpAfterLongPress = false
            swallowKeyUpAfterConfirm = false
            renderPage(Page.CATEGORIES, resetFocus = false, focusItemId = prevCat?.let { "edit_cat:$it" })
            return true
        }
        when (currentPage) {
            Page.ROOT -> {
                hide()
                onClose()
            }
            Page.MANIFEST, Page.DISPLAY, Page.PLAYBACK, Page.DVR_STORAGE, Page.PARENTAL, Page.BACKUP_TOOLS -> navigateTo(Page.ROOT)
            Page.HIDDEN_LANGUAGES, Page.CATEGORIES, Page.CUSTOM_GROUPS, Page.HIDDEN_CHANNELS, Page.ACCENT_COLOR -> navigateTo(Page.DISPLAY)
            Page.LOCKED_CATEGORIES -> navigateTo(Page.PARENTAL)
            Page.PREFERRED_AUDIO -> navigateTo(Page.PLAYBACK)
        }
        return true
    }

    fun refreshValuesIfVisible() {
        if (!isVisible()) return
        renderPage(currentPage, resetFocus = false)
    }

    private fun navigateTo(page: Page) {
        movingCategory = null
        swallowKeyUpAfterLongPress = false
        swallowKeyUpAfterConfirm = false
        currentPage = page
        renderPage(page, resetFocus = true)
    }

    private fun renderPage(page: Page, resetFocus: Boolean, focusItemId: String? = null) {
        val items: List<SimplePillItem> = when (page) {
            Page.ROOT -> {
                headerTitle.text = "Settings"
                val summary = host?.getChannelCountSummary() ?: ""
                val epgSummary = host?.getEpgSummary() ?: ""
                listOf(
                    SimplePillItem(
                        "group_manifest",
                        "Manifest & EPG Settings",
                        "",
                        "Manage addon manifest URLs, XMLTV EPG guide URLs, auto-sync schedule, manual refresh, and cached data.\n\n$summary\nEPG: $epgSummary"
                    ),
                    SimplePillItem(
                        "group_display",
                        "Display & Navigation",
                        "",
                        "Configure hidden languages, skip language selection, channel banner timeout, accent color, background opacity, and launcher identity."
                    ),
                    SimplePillItem(
                        "group_playback",
                        "Playback, Timeshift & Buffer",
                        "",
                        "Set default video quality, aspect ratio, preferred audio, closed captions, timeshift buffer, auto-reconnect, sleep timer, and live playback delay."
                    ),
                    SimplePillItem(
                        "group_dvr",
                        "DVR & Storage",
                        "",
                        "Manage recordings library, scheduled pre-roll/post-roll buffers, storage quota auto-cleanup, and external USB/SAF storage folder."
                    ),
                    SimplePillItem(
                        "group_parental",
                        "Parental Controls (PIN)",
                        if (host?.isParentalPinSet() == true) "Active" else "Off",
                        "Set a 4-digit PIN to lock specific categories, individual channels, or Settings."
                    ),
                    SimplePillItem(
                        "group_backup_tools",
                        "Backup, QR Setup & Diagnostics",
                        "",
                        "Export/import settings JSON, transfer config from your phone via QR code, update remote channel_rules.json, run Stream Health Checker, or manage Android TV Launcher row."
                    ),
                    SimplePillItem(
                        "open_donate",
                        "Donate / Support CNCverse",
                        "",
                        "Support the CNCverse project to help cover server infrastructure costs and keep the service reliable."
                    )
                )
            }
            Page.MANIFEST -> {
                headerTitle.text = "Manifest & EPG Settings"
                val lastSync = if (settings.lastSyncMs > 0L) {
                    SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(settings.lastSyncMs))
                } else "Never"
                val lastEpgSync = if (settings.epgLastSyncMs > 0L) {
                    SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(settings.epgLastSyncMs))
                } else "Never"
                val summary = host?.getChannelCountSummary() ?: ""
                val epgSummary = host?.getEpgSummary() ?: ""
                listOf(
                    SimplePillItem(
                        "manifest_urls",
                        "Addon Manifest URLs",
                        "${settings.manifestUrls.size} configured",
                        "Edit or paste Stremio addon manifest.json URL(s), one per line.\n\nActive:\n${settings.manifestUrls.joinToString("
")}"
                    ),
                    SimplePillItem(
                        "epg_urls",
                        "XMLTV EPG URLs",
                        "${settings.epgUrls.size} configured",
                        "Add one or more XMLTV (.xml or .xml.gz) TV Guide URLs to show Now/Next program titles and enable program reminders.\n\n$epgSummary"
                    ),
                    SimplePillItem(
                        "epg_refresh_now",
                        "Sync EPG Guide Now",
                        lastEpgSync,
                        "Download and parse XMLTV schedules now.\n\nLast synced: $lastEpgSync\n$epgSummary"
                    ),
                    SimplePillItem(
                        "refresh_interval",
                        "Auto-Sync Interval",
                        settings.refreshInterval.label,
                        "How often cached catalogs update automatically:\n• Auto (6h)\n• Daily\n• Weekly\n• Manual Only"
                    ),
                    SimplePillItem(
                        "refresh_now",
                        "Sync Catalogs Now",
                        lastSync,
                        "Immediately fetch the latest channels from your manifest URLs.\n\nLast synced: $lastSync\n$summary"
                    ),
                    SimplePillItem(
                        "clear_cache",
                        "Clear Cached Data",
                        "",
                        "Removes cached channel lists, EPG cache, and thumbnail bitmaps from storage."
                    )
                )
            }
            Page.DISPLAY -> {
                headerTitle.text = "Display & Navigation"
                val hiddenCount = settings.excludedLanguages.size
                val timeoutLabel = if (settings.bannerTimeoutSeconds == 0) "Never" else "${settings.bannerTimeoutSeconds}s"
                val accentName = AccentStyler.PRESETS.firstOrNull {
                    it.hex.equals(settings.accentColorHex, ignoreCase = true)
                }?.name ?: "Ocean Blue"
                listOfNotNull(
                    SimplePillItem(
                        "open_hidden_langs",
                        "Hidden Languages",
                        if (hiddenCount == 0) "None" else "$hiddenCount hidden",
                        "Hide unwanted languages from the Select Language screen and category lists."
                    ),
                    SimplePillItem(
                        "open_categories",
                        "Manage Categories",
                        if (settings.hiddenCategories.isEmpty()) "All visible" else "${settings.hiddenCategories.size} hidden",
                        "Hide unwanted categories or move categories up and down in TV Guide."
                    ),
                    SimplePillItem(
                        "open_custom_groups",
                        "Custom Channel Groups",
                        "${settings.customGroups.size} groups",
                        "View or delete custom channel groups. Long-press any channel in the channel list to add it to a group."
                    ),
                    SimplePillItem(
                        "open_hidden_channels",
                        "Hidden Channels",
                        if (settings.hiddenChannels.isEmpty()) "None" else "${settings.hiddenChannels.size} hidden",
                        "Restore channels you hid via long-press options."
                    ),
                    SimplePillItem(
                        "tv_launcher_row",
                        "Android TV Home Screen Row",
                        if (settings.tvLauncherRowEnabled) "ON" else "OFF",
                        "Publish your Recent and Favourite channels directly to the Android TV / Google TV home screen."
                    ),
                    SimplePillItem(
                        "skip_lang_selection",
                        "Skip Language Selection",
                        if (settings.noLanguageFilterMode) "ON" else "OFF",
                        "When ON, clicking a Category opens a combined channel list of all visible languages directly (works with Hidden Languages)."
                    ),
                    SimplePillItem(
                        "banner_timeout",
                        "Channel Banner Timeout",
                        timeoutLabel,
                        "How long the bottom channel popup stays visible before auto-hiding (3s, 5s, 8s, 10s, 15s, or Never)."
                    ),
                    SimplePillItem(
                        "open_accent",
                        "Accent Color",
                        accentName,
                        "Change the focus highlight color used across TV Guide, Channel List, Banner, and Settings."
                    ),
                    SimplePillItem(
                        "bg_opacity",
                        "Background Opacity",
                        "${settings.bgOpacityPercent}%",
                        "Adjust the transparency of menus, channel banners, and overlay backgrounds (0% to 100%)."
                    ),
                    if (isBlurSupported(context)) {
                        SimplePillItem(
                            "overlay_blur",
                            "Overlay Blur",
                            blurLabel(settings.overlayBlurRadius),
                            "GPU blur behind overlays (Off, Low, Medium, High). Keep Off on low-end devices."
                        )
                    } else null,
                    SimplePillItem(
                        "chameleon",
                        "Launcher Identity",
                        if (settings.chameleonEnabled) "Live TV" else "cnc tv (Default)",
                        "Switch the app launcher name and icon between 'cnc tv' and 'Live TV'."
                    )
                )
            }
            Page.PLAYBACK -> {
                headerTitle.text = "Playback, Timeshift & Buffer"
                val qLabel = if (settings.defaultQualityHeight == 0) "Auto" else "${settings.defaultQualityHeight}p"
                val audioLabel = settings.preferredAudioLang.ifBlank { "Follow Category" }
                val delayLabel = if (settings.liveDelaySeconds == 0) "Live Edge (0s)" else "${settings.liveDelaySeconds}s Behind"
                val sleepLabel = host?.getSleepTimerLabel() ?: "Off"
                listOf(
                    SimplePillItem(
                        "default_quality",
                        "Default Video Quality",
                        qLabel,
                        "Maximum resolution for playback (Auto, 1080p, 720p, 480p, 360p). Can also be changed per channel in the banner."
                    ),
                    SimplePillItem(
                        "aspect_mode",
                        "Aspect Ratio",
                        settings.aspectMode.label,
                        "Choose how video scales on your screen: Fit Screen, Fill / Crop, 16:9, or 4:3."
                    ),
                    SimplePillItem(
                        "open_preferred_audio",
                        "Preferred Audio Language",
                        audioLabel,
                        "Choose your default audio language for multi-audio channels."
                    ),
                    SimplePillItem(
                        "subtitles_enabled",
                        "Closed Captions / Subtitles",
                        if (settings.subtitlesEnabled) "ON" else "OFF",
                        "Enable or disable embedded subtitles by default. You can also select specific subtitle tracks from the channel banner."
                    ),
                    SimplePillItem(
                        "timeshift_preset",
                        "Timeshift Back-Buffer",
                        settings.timeshiftPreset.label,
                        "Keep a rolling in-memory buffer so you can pause and rewind live TV (Off, 5 Min, 15 Min, 30 Min)."
                    ),
                    SimplePillItem(
                        "auto_reconnect",
                        "Auto-Reconnect & Failover",
                        if (settings.autoReconnectEnabled) "ON" else "OFF",
                        "Automatically retry stalled or dropped streams with exponential backoff and switch to backup sources."
                    ),
                    SimplePillItem(
                        "sleep_timer",
                        "Sleep Timer",
                        sleepLabel,
                        "Automatically stop playback after a countdown (Off, 15m, 30m, 45m, 60m, 90m, 120m)."
                    ),
                    SimplePillItem(
                        "buffer_preset",
                        "Stream Buffer Cache",
                        settings.bufferPreset.label,
                        "Higher buffer caches more video ahead to prevent stuttering on slow connections (uses slightly more RAM)."
                    ),
                    SimplePillItem(
                        "live_delay",
                        "Live Playback Delay",
                        delayLabel,
                        "Stay behind the live edge (e.g., 10s Behind) so upcoming video segments are already cached for smoother playback."
                    )
                )
            }
            Page.DVR_STORAGE -> {
                headerTitle.text = "DVR & Storage"
                val quotaLabel = if (settings.dvrMaxStorageGb == 0) "Unlimited" else "${settings.dvrMaxStorageGb} GB"
                val folderLabel = if (settings.recordingTreeUri.isBlank()) "Default (Movies/cnc_tv)" else "Custom External / USB"
                listOf(
                    SimplePillItem(
                        "open_recordings_lib",
                        "Open Recordings & Schedules",
                        "",
                        "Browse, play, resume, rename, or delete saved recordings and manage scheduled DVR timers."
                    ),
                    SimplePillItem(
                        "dvr_pre_roll",
                        "Pre-Roll Buffer",
                        "${settings.dvrPreRollMinutes} min",
                        "Start scheduled recordings early (0, 1, 2, 5, or 10 minutes before program start)."
                    ),
                    SimplePillItem(
                        "dvr_post_roll",
                        "Post-Roll Buffer",
                        "${settings.dvrPostRollMinutes} min",
                        "Keep recording after scheduled end time (0, 2, 5, 10, or 15 minutes)."
                    ),
                    SimplePillItem(
                        "dvr_quota",
                        "Storage Quota (Auto-Cleanup)",
                        quotaLabel,
                        "Automatically delete oldest recordings when total size exceeds this limit (Unlimited, 2 GB, 5 GB, 10 GB, 20 GB, 50 GB)."
                    ),
                    SimplePillItem(
                        "dvr_folder",
                        "Recording Storage Folder",
                        folderLabel,
                        "Choose an external USB drive, SD card, or SAF-mounted network folder for saving recordings."
                    ),
                    SimplePillItem(
                        "dvr_folder_reset",
                        "Reset to Default Folder",
                        "",
                        "Revert recording destination back to internal Movies/cnc_tv."
                    )
                )
            }
            Page.PARENTAL -> {
                headerTitle.text = "Parental Controls"
                val pinSet = host?.isParentalPinSet() == true
                listOf(
                    SimplePillItem("parental_set_pin", if (pinSet) "Change 4-Digit PIN" else "Set 4-Digit PIN", if (pinSet) "Configured" else "Not set", "Create or change your 4-digit parental control PIN."),
                    SimplePillItem("parental_lock_settings", "Lock Settings with PIN", if (settings.lockSettingsWithPin) "ON" else "OFF", "Require PIN before opening Settings."),
                    SimplePillItem("parental_locked_cats", "Locked Categories", "${settings.lockedCategories.size} locked", "Choose which categories require a PIN to open."),
                    SimplePillItem("parental_clear_pin", "Remove PIN & Unlock All", "", "Disables parental controls and clears all channel/category locks.")
                )
            }
            Page.LOCKED_CATEGORIES -> {
                headerTitle.text = "Locked Categories"
                val cats = orderedCategoriesList()
                val locked = settings.lockedCategories
                cats.map { cat ->
                    SimplePillItem("lock_cat:$cat", cat, if (cat in locked) "LOCKED" else "", "Ticked = requires PIN to view channels in $cat.", checked = cat in locked)
                }
            }
            Page.CUSTOM_GROUPS -> {
                headerTitle.text = "Custom Groups"
                val groups = settings.customGroups
                if (groups.isEmpty()) listOf(SimplePillItem("no_groups", "No custom groups yet", "", "Long-press any channel in the channel list and choose 'Add / Remove Custom Group' to create one."))
                else groups.entries.map { (gName, members) -> SimplePillItem("del_group:$gName", gName, "${members.size} ch", "Press OK to delete the '$gName' custom group.") }
            }
            Page.HIDDEN_CHANNELS -> {
                headerTitle.text = "Hidden Channels"
                val hidden = settings.hiddenChannels.sorted()
                if (hidden.isEmpty()) listOf(SimplePillItem("no_hidden_ch", "No hidden channels", "", "Long-press any channel in the channel list to hide it."))
                else hidden.map { norm -> SimplePillItem("unhide_ch:$norm", norm, "Hidden", "Press OK to restore '$norm' back to channel lists.") } +
                    SimplePillItem("unhide_all_ch", "Restore All Hidden Channels", "", "Unhide all ${hidden.size} hidden channels.")
            }
            Page.BACKUP_TOOLS -> {
                headerTitle.text = "Backup, QR & Diagnostics"
                val rulesStatus = if (host?.hasRemoteRulesOverride() == true) "Remote Active" else "Bundled"
                listOf(
                    SimplePillItem("open_qr_setup", "Phone QR Setup & Restore", "Wi-Fi", "Open a local QR code so you can paste Manifest URLs, EPG URLs, or a Backup JSON from your phone browser."),
                    SimplePillItem("export_backup", "Export Settings Backup (JSON)", "", "Save all preferences, favourites, custom groups, and channel numbers as cnctv_backup.json."),
                    SimplePillItem("import_backup", "Import Settings Backup (JSON)", "", "Restore preferences from a previously exported cnctv_backup.json file."),
                    SimplePillItem("remote_rules_url", "Remote channel_rules.json URL", rulesStatus, "Configure a remote URL to fetch updated channel language classification rules with automatic offline fallback."),
                    SimplePillItem("update_remote_rules", "Update Classification Rules Now", rulesStatus, "Download and validate remote channel_rules.json immediately."),
                    SimplePillItem("run_health_check", "Run Stream Health Check", "${settings.deadChannels.size} dead", "Probe channel stream URLs to detect offline/dead streams."),
                    SimplePillItem("hide_dead_channels", "Hide Dead Streams", if (settings.hideDeadChannels) "ON" else "OFF", "Automatically hide channels flagged as dead by the Stream Health Checker."),
                    SimplePillItem("dedup_streams", "Remove Duplicate Stream URLs", "", "Scan loaded channels and strip duplicate stream URLs.")
                )
            }
            Page.HIDDEN_LANGUAGES -> {
                headerTitle.text = "Hidden Languages"
                val allLangs = allLanguagesList()
                val hidden = settings.excludedLanguages
                allLangs.map { lang ->
                    val enabled = lang !in hidden
                    SimplePillItem(
                        id = "hide_lang:$lang",
                        title = lang,
                        value = "",
                        detailHint = "Ticked = visible in TV Guide & categories. Press OK to toggle $lang.",
                        checked = enabled
                    )
                }
            }
            Page.CATEGORIES -> {
                headerTitle.text = "Manage Categories"
                val cats = orderedCategoriesList()
                val hidden = settings.hiddenCategories
                val list = cats.map { cat ->
                    val visible = cat !in hidden
                    val isMoving = movingCategory == cat
                    SimplePillItem(
                        id = "edit_cat:$cat",
                        title = cat,
                        value = if (isMoving) "↕ MOVING" else "",
                        detailHint = if (isMoving) {
                            "Moving $cat — Press ▲ / ▼ to reorder, OK to confirm."
                        } else {
                            "OK: Show / Hide $cat\nLong-press OK: Move up or down (▲ / ▼, then OK to confirm)."
                        },
                        checked = visible
                    )
                }
                list + SimplePillItem(
                    "reset_cats",
                    "Reset Category Order & Visibility",
                    "",
                    "Restore default category order and enable all categories."
                )
            }
            Page.PREFERRED_AUDIO -> {
                headerTitle.text = "Preferred Audio Language"
                val current = settings.preferredAudioLang
                val choices = listOf("" to "Follow Category Language") + allLanguagesList().map { it to it }
                choices.map { (code, label) ->
                    SimplePillItem(
                        "pref_audio:$code",
                        label,
                        if (current == code) "Selected" else "",
                        "Set '$label' as the default audio track when tuning multi-language channels."
                    )
                }
            }
            Page.ACCENT_COLOR -> {
                headerTitle.text = "Accent Color"
                AccentStyler.PRESETS.map { preset ->
                    val selected = settings.accentColorHex.equals(preset.hex, ignoreCase = true)
                    SimplePillItem(
                        "accent:${preset.hex}",
                        preset.name,
                        if (selected) "Active" else preset.hex,
                        "Apply ${preset.name} (${preset.hex}) across all focus pills and highlights."
                    )
                }
            }
        }

        val itemsUnchangedOrder = currentPage == page
        val previousFocusedPos = if (!resetFocus && focusItemId == null) {
            recycler.focusedChild?.let { recycler.getChildAdapterPosition(it) } ?: -1
        } else -1

        adapter.submitList(items)
        val activeMoving = movingCategory
        val movingPos = if (activeMoving != null && page == Page.CATEGORIES) {
            items.indexOfFirst { it.id == "edit_cat:$activeMoving" }
        } else -1

        if (movingPos >= 0) {
            detailHint.text = items[movingPos].detailHint
        } else if (items.isNotEmpty()) {
            val focusedIdx = recycler.focusedChild?.let { recycler.getChildAdapterPosition(it) } ?: -1
            val hintIdx = if (!resetFocus && focusedIdx in items.indices) focusedIdx else 0
            detailHint.text = items[hintIdx].detailHint
        }

        if (resetFocus) {
            recycler.scrollToPosition(0)
            recycler.post {
                recycler.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
            }
        } else if (focusItemId != null || movingPos >= 0 || (itemsUnchangedOrder && recycler.focusedChild == null)) {
            val targetPos = when {
                movingPos >= 0 -> movingPos
                focusItemId != null -> items.indexOfFirst { it.id == focusItemId }
                previousFocusedPos in items.indices -> previousFocusedPos
                else -> -1
            }
            if (targetPos >= 0) {
                recycler.post {
                    val vh = recycler.findViewHolderForAdapterPosition(targetPos)
                    if (vh != null) {
                        if (!vh.itemView.hasFocus()) vh.itemView.requestFocus()
                    } else {
                        (recycler.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(targetPos, 80)
                        recycler.post {
                            recycler.findViewHolderForAdapterPosition(targetPos)?.itemView?.requestFocus()
                        }
                    }
                }
            }
        }
    }

    private fun handleItemClick(item: SimplePillItem) {
        when {
            item.id == "group_manifest" -> navigateTo(Page.MANIFEST)
            item.id == "group_display" -> navigateTo(Page.DISPLAY)
            item.id == "group_playback" -> navigateTo(Page.PLAYBACK)
            item.id == "group_dvr" -> navigateTo(Page.DVR_STORAGE)
            item.id == "group_parental" -> navigateTo(Page.PARENTAL)
            item.id == "group_backup_tools" -> navigateTo(Page.BACKUP_TOOLS)
            item.id == "open_custom_groups" -> navigateTo(Page.CUSTOM_GROUPS)
            item.id == "open_hidden_channels" -> navigateTo(Page.HIDDEN_CHANNELS)
            item.id == "tv_launcher_row" -> { onToggleTvLauncherRow(); renderPage(Page.DISPLAY, resetFocus = false) }
            item.id == "parental_set_pin" -> { hide(); onOpenParentalPinSetup() }
            item.id == "parental_lock_settings" -> { onToggleParentalSettingsLock(); renderPage(Page.PARENTAL, resetFocus = false) }
            item.id == "parental_locked_cats" -> navigateTo(Page.LOCKED_CATEGORIES)
            item.id == "parental_clear_pin" -> { onClearParentalPin(); renderPage(Page.PARENTAL, resetFocus = false) }
            item.id.startsWith("lock_cat:") -> {
                val cat = item.id.removePrefix("lock_cat:")
                val next = settings.lockedCategories.toMutableSet()
                if (cat in next) next.remove(cat) else next.add(cat)
                settings.lockedCategories = next
                renderPage(Page.LOCKED_CATEGORIES, resetFocus = false, focusItemId = item.id)
            }
            item.id.startsWith("del_group:") -> {
                val gName = item.id.removePrefix("del_group:")
                AlertDialog.Builder(context)
                    .setTitle("Delete '$gName'?")
                    .setMessage("Remove this custom group? Channels themselves will not be deleted.")
                    .setPositiveButton("Delete") { _, _ ->
                        settings.deleteCustomGroup(gName)
                        onFiltersChanged()
                        renderPage(Page.CUSTOM_GROUPS, resetFocus = false)
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            item.id.startsWith("unhide_ch:") -> {
                settings.toggleChannelHidden(item.id.removePrefix("unhide_ch:"))
                onFiltersChanged()
                renderPage(Page.HIDDEN_CHANNELS, resetFocus = false)
            }
            item.id == "unhide_all_ch" -> {
                settings.hiddenChannels = emptySet()
                onFiltersChanged()
                renderPage(Page.HIDDEN_CHANNELS, resetFocus = false)
            }
            item.id == "open_qr_setup" -> { hide(); onOpenQrSetup() }
            item.id == "export_backup" -> onExportBackup()
            item.id == "import_backup" -> onImportBackup()
            item.id == "remote_rules_url" -> showRemoteRulesEditorDialog()
            item.id == "update_remote_rules" -> onUpdateRemoteRules()
            item.id == "run_health_check" -> onRunHealthCheck()
            item.id == "hide_dead_channels" -> {
                settings.hideDeadChannels = !settings.hideDeadChannels
                onFiltersChanged()
                renderPage(Page.BACKUP_TOOLS, resetFocus = false)
            }
            item.id == "dedup_streams" -> onDeduplicateStreams()
            item.id == "open_recordings_lib" -> {
                hide()
                onOpenRecordings()
            }
            item.id == "dvr_pre_roll" -> {
                val idx = PRE_ROLL_STEPS.indexOf(settings.dvrPreRollMinutes)
                settings.dvrPreRollMinutes = PRE_ROLL_STEPS[(idx + 1) % PRE_ROLL_STEPS.size]
                renderPage(Page.DVR_STORAGE, resetFocus = false)
            }
            item.id == "dvr_post_roll" -> {
                val idx = POST_ROLL_STEPS.indexOf(settings.dvrPostRollMinutes)
                settings.dvrPostRollMinutes = POST_ROLL_STEPS[(idx + 1) % POST_ROLL_STEPS.size]
                renderPage(Page.DVR_STORAGE, resetFocus = false)
            }
            item.id == "dvr_quota" -> {
                val idx = QUOTA_STEPS.indexOf(settings.dvrMaxStorageGb)
                settings.dvrMaxStorageGb = QUOTA_STEPS[(idx + 1) % QUOTA_STEPS.size]
                renderPage(Page.DVR_STORAGE, resetFocus = false)
            }
            item.id == "dvr_folder" -> onPickRecordingFolder()
            item.id == "dvr_folder_reset" -> {
                settings.recordingTreeUri = ""
                renderPage(Page.DVR_STORAGE, resetFocus = false)
            }
            item.id == "open_donate" -> {
                hide()
                onOpenDonate()
            }
            item.id == "manifest_urls" -> showManifestEditorDialog()
            item.id == "epg_urls" -> showEpgEditorDialog()
            item.id == "epg_refresh_now" -> onRequestEpgRefresh()
            item.id == "refresh_interval" -> {
                val values = RefreshInterval.entries
                settings.refreshInterval = values[(values.indexOf(settings.refreshInterval) + 1) % values.size]
                renderPage(Page.MANIFEST, resetFocus = false)
            }
            item.id == "refresh_now" -> onRequestRefresh()
            item.id == "clear_cache" -> {
                onClearCache()
                renderPage(Page.MANIFEST, resetFocus = false)
            }
            item.id == "open_hidden_langs" -> navigateTo(Page.HIDDEN_LANGUAGES)
            item.id == "open_categories" -> navigateTo(Page.CATEGORIES)
            item.id == "skip_lang_selection" -> {
                settings.noLanguageFilterMode = !settings.noLanguageFilterMode
                renderPage(Page.DISPLAY, resetFocus = false)
                onFiltersChanged()
            }
            item.id == "banner_timeout" -> {
                val idx = TIMEOUT_STEPS.indexOf(settings.bannerTimeoutSeconds)
                settings.bannerTimeoutSeconds = TIMEOUT_STEPS[(idx + 1) % TIMEOUT_STEPS.size]
                renderPage(Page.DISPLAY, resetFocus = false)
            }
            item.id == "open_accent" -> navigateTo(Page.ACCENT_COLOR)
            item.id == "bg_opacity" -> {
                val idx = OPACITY_STEPS.indexOf(settings.bgOpacityPercent)
                settings.bgOpacityPercent = OPACITY_STEPS[(idx + 1) % OPACITY_STEPS.size]
                onOpacityChanged(settings.bgOpacityPercent)
                renderPage(Page.DISPLAY, resetFocus = false)
            }
            item.id == "overlay_blur" -> {
                if (isBlurSupported(context)) {
                    val idx = BLUR_STEPS.indexOf(settings.overlayBlurRadius)
                    settings.overlayBlurRadius = BLUR_STEPS[(idx + 1) % BLUR_STEPS.size]
                    onBlurChanged(settings.overlayBlurRadius)
                    renderPage(Page.DISPLAY, resetFocus = false)
                }
            }
            item.id == "chameleon" -> {
                onToggleChameleon()
                renderPage(Page.DISPLAY, resetFocus = false)
            }
            item.id == "default_quality" -> {
                val idx = QUALITY_STEPS.indexOf(settings.defaultQualityHeight)
                settings.defaultQualityHeight = QUALITY_STEPS[(idx + 1) % QUALITY_STEPS.size]
                renderPage(Page.PLAYBACK, resetFocus = false)
                onPlaybackSettingsChanged()
            }
            item.id == "aspect_mode" -> {
                val values = AspectMode.entries
                settings.aspectMode = values[(values.indexOf(settings.aspectMode) + 1) % values.size]
                renderPage(Page.PLAYBACK, resetFocus = false)
                onPlaybackSettingsChanged()
            }
            item.id == "open_preferred_audio" -> navigateTo(Page.PREFERRED_AUDIO)
            item.id == "subtitles_enabled" -> {
                settings.subtitlesEnabled = !settings.subtitlesEnabled
                renderPage(Page.PLAYBACK, resetFocus = false)
                onPlaybackSettingsChanged()
            }
            item.id == "timeshift_preset" -> {
                val values = TimeshiftPreset.entries
                settings.timeshiftPreset = values[(values.indexOf(settings.timeshiftPreset) + 1) % values.size]
                renderPage(Page.PLAYBACK, resetFocus = false)
                onBufferSettingsChanged()
            }
            item.id == "auto_reconnect" -> {
                settings.autoReconnectEnabled = !settings.autoReconnectEnabled
                renderPage(Page.PLAYBACK, resetFocus = false)
                onAutoReconnectChanged(settings.autoReconnectEnabled)
            }
            item.id == "sleep_timer" -> {
                onSleepTimerCycle()
                renderPage(Page.PLAYBACK, resetFocus = false)
            }
            item.id == "buffer_preset" -> {
                val values = BufferPreset.entries
                settings.bufferPreset = values[(values.indexOf(settings.bufferPreset) + 1) % values.size]
                renderPage(Page.PLAYBACK, resetFocus = false)
                onBufferSettingsChanged()
            }
            item.id == "live_delay" -> {
                val idx = DELAY_STEPS.indexOf(settings.liveDelaySeconds)
                settings.liveDelaySeconds = DELAY_STEPS[(idx + 1) % DELAY_STEPS.size]
                renderPage(Page.PLAYBACK, resetFocus = false)
                onBufferSettingsChanged()
            }
            item.id.startsWith("edit_cat:") -> {
                val cat = item.id.removePrefix("edit_cat:")
                val now = SystemClock.uptimeMillis()
                val activeMoving = movingCategory
                if (activeMoving != null) {
                    if (activeMoving == cat && (swallowKeyUpAfterLongPress || (now - movingEnteredAtMs) < 450L)) {
                        swallowKeyUpAfterLongPress = false
                        return
                    }
                    swallowKeyUpAfterLongPress = false
                    if (activeMoving != cat) {
                        val list = orderedCategoriesList().toMutableList()
                        val fromIdx = list.indexOf(activeMoving)
                        val toIdx = list.indexOf(cat)
                        if (fromIdx >= 0 && toIdx >= 0) {
                            list.removeAt(fromIdx)
                            list.add(toIdx, activeMoving)
                            settings.categoryOrder = list
                            onFiltersChanged()
                        }
                    }
                    movingCategory = null
                    movingConfirmedAtMs = now
                    renderPage(Page.CATEGORIES, resetFocus = false, focusItemId = "edit_cat:$activeMoving")
                } else {
                    if ((now - movingConfirmedAtMs) < 350L) return
                    val next = settings.hiddenCategories.toMutableSet()
                    if (cat in next) next.remove(cat) else next.add(cat)
                    settings.hiddenCategories = next
                    onFiltersChanged()
                    renderPage(Page.CATEGORIES, resetFocus = false, focusItemId = item.id)
                }
            }
            item.id == "reset_cats" -> {
                movingCategory = null
                settings.categoryOrder = emptyList()
                settings.hiddenCategories = emptySet()
                onFiltersChanged()
                renderPage(Page.CATEGORIES, resetFocus = false)
            }
            item.id.startsWith("hide_lang:") -> {
                val lang = item.id.removePrefix("hide_lang:")
                val next = settings.excludedLanguages.toMutableSet()
                if (lang in next) next.remove(lang) else next.add(lang)
                settings.excludedLanguages = next
                renderPage(Page.HIDDEN_LANGUAGES, resetFocus = false)
                onFiltersChanged()
            }
            item.id.startsWith("pref_audio:") -> {
                settings.preferredAudioLang = item.id.removePrefix("pref_audio:")
                renderPage(Page.PREFERRED_AUDIO, resetFocus = false)
                onPlaybackSettingsChanged()
            }
            item.id.startsWith("accent:") -> {
                val hex = item.id.removePrefix("accent:")
                settings.accentColorHex = hex
                val color = AccentStyler.parseColor(hex)
                applyAccent(color)
                onAccentChanged(color)
                renderPage(Page.ACCENT_COLOR, resetFocus = false)
            }
        }
    }

    private fun handleItemLongClick(item: SimplePillItem): Boolean {
        if (currentPage == Page.CATEGORIES && item.id.startsWith("edit_cat:")) {
            val cat = item.id.removePrefix("edit_cat:")
            movingCategory = cat
            movingEnteredAtMs = SystemClock.uptimeMillis()
            swallowKeyUpAfterLongPress = true
            swallowKeyUpAfterConfirm = false
            renderPage(Page.CATEGORIES, resetFocus = false, focusItemId = "edit_cat:$cat")
            detailHint.text = "Moving $cat — Press ▲ / ▼ to reorder, OK to confirm."
            return true
        }
        return false
    }

    private fun handleItemKey(item: SimplePillItem, keyCode: Int, event: KeyEvent): Boolean {
        if (currentPage != Page.CATEGORIES) return false

        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            if (event.action == KeyEvent.ACTION_UP) {
                if (swallowKeyUpAfterLongPress) {
                    swallowKeyUpAfterLongPress = false
                    return true
                }
                if (swallowKeyUpAfterConfirm) {
                    swallowKeyUpAfterConfirm = false
                    return true
                }
            }
        }

        val cat = movingCategory ?: return false
        if (event.action != KeyEvent.ACTION_DOWN) return false

        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                swallowKeyUpAfterLongPress = false
                moveCategoryBy(cat, -1)
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                swallowKeyUpAfterLongPress = false
                moveCategoryBy(cat, +1)
                true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (event.repeatCount > 0) {
                    return true
                }
                val elapsed = SystemClock.uptimeMillis() - movingEnteredAtMs
                if (swallowKeyUpAfterLongPress || elapsed < 350L) {
                    return true
                }
                movingCategory = null
                swallowKeyUpAfterConfirm = true
                movingConfirmedAtMs = SystemClock.uptimeMillis()
                renderPage(Page.CATEGORIES, resetFocus = false, focusItemId = "edit_cat:$cat")
                true
            }
            else -> false
        }
    }

    private fun moveCategoryBy(cat: String, delta: Int) {
        val list = orderedCategoriesList().toMutableList()
        val idx = list.indexOf(cat)
        val target = idx + delta
        if (idx >= 0 && target in list.indices) {
            list[idx] = list[target]
            list[target] = cat
            settings.categoryOrder = list
            onFiltersChanged()
            renderPage(Page.CATEGORIES, resetFocus = false, focusItemId = "edit_cat:$cat")
            detailHint.text = "Moving $cat (#${target + 1}) — Press ▲ / ▼ to move, OK to confirm."
        }
    }

    private fun blurLabel(radius: Int): String = when (radius) {
        8 -> "Low"
        18 -> "Medium"
        32 -> "High"
        else -> "Off"
    }

    private fun allLanguagesList(): List<String> =
        (STANDARD_LANGUAGES + host?.getAllDiscoveredLanguages().orEmpty()).distinct()

    private fun orderedCategoriesList(): List<String> {
        val discovered = host?.getAllDiscoveredCategories().orEmpty()
        val order = settings.categoryOrder
        if (order.isEmpty()) return discovered
        val remaining = LinkedHashSet(discovered)
        val result = ArrayList<String>(discovered.size)
        for (c in order) {
            if (remaining.remove(c)) result.add(c)
        }
        result.addAll(remaining)
        return result
    }

    private fun showManifestEditorDialog() {
        val input = EditText(context).apply {
            setText(settings.manifestUrls.joinToString("\n"))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            maxLines = 6
            setPadding(36, 24, 36, 24)
        }
        AlertDialog.Builder(context)
            .setTitle("Manifest URLs (one per line)")
            .setView(input)
            .setPositiveButton("Save & Sync") { _, _ ->
                val urls = input.text.toString().lines()
                    .map { SettingsStore.resolveManifestInput(it) }
                    .filter { it.isNotEmpty() }
                if (urls.isNotEmpty()) {
                    settings.manifestUrls = urls
                    renderPage(Page.MANIFEST, resetFocus = false)
                    onRequestRefresh()
                }
            }
            .setNeutralButton("Reset Default") { _, _ ->
                settings.resetManifestUrls()
                renderPage(Page.MANIFEST, resetFocus = false)
                onRequestRefresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showEpgEditorDialog() {
        val input = EditText(context).apply {
            setText(settings.epgUrls.joinToString("\n"))
            hint = "https://example.com/epg.xml.gz"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 5
            setPadding(36, 24, 36, 24)
        }
        AlertDialog.Builder(context)
            .setTitle("XMLTV EPG URLs (one per line)")
            .setView(input)
            .setPositiveButton("Save & Sync") { _, _ ->
                val urls = input.text.toString().lines().map { it.trim() }.filter { it.isNotEmpty() }
                settings.epgUrls = urls
                renderPage(Page.MANIFEST, resetFocus = false)
                if (urls.isNotEmpty()) onRequestEpgRefresh()
            }
            .setNeutralButton("Clear") { _, _ ->
                settings.epgUrls = emptyList()
                renderPage(Page.MANIFEST, resetFocus = false)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRemoteRulesEditorDialog() {
        val input = EditText(context).apply {
            setText(settings.remoteRulesUrl)
            hint = "https://example.com/channel_rules.json"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setPadding(36, 24, 36, 24)
        }
        AlertDialog.Builder(context)
            .setTitle("Remote channel_rules.json URL")
            .setView(input)
            .setPositiveButton("Save & Update") { _, _ ->
                settings.remoteRulesUrl = input.text.toString().trim()
                renderPage(Page.BACKUP_TOOLS, resetFocus = false)
                if (settings.remoteRulesUrl.isNotEmpty()) onUpdateRemoteRules()
            }
            .setNeutralButton("Clear") { _, _ ->
                settings.remoteRulesUrl = ""
                renderPage(Page.BACKUP_TOOLS, resetFocus = false)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    companion object {
        private val QUALITY_STEPS = listOf(0, 1080, 720, 480, 360)
        private val TIMEOUT_STEPS = listOf(3, 5, 8, 10, 15, 0)
        private val DELAY_STEPS = listOf(0, 5, 10, 20, 30)
        private val OPACITY_STEPS = listOf(0, 20, 40, 60, 75, 85, 95, 100)
        private val BLUR_STEPS = listOf(0, 8, 18, 32)
        private val PRE_ROLL_STEPS = listOf(0, 1, 2, 5, 10)
        private val POST_ROLL_STEPS = listOf(0, 2, 5, 10, 15)
        private val QUOTA_STEPS = listOf(0, 2, 5, 10, 20, 50)
        private val STANDARD_LANGUAGES = listOf(
            "Hindi", "English", "Tamil", "Telugu", "Malayalam", "Kannada",
            "Bengali", "Marathi", "Gujarati", "Punjabi", "Odia",
            "Bhojpuri", "Assamese", "Urdu", "Others"
        )

        fun isBlurSupported(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
            if (am.isLowRamDevice) return false
            val memInfo = ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)
            val uiModeMgr = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
            val isTv = uiModeMgr?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
            val minRamBytes = if (isTv) 3_000_000_000L else 2_000_000_000L
            return memInfo.totalMem >= minRamBytes
        }
    }
}
