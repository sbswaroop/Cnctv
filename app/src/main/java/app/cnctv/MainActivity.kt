package app.cnctv

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.TextWatcher
import android.util.Rational
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import kotlin.math.abs
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.cnctv.data.epg.EpgRepository
import app.cnctv.data.lang.LanguageClassifier
import app.cnctv.data.model.AspectMode
import app.cnctv.data.model.Channel
import app.cnctv.data.model.FilterMode
import app.cnctv.data.model.ProgramReminder
import app.cnctv.data.model.SubtitleTrackOption
import app.cnctv.data.model.StreamHealthStatus
import app.cnctv.data.prefs.BackupManager
import app.cnctv.data.prefs.ParentalControlManager
import app.cnctv.data.prefs.QrConfigPayload
import app.cnctv.data.prefs.SettingsStore
import app.cnctv.data.repo.CatalogRepository
import app.cnctv.data.repo.ChannelRulesManager
import app.cnctv.player.AudioTrackOption
import app.cnctv.player.DvrRecordingService
import app.cnctv.player.RecordingsRepository
import app.cnctv.player.ScheduledRecordingManager
import app.cnctv.player.StreamHealthChecker
import app.cnctv.player.StreamRecorder
import app.cnctv.player.TvPlayerManager
import app.cnctv.tv.TvLauncherChannelPublisher
import app.cnctv.player.VideoQualityOption
import app.cnctv.ui.AccentStyler
import app.cnctv.ui.ChannelZapNavigator
import app.cnctv.ui.adapter.ChannelAdapter
import app.cnctv.ui.adapter.MenuAdapter
import app.cnctv.ui.adapter.MenuItem
import app.cnctv.ui.adapter.SimplePillAdapter
import app.cnctv.ui.adapter.SimplePillItem
import app.cnctv.ui.controller.AppStateStore
import app.cnctv.ui.controller.ChannelOptionsController
import app.cnctv.ui.controller.KeyEventController
import app.cnctv.ui.controller.ReminderController
import app.cnctv.ui.controller.SleepTimerController
import app.cnctv.ui.dialog.DonateOverlay
import app.cnctv.ui.dialog.NumberPadOverlay
import app.cnctv.ui.dialog.PinPromptOverlay
import app.cnctv.ui.dialog.QrSetupOverlay
import app.cnctv.ui.dialog.RecordingsOverlay
import app.cnctv.ui.dialog.SettingsOverlay
import app.cnctv.ui.dialog.SetupOverlay
import app.cnctv.ui.image.ThumbLoader
import app.cnctv.ui.multiview.MultiViewController
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import java.util.concurrent.Executors

class MainActivity : Activity(), TvPlayerManager.Listener, StreamRecorder.Listener, SettingsOverlay.Host {

    private enum class UiState {
        FULLSCREEN,
        BANNER,
        TV_GUIDE,
        LANGUAGE_PICKER,
        CHANNEL_LIST,
        TRACK_PICKER,
        NUM_PAD,
        SETTINGS,
        DONATE,
        RECORDINGS,
        MULTI_VIEW,
        QR_SETUP,
        SETUP
    }

    private enum class TrackPickerMode {
        QUALITY,
        AUDIO,
        SUBTITLES
    }

    private lateinit var settings: SettingsStore
    private lateinit var stateStore: AppStateStore
    private lateinit var rulesManager: ChannelRulesManager
    private lateinit var repository: CatalogRepository
    private lateinit var epgRepository: EpgRepository
    private lateinit var parentalControl: ParentalControlManager
    private lateinit var tvLauncherPublisher: TvLauncherChannelPublisher
    private lateinit var playerManager: TvPlayerManager
    private lateinit var recordingsRepo: RecordingsRepository
    private lateinit var scheduleManager: ScheduledRecordingManager
    private lateinit var thumbLoader: ThumbLoader
    private lateinit var sleepTimerController: SleepTimerController
    private lateinit var reminderController: ReminderController
    private lateinit var channelOptionsController: ChannelOptionsController
    private lateinit var keyEventController: KeyEventController
    private lateinit var multiViewController: MultiViewController
    private val healthChecker = StreamHealthChecker()

    private lateinit var rootContainer: View
    private lateinit var playerSurface: SurfaceView
    private lateinit var playerTexture: TextureView
    private lateinit var btnPortraitFullscreen: ImageView
    private lateinit var topRightOsdContainer: View
    private var videoWidth: Int = 0
    private var videoHeight: Int = 0
    private var videoPixelRatio: Float = 1f
    private lateinit var bufferingSpinner: ProgressBar
    private lateinit var gestureOsd: TextView
    private lateinit var digitOsd: TextView
    private lateinit var recIndicator: TextView
    private lateinit var sleepTimerIndicator: TextView
    private lateinit var toastBadge: TextView
    private lateinit var subtitleOverlay: TextView

    // Phone Portrait split browser
    private lateinit var portraitBrowserContainer: View
    private lateinit var portraitBackIcon: ImageView
    private lateinit var portraitHeaderTitle: TextView
    private lateinit var portraitSearchContainer: View
    private lateinit var portraitSearchEditText: EditText
    private lateinit var portraitRecyclerView: RecyclerView

    // Left menu (TV Guide + Language Picker + Search)
    private lateinit var leftMenuContainer: View
    private lateinit var menuBackIcon: ImageView
    private lateinit var menuHeaderTitle: TextView
    private lateinit var menuSubtitle: TextView
    private lateinit var searchBarContainer: View
    private lateinit var searchEditText: EditText
    private lateinit var btnVoiceSearch: ImageView
    private lateinit var menuRecyclerView: RecyclerView

    // Bottom Channel List (Screen 3)
    private lateinit var channelListContainer: View
    private lateinit var channelListBackIcon: ImageView
    private lateinit var channelListHeader: TextView
    private lateinit var channelListClock: TextView
    private lateinit var channelRecyclerView: RecyclerView

    // Bottom Channel Banner (Screen 4)
    private lateinit var bannerContainer: View
    private lateinit var bannerThumb: ImageView
    private lateinit var btnBannerPrevChannel: ImageView
    private lateinit var bannerChannelTitle: TextView
    private lateinit var btnBannerNextChannel: ImageView
    private lateinit var bannerMetaLine: TextView
    private lateinit var bannerEpgLine: TextView
    private lateinit var bannerClock: TextView
    private lateinit var btnBannerGuide: ImageView
    private lateinit var btnBannerQuality: ImageView
    private lateinit var btnBannerAudio: ImageView
    private lateinit var btnBannerNumPad: ImageView
    private lateinit var btnBannerRewind: ImageView
    private lateinit var btnBannerForward: ImageView
    private lateinit var btnBannerSubtitles: ImageView
    private lateinit var btnBannerAspect: ImageView
    private lateinit var btnBannerSleep: ImageView
    private lateinit var btnBannerMultiView: ImageView
    private lateinit var btnBannerReminder: ImageView
    private lateinit var btnBannerPip: ImageView
    private lateinit var btnBannerInfo: ImageView
    private lateinit var btnBannerPauseResume: ImageView
    private lateinit var btnBannerFav: ImageView
    private lateinit var btnBannerRecord: ImageView

    // Track Picker
    private lateinit var trackPickerContainer: View
    private lateinit var trackPickerTitle: TextView
    private lateinit var trackPickerRecyclerView: RecyclerView

    private lateinit var settingsOverlay: SettingsOverlay
    private lateinit var donateOverlay: DonateOverlay
    private lateinit var numberPadOverlay: NumberPadOverlay
    private lateinit var recordingsOverlay: RecordingsOverlay
    private lateinit var pinPromptOverlay: PinPromptOverlay
    private lateinit var qrSetupOverlay: QrSetupOverlay
    private lateinit var setupOverlay: SetupOverlay
    private var qrReturnState: UiState = UiState.SETTINGS
    private var pendingDeepLinkChannel: String? = null

    private lateinit var menuAdapter: MenuAdapter
    private lateinit var channelAdapter: ChannelAdapter
    private lateinit var trackPickerAdapter: SimplePillAdapter

    private val bgExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val clockFormat = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())

    private val allChannels: List<Channel> get() = stateStore.allChannels
    private var activeZapList: List<Channel>
        get() = stateStore.activeZapList
        set(value) { stateStore.activeZapList = value }
    private var searchPreviewResults: List<Channel>
        get() = stateStore.searchPreviewResults
        set(value) { stateStore.searchPreviewResults = value }
    private var currentChannel: Channel?
        get() = stateStore.currentChannel
        set(value) { stateStore.currentChannel = value }
    private var activeFilterMode: FilterMode
        get() = stateStore.activeFilterMode
        set(value) { stateStore.activeFilterMode = value }
    private var activeFilterLabel: String
        get() = stateStore.activeFilterLabel
        set(value) { stateStore.activeFilterLabel = value }
    private var selectedCategory: String?
        get() = stateStore.selectedCategory
        set(value) { stateStore.selectedCategory = value }
    private var cameFromLanguagePicker: Boolean
        get() = stateStore.cameFromLanguagePicker
        set(value) { stateStore.cameFromLanguagePicker = value }
    private var isSearchMode: Boolean
        get() = stateStore.isSearchMode
        set(value) { stateStore.isSearchMode = value }

    private var uiState: UiState = UiState.TV_GUIDE
    private var lastBannerFocusedViewId: Int = R.id.btnBannerPauseResume
    private var lastLayoutWidth: Int = 0
    private var lastLayoutHeight: Int = 0
    private var lastLayoutPortrait: Boolean? = null
    private var sourceStatusLabel: String = ""
    private var lastBackPressMs: Long = 0L
    private var exitBackCount: Int = 0
    private var pendingRecordAfterPermission = false

    private val digitBuffer = StringBuilder()

    private var qualityOptions: List<VideoQualityOption> = emptyList()
    private var audioOptions: List<AudioTrackOption> = emptyList()
    private var subtitleOptions: List<SubtitleTrackOption> = emptyList()
    private var trackPickerMode: TrackPickerMode = TrackPickerMode.QUALITY

    private val isTvDevice: Boolean by lazy {
        val uiModeMgr = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        uiModeMgr?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }
    private var isInPipMode: Boolean = false

    private val hideGestureOsdRunnable = Runnable {
        gestureOsd.visibility = View.GONE
    }

    private val hideBannerRunnable = Runnable {
        if (uiState == UiState.BANNER) {
            setUiState(UiState.FULLSCREEN)
        }
    }

    private val hideTvGuideRunnable = Runnable {
        if (uiState == UiState.TV_GUIDE && !isSearchMode) {
            setUiState(UiState.FULLSCREEN)
        }
    }

    private val commitDigitsRunnable = Runnable {
        commitDirectDigits()
    }

    private val hideToastRunnable = Runnable {
        toastBadge.visibility = View.GONE
    }

    private val clockTickRunnable = object : Runnable {
        override fun run() {
            val nowText = clockFormat.format(Date())
            channelListClock.text = nowText
            bannerClock.text = nowText
            mainHandler.postDelayed(this, 30_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        requestedOrientation = if (isTvDevice) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        setContentView(R.layout.activity_main)

        settings = SettingsStore(this)
        stateStore = AppStateStore(settings)
        parentalControl = ParentalControlManager(settings)
        tvLauncherPublisher = TvLauncherChannelPublisher(this, settings)
        rulesManager = ChannelRulesManager(this)
        val rulesJson = rulesManager.loadActiveRulesJson()
        val classifier = LanguageClassifier(rulesJson)
        repository = CatalogRepository(File(filesDir, "catalog_cache.json"), classifier)
        pendingDeepLinkChannel = TvLauncherChannelPublisher.extractChannelNormalizedName(intent)
        epgRepository = EpgRepository(File(cacheDir, "epg_cache.json"))
        thumbLoader = ThumbLoader()
        recordingsRepo = RecordingsRepository(this, settings)
        scheduleManager = ScheduledRecordingManager(
            context = this,
            settings = settings,
            channelLookup = { norm -> allChannels.firstOrNull { it.normalizedName == norm } },
            onStatusMessage = { msg -> showToast(msg) }
        )
        DvrRecordingService.attachListener(this)
        channelOptionsController = ChannelOptionsController(
            context = this,
            settings = settings,
            parental = parentalControl,
            onFavouriteToggled = { _, added ->
                channelAdapter.updateState(currentChannel?.normalizedName, settings.favourites)
                updateBannerLabels()
                refreshTvLauncherRowAsync()
                showToast(if (added) "Added to My Favourites" else "Removed from My Favourites")
            },
            onChannelsModified = {
                stateStore.reapplyCustomNumbers(repository)
                onFiltersUpdated()
                if (uiState == UiState.CHANNEL_LIST) {
                    channelAdapter.submit(activeZapList, currentChannel?.normalizedName, settings.favourites)
                }
                updateBannerLabels()
            },
            onScheduleChannel = { ch -> showQuickScheduleDialogFor(ch) },
            onCheckStreamHealth = { ch -> runSingleChannelHealthCheck(ch) },
            onRequirePinSetup = { onReady -> promptSetNewPin(onReady) },
            onToast = { msg -> showToast(msg) }
        )
        keyEventController = KeyEventController(
            isSetupOrPinVisible = { uiState == UiState.SETUP || pinPromptOverlay.isVisible() },
            isMultiViewVisible = { uiState == UiState.MULTI_VIEW },
            isSearchMode = { isSearchMode },
            isFullscreen = { uiState == UiState.FULLSCREEN },
            isBanner = { uiState == UiState.BANNER },
            isTvGuide = { uiState == UiState.TV_GUIDE },
            hasPendingDigits = { digitBuffer.isNotEmpty() },
            isPaused = { playerManager.isPaused() },
            onDigit = { d -> handleDigitInput(d) },
            onCommitDigits = { commitDirectDigits() },
            onMultiViewCycle = { delta -> multiViewController.cycleFocusedTileChannel(delta) },
            onZapBy = { delta -> zapBy(delta) },
            onTimeshiftSeek = { ms -> performTimeshiftSeek(ms) },
            onOpenNumPad = { setUiState(UiState.NUM_PAD) },
            onVoiceSearch = { launchVoiceSearch() },
            onToggleTvGuide = { setUiState(if (uiState == UiState.TV_GUIDE) UiState.FULLSCREEN else UiState.TV_GUIDE) },
            onTogglePlayPause = {
                lastBannerFocusedViewId = R.id.btnBannerPauseResume
                playerManager.togglePauseResume()
                setUiState(UiState.BANNER)
            },
            onShowBanner = { setUiState(UiState.BANNER) },
            onShowTvGuide = { setUiState(UiState.TV_GUIDE) }
        )
        sleepTimerController = SleepTimerController(
            onTick = { remMins ->
                if (remMins > 0) {
                    sleepTimerIndicator.text = "SLEEP ${remMins}m"
                    sleepTimerIndicator.visibility = if (isInPipMode) View.GONE else View.VISIBLE
                } else {
                    sleepTimerIndicator.visibility = View.GONE
                }
                settingsOverlay.refreshValuesIfVisible()
            },
            onExpired = {
                playerManager.stopForBackground()
                showToast("Sleep timer ended — playback stopped")
                if (!isFinishing) finish()
            }
        )
        reminderController = ReminderController(settings) { reminder ->
            showReminderAlert(reminder)
        }

        bindViews()
        playerSurface.setSecure(false)
        val initialBlur = SettingsOverlay.isBlurSupported(this) &&
            settings.overlayBlurRadius > 0 && !isPhonePortrait()
        playerManager = TvPlayerManager(
            context = this,
            surfaceView = playerSurface,
            textureView = playerTexture,
            listener = this,
            initialBufferPreset = settings.bufferPreset,
            initialLiveDelaySeconds = settings.liveDelaySeconds,
            initialUseTextureView = initialBlur,
            initialTimeshiftPreset = settings.timeshiftPreset,
            initialAutoReconnect = settings.autoReconnectEnabled,
            initialSubtitlesEnabled = settings.subtitlesEnabled,
            initialPreferredSubtitleLang = settings.preferredSubtitleLang.ifBlank { null }
        )
        setupAdapters()
        setupBannerActions()
        setupSearchInput()
        setupVideoTouchAndGestures()
        applyAccentTheme(AccentStyler.parseColor(settings.accentColorHex))
        applyBackgroundOpacity(settings.bgOpacityPercent)

        setUiState(if (settings.hasCompletedSetup) UiState.TV_GUIDE else UiState.SETUP)
        applyResponsiveLayout()
        updateVideoSurfaceAndBlur()
        loadCatalogsOnStartup()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        val norm = TvLauncherChannelPublisher.extractChannelNormalizedName(intent)
        if (!norm.isNullOrBlank()) {
            val ch = stateStore.findByNormalizedName(norm)
            if (ch != null) { tuneChannel(ch, preferredLangOverride()); setUiState(UiState.BANNER) }
            else pendingDeepLinkChannel = norm
        }
    }

    override fun onStart() {
        super.onStart()
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        mainHandler.removeCallbacks(clockTickRunnable)
        mainHandler.post(clockTickRunnable)
        reminderController.start()
        scheduleManager.start()
        if (DvrRecordingService.isServiceRecording && !isInPipMode) {
            recIndicator.visibility = View.VISIBLE
        }
        if (uiState != UiState.MULTI_VIEW) {
            playerManager.resumeCurrentChannel()
        }
    }

    override fun onResume() {
        super.onResume()
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        rootContainer.post {
            applyResponsiveLayout()
            applyAspectRatio()
            refreshPortraitOrOverlayVisibility()
        }
    }

    override fun onStop() {
        super.onStop()
        mainHandler.removeCallbacks(clockTickRunnable)
        mainHandler.removeCallbacks(hideBannerRunnable)
        mainHandler.removeCallbacks(hideTvGuideRunnable)
        mainHandler.removeCallbacks(commitDigitsRunnable)
        saveActiveRecordingResumePosition()
        reminderController.stop()
        scheduleManager.stop()
        if (multiViewController.isVisible()) {
            multiViewController.hide()
            uiState = UiState.FULLSCREEN
        }
        playerManager.stopForBackground()
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)
        playerSurface = findViewById(R.id.playerSurface)
        playerTexture = findViewById(R.id.playerTexture)
        btnPortraitFullscreen = findViewById(R.id.btnPortraitFullscreen)
        topRightOsdContainer = findViewById(R.id.topRightOsdContainer)
        bufferingSpinner = findViewById(R.id.bufferingSpinner)
        gestureOsd = findViewById(R.id.gestureOsd)
        digitOsd = findViewById(R.id.digitOsd)
        recIndicator = findViewById(R.id.recIndicator)
        sleepTimerIndicator = findViewById(R.id.sleepTimerIndicator)
        toastBadge = findViewById(R.id.toastBadge)
        subtitleOverlay = findViewById(R.id.subtitleOverlay)

        portraitBrowserContainer = findViewById(R.id.portraitBrowserContainer)
        portraitBackIcon = findViewById(R.id.portraitBackIcon)
        portraitHeaderTitle = findViewById(R.id.portraitHeaderTitle)
        portraitSearchContainer = findViewById(R.id.portraitSearchContainer)
        portraitSearchEditText = findViewById(R.id.portraitSearchEditText)
        portraitRecyclerView = findViewById(R.id.portraitRecyclerView)

        leftMenuContainer = findViewById(R.id.leftMenuContainer)
        menuBackIcon = findViewById(R.id.menuBackIcon)
        menuHeaderTitle = findViewById(R.id.menuHeaderTitle)
        menuSubtitle = findViewById(R.id.menuSubtitle)
        searchBarContainer = findViewById(R.id.searchBarContainer)
        searchEditText = findViewById(R.id.searchEditText)
        btnVoiceSearch = findViewById(R.id.btnVoiceSearch)
        menuRecyclerView = findViewById(R.id.menuRecyclerView)

        channelListContainer = findViewById(R.id.channelListContainer)
        channelListBackIcon = findViewById(R.id.channelListBackIcon)
        channelListHeader = findViewById(R.id.channelListHeader)
        channelListClock = findViewById(R.id.channelListClock)
        channelRecyclerView = findViewById(R.id.channelRecyclerView)

        bannerContainer = findViewById(R.id.bannerContainer)
        bannerThumb = findViewById(R.id.bannerThumb)
        btnBannerPrevChannel = findViewById(R.id.btnBannerPrevChannel)
        bannerChannelTitle = findViewById(R.id.bannerChannelTitle)
        btnBannerNextChannel = findViewById(R.id.btnBannerNextChannel)
        bannerMetaLine = findViewById(R.id.bannerMetaLine)
        bannerEpgLine = findViewById(R.id.bannerEpgLine)
        bannerClock = findViewById(R.id.bannerClock)
        btnBannerGuide = findViewById(R.id.btnBannerGuide)
        btnBannerQuality = findViewById(R.id.btnBannerQuality)
        btnBannerAudio = findViewById(R.id.btnBannerAudio)
        btnBannerNumPad = findViewById(R.id.btnBannerNumPad)
        btnBannerRewind = findViewById(R.id.btnBannerRewind)
        btnBannerForward = findViewById(R.id.btnBannerForward)
        btnBannerSubtitles = findViewById(R.id.btnBannerSubtitles)
        btnBannerAspect = findViewById(R.id.btnBannerAspect)
        btnBannerSleep = findViewById(R.id.btnBannerSleep)
        btnBannerMultiView = findViewById(R.id.btnBannerMultiView)
        btnBannerReminder = findViewById(R.id.btnBannerReminder)
        btnBannerPip = findViewById(R.id.btnBannerPip)
        btnBannerInfo = findViewById(R.id.btnBannerInfo)
        btnBannerPauseResume = findViewById(R.id.btnBannerPauseResume)
        btnBannerFav = findViewById(R.id.btnBannerFav)
        btnBannerRecord = findViewById(R.id.btnBannerRecord)

        trackPickerContainer = findViewById(R.id.trackPickerContainer)
        trackPickerTitle = findViewById(R.id.trackPickerTitle)
        trackPickerRecyclerView = findViewById(R.id.trackPickerRecyclerView)

        settingsOverlay = SettingsOverlay(
            context = this,
            rootView = findViewById(R.id.settingsInclude),
            settings = settings,
            onRequestRefresh = { triggerManifestRefresh(showFeedback = true) },
            onRequestEpgRefresh = { triggerEpgRefresh(showFeedback = true) },
            onFiltersChanged = { onFiltersUpdated() },
            onPlaybackSettingsChanged = {
                playerManager.updatePreferences(
                    preferredLanguageName = preferredLangOverride(),
                    defaultMaxHeight = settings.defaultQualityHeight,
                    enableSubtitles = settings.subtitlesEnabled,
                    preferredSubtitleLang = settings.preferredSubtitleLang
                )
                applyAspectRatio()
                updateBannerLabels()
            },
            onBufferSettingsChanged = {
                playerManager.updateBufferSettings(
                    preset = settings.bufferPreset,
                    delaySeconds = settings.liveDelaySeconds,
                    timeshift = settings.timeshiftPreset
                )
                showToast("Buffer: ${settings.bufferPreset.label} · Timeshift: ${settings.timeshiftPreset.label}")
            },
            onAutoReconnectChanged = { enabled ->
                playerManager.updateAutoReconnect(enabled)
                showToast(if (enabled) "Auto-Reconnect enabled" else "Auto-Reconnect disabled")
            },
            onSleepTimerCycle = {
                val mins = sleepTimerController.cycleNextPreset()
                showToast(if (mins > 0) "Sleep timer: ${mins}m" else "Sleep timer off")
            },
            onAccentChanged = { color -> applyAccentTheme(color) },
            onOpacityChanged = { pct -> applyBackgroundOpacity(pct) },
            onBlurChanged = { _ -> updateVideoSurfaceAndBlur() },
            onToggleChameleon = { toggleChameleonMode() },
            onOpenRecordings = { setUiState(UiState.RECORDINGS) },
            onPickRecordingFolder = { launchRecordingFolderPicker() },
            onOpenParentalPinSetup = { promptSetNewPin { setUiState(UiState.SETTINGS) } },
            onClearParentalPin = { parentalControl.clearPin(); showToast("Parental PIN removed") },
            onToggleParentalSettingsLock = {
                if (!parentalControl.isPinConfigured()) showToast("Set a 4-digit PIN first")
                else settings.lockSettingsWithPin = !settings.lockSettingsWithPin
            },
            onExportBackup = { exportSettingsBackup() },
            onImportBackup = { importSettingsBackup() },
            onOpenQrSetup = { qrReturnState = UiState.SETTINGS; setUiState(UiState.QR_SETUP) },
            onUpdateRemoteRules = { updateRemoteClassificationRules() },
            onRunHealthCheck = { runBatchHealthCheck() },
            onDeduplicateStreams = { deduplicateCatalogStreams() },
            onToggleTvLauncherRow = {
                settings.tvLauncherRowEnabled = !settings.tvLauncherRowEnabled
                if (settings.tvLauncherRowEnabled) { refreshTvLauncherRowAsync(); showToast("Android TV home row enabled") }
                else { bgExecutor.execute { tvLauncherPublisher.removeHomeChannelRow() }; showToast("Android TV home row disabled") }
            },
            onOpenDonate = { setUiState(UiState.DONATE) },
            onClearCache = {
                thumbLoader.clear()
                File(filesDir, "catalog_cache.json").delete()
                epgRepository.clear()
                settings.lastSyncMs = 0L
                settings.epgLastSyncMs = 0L
                showToast("Cache cleared")
            },
            onClose = { setUiState(UiState.TV_GUIDE) }
        )
        settingsOverlay.attachHost(this)

        donateOverlay = DonateOverlay(
            context = this,
            rootView = findViewById(R.id.donateInclude),
            onToast = { msg -> showToast(msg) },
            onClose = { setUiState(UiState.SETTINGS) }
        )

        multiViewController = MultiViewController(
            context = this,
            rootView = findViewById(R.id.multiViewInclude),
            onPromoteChannel = { ch ->
                setUiState(UiState.BANNER)
                tuneChannel(ch, preferredLangOverride())
            },
            onClose = {
                setUiState(UiState.FULLSCREEN)
                playerManager.resumeCurrentChannel()
            }
        )

        recordingsOverlay = RecordingsOverlay(
            context = this,
            rootView = findViewById(R.id.recordingsInclude),
            recordingsRepo = recordingsRepo,
            scheduleManager = scheduleManager,
            onPlayRecording = { rec ->
                setUiState(UiState.FULLSCREEN)
                playerManager.playLocalFile(rec.uriString, rec.displayName, rec.resumePositionMs)
                showToast("Playing: ${rec.displayName}")
            },
            onRequestQuickSchedule = { showQuickScheduleDialog() },
            onToast = { msg -> showToast(msg) },
            onClose = { setUiState(UiState.TV_GUIDE) }
        )

        numberPadOverlay = NumberPadOverlay(
            context = this,
            rootView = findViewById(R.id.numPadInclude),
            lookupPreview = { num -> ChannelZapNavigator.findByChannelNumber(allChannels, num) },
            onSubmitNumber = { num -> jumpToChannelNumber(num) },
            onClose = { setUiState(UiState.BANNER) }
        )

        pinPromptOverlay = PinPromptOverlay(context = this, rootView = findViewById(R.id.pinPromptInclude))

        qrSetupOverlay = QrSetupOverlay(
            context = this,
            rootView = findViewById(R.id.qrSetupInclude),
            onPayloadReceived = { payload -> applyQrPayload(payload) },
            onClose = { setUiState(qrReturnState) }
        )

        setupOverlay = SetupOverlay(
            context = this,
            rootView = findViewById(R.id.setupInclude),
            settings = settings,
            onAccentPreview = { color -> applyAccentTheme(color) },
            onToast = { msg -> showToast(msg) },
            onOpenQrSetup = { qrReturnState = UiState.SETUP; setUiState(UiState.QR_SETUP) },
            onComplete = {
                applyAccentTheme(AccentStyler.parseColor(settings.accentColorHex))
                onFiltersUpdated()
                if (settings.manifestUrls.isNotEmpty()) {
                    triggerManifestRefresh(showFeedback = true)
                }
                val visible = ChannelZapNavigator.visiblePool(activeZapList, allChannels, settings.excludedLanguages)
                if (visible.isNotEmpty()) {
                    val lastName = settings.lastChannelNormalizedName
                    val initial = visible.firstOrNull { it.normalizedName == lastName } ?: visible.first()
                    tuneChannel(initial, settings.preferredAudioLang.ifBlank { null })
                }
                setUiState(UiState.TV_GUIDE)
            }
        )

        rootContainer.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            val w = right - left
            val h = bottom - top
            val portrait = isPhonePortrait()
            if (w != lastLayoutWidth || h != lastLayoutHeight || portrait != lastLayoutPortrait) {
                lastLayoutWidth = w
                lastLayoutHeight = h
                lastLayoutPortrait = portrait
                applyResponsiveLayout()
                applyAspectRatio()
            }
        }
        menuBackIcon.setOnClickListener { @Suppress("DEPRECATION") onBackPressed() }
        channelListBackIcon.setOnClickListener { @Suppress("DEPRECATION") onBackPressed() }
        portraitBackIcon.setOnClickListener { @Suppress("DEPRECATION") onBackPressed() }
        btnPortraitFullscreen.setOnClickListener {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            setUiState(UiState.FULLSCREEN)
        }
        btnBannerPip.visibility =
            if (!isTvDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) View.VISIBLE else View.GONE
    }

    private fun isPhonePortrait(): Boolean =
        !isTvDevice && !isInPipMode && resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

    private fun portraitVideoHeightPx(): Int {
        val w = if (rootContainer.width > 0) rootContainer.width else resources.displayMetrics.widthPixels
        return (w * 9f / 16f).roundToInt().coerceAtLeast(180)
    }

    private fun applyResponsiveLayout() {
        val dm = resources.displayMetrics
        val d = dm.density
        val portrait = isPhonePortrait()

        // Left menu width on landscape
        val maxMenuW = (280f * d).roundToInt()
        val menuLp = leftMenuContainer.layoutParams
        val targetMenuW = if (dm.widthPixels < (600f * d)) (dm.widthPixels * 0.68f).roundToInt().coerceAtMost(maxMenuW) else maxMenuW
        if (menuLp.width != targetMenuW) {
            menuLp.width = targetMenuW
            leftMenuContainer.layoutParams = menuLp
        }

        // Portrait split browser below upper 16:9 video area
        val videoH = portraitVideoHeightPx()
        val rootH = if (rootContainer.height > 0) rootContainer.height else dm.heightPixels
        if (portrait) {
            val bLp = portraitBrowserContainer.layoutParams as FrameLayout.LayoutParams
            val targetH = (rootH - videoH).coerceAtLeast(200)
            if (bLp.height != targetH) {
                bLp.height = targetH
                portraitBrowserContainer.layoutParams = bLp
            }
            val fsLp = btnPortraitFullscreen.layoutParams as FrameLayout.LayoutParams
            val margin10 = (10f * d).roundToInt()
            val desiredTop = (videoH - fsLp.height - margin10).coerceAtLeast(margin10)
            if (fsLp.topMargin != desiredTop || fsLp.marginEnd != margin10) {
                fsLp.topMargin = desiredTop
                fsLp.marginEnd = margin10
                btnPortraitFullscreen.layoutParams = fsLp
            }
        }

        // Make Settings / Setup / Donate responsive on narrow portrait screens
        val narrow = dm.widthPixels < (600f * d)
        findViewById<LinearLayout>(R.id.settingsInclude)?.let { root ->
            val targetOrientation = if (narrow) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            if (root.orientation != targetOrientation) root.orientation = targetOrientation
            val pad = ((if (narrow) 18f else 36f) * d).roundToInt()
            if (root.paddingLeft != pad || root.paddingTop != pad) {
                root.setPadding(pad, pad, pad, pad)
            }
            findViewById<View>(R.id.settingsListColumn)?.let { col ->
                val lp = col.layoutParams as LinearLayout.LayoutParams
                val targetW = if (narrow) LinearLayout.LayoutParams.MATCH_PARENT else (520f * d).roundToInt()
                val targetH = if (narrow) 0 else LinearLayout.LayoutParams.MATCH_PARENT
                val targetWeight = if (narrow) 1f else 0f
                if (lp.width != targetW || lp.height != targetH || lp.weight != targetWeight) {
                    lp.width = targetW
                    lp.height = targetH
                    lp.weight = targetWeight
                    col.layoutParams = lp
                }
            }
            findViewById<View>(R.id.settingsDetailHint)?.let { hint ->
                val lp = hint.layoutParams as LinearLayout.LayoutParams
                val targetW = if (narrow) LinearLayout.LayoutParams.MATCH_PARENT else 0
                val targetWeight = if (narrow) 0f else 1f
                val targetStart = if (narrow) 0 else (40f * d).roundToInt()
                val targetTop = if (narrow) (10f * d).roundToInt() else (56f * d).roundToInt()
                if (lp.width != targetW || lp.weight != targetWeight ||
                    lp.marginStart != targetStart || lp.topMargin != targetTop
                ) {
                    lp.width = targetW
                    lp.height = LinearLayout.LayoutParams.WRAP_CONTENT
                    lp.weight = targetWeight
                    lp.marginStart = targetStart
                    lp.topMargin = targetTop
                    hint.layoutParams = lp
                }
            }
        }
        findViewById<View>(R.id.setupCardContainer)?.let { card ->
            val lp = card.layoutParams as FrameLayout.LayoutParams
            val targetW = if (dm.widthPixels < (680f * d)) FrameLayout.LayoutParams.MATCH_PARENT else (640f * d).roundToInt()
            if (lp.width != targetW) {
                lp.width = targetW
                card.layoutParams = lp
            }
        }
        findViewById<LinearLayout>(R.id.donateColumnsContainer)?.let { cols ->
            val targetOrient = if (narrow) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            if (cols.orientation != targetOrient) cols.orientation = targetOrient
            findViewById<View>(R.id.donateCryptoCard)?.let { card ->
                val lp = card.layoutParams as LinearLayout.LayoutParams
                val targetW = if (narrow) LinearLayout.LayoutParams.MATCH_PARENT else (420f * d).roundToInt()
                val targetH = if (narrow) LinearLayout.LayoutParams.WRAP_CONTENT else LinearLayout.LayoutParams.MATCH_PARENT
                val targetTop = if (narrow) (16f * d).roundToInt() else 0
                if (lp.width != targetW || lp.height != targetH || lp.topMargin != targetTop) {
                    lp.width = targetW
                    lp.height = targetH
                    lp.topMargin = targetTop
                    card.layoutParams = lp
                }
            }
        }
    }

    private fun setupVideoTouchAndGestures() {
        playerSurface.isFocusable = false
        playerSurface.isFocusableInTouchMode = false
        playerTexture.isFocusable = false
        playerTexture.isFocusableInTouchMode = false
        if (isTvDevice) {
            return
        }

        val audioMgr = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxVol = audioMgr.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var startX = 0f
        var startY = 0f
        var isDragging = false
        var dragLeft = false
        var startVolFloat = 0f
        var startBrightness = 0.5f

        val touchListener = View.OnTouchListener { v, event ->
            if (isInPipMode) return@OnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    isDragging = false
                    dragLeft = startX < (v.width / 2f)
                    startVolFloat = audioMgr.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                    val curB = window.attributes.screenBrightness
                    startBrightness = if (curB >= 0f) {
                        curB
                    } else {
                        val sysB = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
                        (sysB / 255f).coerceIn(0.05f, 1f)
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isPhonePortrait() || (uiState != UiState.FULLSCREEN && uiState != UiState.BANNER)) {
                        return@OnTouchListener false
                    }
                    val dx = event.x - startX
                    val dy = startY - event.y
                    if (!isDragging && abs(dy) > touchSlop && abs(dy) > abs(dx)) {
                        isDragging = true
                    }
                    if (isDragging && v.height > 0) {
                        val fraction = dy / (v.height * 0.65f)
                        if (dragLeft) {
                            val nextB = (startBrightness + fraction).coerceIn(0.02f, 1f)
                            val lp = window.attributes
                            lp.screenBrightness = nextB
                            window.attributes = lp
                            showGestureOsd("Brightness: ${(nextB * 100f).roundToInt()}%")
                        } else {
                            val nextVolF = (startVolFloat + fraction * maxVol).coerceIn(0f, maxVol.toFloat())
                            audioMgr.setStreamVolume(AudioManager.STREAM_MUSIC, nextVolF.roundToInt(), 0)
                            val pct = ((nextVolF / maxVol) * 100f).roundToInt().coerceIn(0, 100)
                            showGestureOsd("Volume: $pct%")
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!isDragging && event.actionMasked == MotionEvent.ACTION_UP) {
                        handleVideoTap()
                    }
                    if (isDragging) {
                        mainHandler.removeCallbacks(hideGestureOsdRunnable)
                        mainHandler.postDelayed(hideGestureOsdRunnable, 900L)
                    }
                    isDragging = false
                    true
                }
                else -> false
            }
        }
        playerSurface.setOnTouchListener(touchListener)
        playerTexture.setOnTouchListener(touchListener)
        playerSurface.isFocusable = false
        playerSurface.isFocusableInTouchMode = false
        playerTexture.isFocusable = false
        playerTexture.isFocusableInTouchMode = false
    }

    private fun handleVideoTap() {
        if (isPhonePortrait()) return
        when (uiState) {
            UiState.FULLSCREEN -> setUiState(UiState.BANNER)
            UiState.BANNER -> setUiState(UiState.FULLSCREEN)
            UiState.TRACK_PICKER -> setUiState(UiState.BANNER)
            UiState.TV_GUIDE, UiState.LANGUAGE_PICKER -> {
                if (isSearchMode) {
                    hideSoftKeyboard()
                    isSearchMode = false
                }
                setUiState(UiState.FULLSCREEN)
            }
            else -> Unit
        }
    }

    private fun showGestureOsd(label: String) {
        mainHandler.removeCallbacks(hideGestureOsdRunnable)
        gestureOsd.text = label
        gestureOsd.visibility = View.VISIBLE
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!isTvDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            currentChannel != null && uiState != UiState.SETUP && !isFinishing
        ) {
            enterPipMode()
        }
    }

    private fun enterPipMode() {
        if (isTvDevice || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val ratio = if (videoWidth > 0 && videoHeight > 0) {
            val r = (videoWidth.toFloat() * videoPixelRatio) / videoHeight.toFloat()
            val clamped = r.coerceIn(0.45f, 2.35f)
            Rational((clamped * 100).roundToInt(), 100)
        } else {
            Rational(16, 9)
        }
        try {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(ratio)
                .build()
            enterPictureInPictureMode(params)
        } catch (_: Exception) {
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            setUiState(UiState.FULLSCREEN)
            recIndicator.visibility = View.GONE
            sleepTimerIndicator.visibility = View.GONE
            subtitleOverlay.visibility = View.GONE
            toastBadge.visibility = View.GONE
            digitOsd.visibility = View.GONE
            gestureOsd.visibility = View.GONE
        } else if (DvrRecordingService.isServiceRecording) {
            recIndicator.visibility = View.VISIBLE
        }
        updateVideoSurfaceAndBlur()
        rootContainer.post {
            applyResponsiveLayout()
            applyAspectRatio()
            refreshPortraitOrOverlayVisibility()
        }
    }

    private fun applyAccentTheme(color: Int) {
        menuAdapter.setAccentColor(color)
        channelAdapter.setAccentColor(color)
        trackPickerAdapter.setAccentColor(color)
        settingsOverlay.applyAccent(color)
        donateOverlay.applyAccent(color)
        numberPadOverlay.applyAccent(color)
        multiViewController.applyAccent(color)
        recordingsOverlay.applyAccent(color)
        pinPromptOverlay.applyAccent(color)
        qrSetupOverlay.applyAccent(color)

        val d = resources.displayMetrics.density
        val sqRadius = 11f * d
        val strokePx = (1f * d).roundToInt().coerceAtLeast(1)
        val normalBg = Color.parseColor("#24FFFFFF")
        listOf(
            btnBannerPrevChannel, btnBannerNextChannel,
            btnBannerGuide, btnBannerQuality, btnBannerAudio, btnBannerNumPad,
            btnBannerRewind, btnBannerForward, btnBannerSubtitles, btnBannerAspect,
            btnBannerSleep, btnBannerMultiView, btnBannerReminder,
            btnBannerPip, btnBannerInfo,
            btnBannerPauseResume, btnBannerFav, btnBannerRecord, btnPortraitFullscreen
        ).forEach { btn ->
            btn.background = AccentStyler.squareButtonBackground(color, sqRadius, strokePx, normalBg)
        }
        val iconTint = AccentStyler.pillTextColor(color)
        listOf(
            btnBannerPrevChannel, btnBannerNextChannel,
            btnBannerGuide, btnBannerQuality, btnBannerAudio, btnBannerNumPad,
            btnBannerRewind, btnBannerForward, btnBannerSubtitles, btnBannerAspect,
            btnBannerSleep, btnBannerMultiView, btnBannerReminder,
            btnBannerPip, btnBannerInfo,
            btnBannerPauseResume, btnPortraitFullscreen
        ).forEach { btn ->
            btn.imageTintList = iconTint
        }
        btnVoiceSearch.background = AccentStyler.pillBackground(color, 21f * d, normalBg)
        btnVoiceSearch.imageTintList = iconTint
        setupOverlay.applyAccent(color)
        updateBannerLabels()
    }

    private fun applyBackgroundOpacity(percent: Int) {
        val alpha = ((percent.coerceIn(0, 100) / 100f) * 255f).roundToInt().coerceIn(0, 255)
        val panelColor = Color.argb(alpha, 7, 10, 14)
        leftMenuContainer.setBackgroundColor(panelColor)
        channelListContainer.setBackgroundColor(panelColor)
        bannerContainer.setBackgroundColor(panelColor)
        trackPickerContainer.setBackgroundColor(panelColor)
    }

    private fun toggleChameleonMode() {
        val nextEnabled = !settings.chameleonEnabled
        val pm = packageManager
        val defaultComp = ComponentName(this, "app.cnctv.LauncherDefault")
        val liveTvComp = ComponentName(this, "app.cnctv.LauncherLiveTv")
        try {
            pm.setComponentEnabledSetting(
                defaultComp,
                if (nextEnabled) PackageManager.COMPONENT_ENABLED_STATE_DISABLED else PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
            pm.setComponentEnabledSetting(
                liveTvComp,
                if (nextEnabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
            settings.chameleonEnabled = nextEnabled
            showToast(
                if (nextEnabled) "Launcher identity set to 'Live TV'"
                else "Launcher identity set to 'cnc tv'"
            )
        } catch (e: Exception) {
            showToast("Launcher update failed: ${e.message ?: "unsupported"}")
        }
    }

    private fun setupAdapters() {
        menuAdapter = MenuAdapter { item -> onMenuItemSelected(item) }
        menuRecyclerView.layoutManager = LinearLayoutManager(this)
        menuRecyclerView.itemAnimator = null
        menuRecyclerView.adapter = menuAdapter

        channelAdapter = ChannelAdapter(
            thumbLoader = thumbLoader,
            onChannelClick = { ch ->
                tuneChannel(ch, preferredLangOverride())
                if (!isPhonePortrait()) {
                    setUiState(UiState.BANNER)
                }
            },
            onChannelLongClick = { ch -> channelOptionsController.showOptionsFor(ch) },
            epgLookup = { ch -> epgRepository.getNowNext(ch.name) }
        )
        channelRecyclerView.layoutManager = LinearLayoutManager(this)
        channelRecyclerView.itemAnimator = null
        channelRecyclerView.adapter = channelAdapter

        portraitRecyclerView.layoutManager = LinearLayoutManager(this)
        portraitRecyclerView.itemAnimator = null
        portraitRecyclerView.adapter = menuAdapter

        trackPickerAdapter = SimplePillAdapter(
            onItemClick = { item -> onTrackPickerSelected(item) }
        )
        trackPickerRecyclerView.layoutManager = LinearLayoutManager(this)
        trackPickerRecyclerView.itemAnimator = null
        trackPickerRecyclerView.adapter = trackPickerAdapter
    }

    private fun setupBannerActions() {
        val bannerButtons = listOf(
            btnBannerPrevChannel, btnBannerNextChannel,
            btnBannerGuide, btnBannerQuality, btnBannerAudio,
            btnBannerNumPad, btnBannerRewind, btnBannerForward,
            btnBannerSubtitles, btnBannerAspect, btnBannerSleep,
            btnBannerMultiView, btnBannerReminder,
            btnBannerPip, btnBannerPauseResume, btnBannerFav, btnBannerRecord
        )
        bannerButtons.forEach { btn ->
            btn.setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) lastBannerFocusedViewId = v.id
            }
        }
        btnBannerPrevChannel.setOnClickListener {
            lastBannerFocusedViewId = it.id
            zapBy(-1)
            resetBannerAutoHide()
        }
        btnBannerNextChannel.setOnClickListener {
            lastBannerFocusedViewId = it.id
            zapBy(+1)
            resetBannerAutoHide()
        }
        btnBannerGuide.setOnClickListener {
            lastBannerFocusedViewId = it.id
            setUiState(UiState.TV_GUIDE)
        }
        btnBannerQuality.setOnClickListener {
            lastBannerFocusedViewId = it.id
            openQualityPicker()
        }
        btnBannerAudio.setOnClickListener {
            lastBannerFocusedViewId = it.id
            openAudioPicker()
        }
        btnBannerInfo.visibility = View.GONE
        btnBannerFav.setOnClickListener {
            lastBannerFocusedViewId = it.id
            val ch = currentChannel ?: return@setOnClickListener
            val added = settings.toggleFavourite(ch.normalizedName)
            updateBannerLabels()
            channelAdapter.updateState(ch.normalizedName, settings.favourites)
            showToast(if (added) "Added to My Favourites" else "Removed from My Favourites")
            resetBannerAutoHide()
        }
        btnBannerNumPad.setOnClickListener {
            lastBannerFocusedViewId = it.id
            setUiState(UiState.NUM_PAD)
        }
        btnBannerRewind.setOnClickListener {
            lastBannerFocusedViewId = it.id
            performTimeshiftSeek(-15_000L)
            resetBannerAutoHide()
        }
        btnBannerForward.setOnClickListener {
            lastBannerFocusedViewId = it.id
            performTimeshiftSeek(+15_000L)
            resetBannerAutoHide()
        }
        btnBannerForward.setOnLongClickListener {
            lastBannerFocusedViewId = it.id
            if (playerManager.seekToLive()) showToast("Jumped to Live Edge")
            resetBannerAutoHide()
            true
        }
        btnBannerSubtitles.setOnClickListener {
            lastBannerFocusedViewId = it.id
            openSubtitlePicker()
        }
        btnBannerAspect.setOnClickListener {
            lastBannerFocusedViewId = it.id
            val modes = AspectMode.entries
            settings.aspectMode = modes[(modes.indexOf(settings.aspectMode) + 1) % modes.size]
            applyAspectRatio()
            updateBannerLabels()
            showToast("Aspect: ${settings.aspectMode.label}")
            resetBannerAutoHide()
        }
        btnBannerSleep.setOnClickListener {
            lastBannerFocusedViewId = it.id
            val mins = sleepTimerController.cycleNextPreset()
            showToast(if (mins > 0) "Sleep timer: ${mins}m" else "Sleep timer off")
            resetBannerAutoHide()
        }
        btnBannerMultiView.setOnClickListener {
            lastBannerFocusedViewId = it.id
            openMultiView()
        }
        btnBannerReminder.setOnClickListener {
            lastBannerFocusedViewId = it.id
            toggleNextProgramReminder()
            resetBannerAutoHide()
        }
        btnBannerPip.setOnClickListener {
            lastBannerFocusedViewId = it.id
            enterPipMode()
        }
        btnBannerRecord.setOnClickListener {
            lastBannerFocusedViewId = it.id
            toggleRecording()
        }
        btnBannerRecord.setOnLongClickListener {
            lastBannerFocusedViewId = it.id
            showQuickScheduleDialog()
            true
        }
        btnBannerPauseResume.setOnClickListener {
            lastBannerFocusedViewId = it.id
            togglePauseResumePlayback()
        }
    }

    private fun togglePauseResumePlayback() {
        val paused = playerManager.togglePauseResume()
        updateBannerLabels()
        resetBannerAutoHide()
        showToast(if (paused) "Paused" else "Resuming")
    }

    private fun toggleRecording() {
        if (DvrRecordingService.isServiceRecording) {
            DvrRecordingService.stopRecording(this)
            updateBannerLabels()
            return
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingRecordAfterPermission = true
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_STORAGE_PERM)
            return
        }
        val snap = playerManager.getActiveStreamSnapshot()
        if (snap == null) {
            showToast("No active channel to record")
            return
        }
        showToast("Starting background DVR...")
        DvrRecordingService.startRecording(this, snap.channel, snap.candidate)
    }

    private fun launchRecordingFolderPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_PICK_DVR_FOLDER)
        } catch (_: Exception) {
            showToast("Folder picker not supported on this device")
        }
    }

    private fun showQuickScheduleDialog() {
        val ch = currentChannel ?: allChannels.firstOrNull()
        if (ch == null) {
            showToast("No channel available to schedule")
            return
        }
        showQuickScheduleDialogFor(ch)
    }

    private fun showQuickScheduleDialogFor(ch: Channel) {
        val nextProg = epgRepository.getNowNext(ch.name)?.next
        val options = ArrayList<String>()
        if (nextProg != null) {
            val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nextProg.startMs))
            options.add("Record Next: ${nextProg.title} ($timeStr)")
        }
        options.add("Record ${ch.name} for 30 min (Starts now)")
        options.add("Record ${ch.name} for 60 min (Starts now)")
        options.add("Record ${ch.name} in 15 min (30 min duration)")

        AlertDialog.Builder(this)
            .setTitle("Schedule DVR Recording")
            .setItems(options.toTypedArray()) { _, which ->
                var idx = which
                if (nextProg != null) {
                    if (idx == 0) {
                        val s = scheduleManager.scheduleProgram(ch, nextProg)
                        showToast("Scheduled: ${s.programTitle}")
                        if (recordingsOverlay.isVisible()) recordingsOverlay.refresh()
                        return@setItems
                    }
                    idx--
                }
                val s = when (idx) {
                    0 -> scheduleManager.scheduleQuickTimer(ch, delayMinutes = 0, durationMinutes = 30)
                    1 -> scheduleManager.scheduleQuickTimer(ch, delayMinutes = 0, durationMinutes = 60)
                    else -> scheduleManager.scheduleQuickTimer(ch, delayMinutes = 15, durationMinutes = 30)
                }
                showToast("Scheduled: ${s.programTitle} (${s.durationMinutes}m)")
                if (recordingsOverlay.isVisible()) recordingsOverlay.refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun saveActiveRecordingResumePosition() {
        val localUri = playerManager.getActiveLocalUri()
        if (!localUri.isNullOrBlank()) {
            settings.setRecordingResumePosition(localUri, playerManager.getCurrentPositionMs())
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_STORAGE_PERM && pendingRecordAfterPermission) {
            pendingRecordAfterPermission = false
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                toggleRecording()
            } else {
                showToast("Storage permission needed — please allow Files permission in App Settings")
                if (!shouldShowRequestPermissionRationale(Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                    try {
                        startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", packageName, null)
                            )
                        )
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private fun setupSearchInput() {
        btnVoiceSearch.setOnClickListener { launchVoiceSearch() }
        searchEditText.setOnEditorActionListener { _, _, _ ->
            val q = searchEditText.text?.toString()?.trim().orEmpty()
            hideSoftKeyboard()
            if (q.isNotEmpty()) {
                isSearchMode = false
                openChannelList(FilterMode.Search(q), "Search: $q", fromLang = false)
            }
            true
        }
        val searchWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!isSearchMode) return
                val query = s?.toString()?.trim().orEmpty()
                if (query.isEmpty()) {
                    searchPreviewResults = emptyList()
                    menuAdapter.submitList(emptyList())
                    return
                }
                val results = stateStore.filterWithCurrentSettings(repository, FilterMode.Search(query))
                searchPreviewResults = results
                val searchItems = results.take(40).map { ch ->
                    MenuItem("search_ch:${ch.normalizedName}", ch.name, iconForCategory(ch.category), "${ch.number}")
                }
                menuAdapter.submitList(searchItems)
            }
        }
        searchEditText.addTextChangedListener(searchWatcher)
        portraitSearchEditText.addTextChangedListener(searchWatcher)
        portraitSearchEditText.setOnEditorActionListener { _, _, _ ->
            val q = portraitSearchEditText.text?.toString()?.trim().orEmpty()
            hideSoftKeyboard()
            if (q.isNotEmpty()) {
                isSearchMode = false
                openChannelList(FilterMode.Search(q), "Search: $q", fromLang = false)
            }
            true
        }
    }

    private fun launchVoiceSearch() {
        if (!isSearchMode) {
            setUiState(UiState.TV_GUIDE)
            isSearchMode = true
            mainHandler.removeCallbacks(hideTvGuideRunnable)
            searchBarContainer.visibility = View.VISIBLE
            menuAdapter.submitList(emptyList())
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak channel name")
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_VOICE_SEARCH)
        } catch (_: ActivityNotFoundException) {
            showToast("Voice recognition is not available on this TV")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_DVR_FOLDER && resultCode == RESULT_OK) {
            val treeUri = data?.data
            if (treeUri != null) {
                try {
                    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    contentResolver.takePersistableUriPermission(treeUri, flags)
                } catch (_: Exception) {
                }
                settings.recordingTreeUri = treeUri.toString()
                settingsOverlay.refreshValuesIfVisible()
                showToast("External recording folder saved")
            }
            return
        }
        if (requestCode == REQ_VOICE_SEARCH && resultCode == RESULT_OK) {
            val matches = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim().orEmpty()
            if (spoken.isNotEmpty()) {
                isSearchMode = true
                leftMenuContainer.visibility = View.VISIBLE
                searchBarContainer.visibility = View.VISIBLE
                searchEditText.setText(spoken)
                searchEditText.setSelection(spoken.length)
                if (searchPreviewResults.isNotEmpty()) {
                    menuRecyclerView.post {
                        menuRecyclerView.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                    }
                }
            }
        }
    }

    private fun hideSoftKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchEditText.windowToken, 0)
        imm?.hideSoftInputFromWindow(portraitSearchEditText.windowToken, 0)
    }

    private fun loadCatalogsOnStartup() {
        bgExecutor.execute {
            epgRepository.loadCache()
            val cached = repository.loadCachedCatalogs()
            val hasCache = cached.isNotEmpty()
            mainHandler.post {
                if (hasCache) {
                    applyLoadedChannels(cached, autoTuneIfIdle = true)
                }
                val needsSchemaUpdate = settings.catalogSchemaVersion < 2
                val needsRefresh = needsSchemaUpdate || CatalogRepository.shouldRefresh(
                    nowMs = System.currentTimeMillis(),
                    lastSyncMs = settings.lastSyncMs,
                    interval = settings.refreshInterval,
                    hasCache = hasCache
                )
                if (needsRefresh && settings.manifestUrls.isNotEmpty()) {
                    triggerManifestRefresh(showFeedback = !hasCache)
                }
                val epgStale = (System.currentTimeMillis() - settings.epgLastSyncMs) >= 6L * 60L * 60L * 1000L
                if (settings.epgUrls.isNotEmpty() && (!epgRepository.hasData() || epgStale)) {
                    triggerEpgRefresh(showFeedback = false)
                }
            }
        }
    }

    private fun triggerEpgRefresh(showFeedback: Boolean) {
        val urls = settings.epgUrls
        if (urls.isEmpty()) {
            if (showFeedback) showToast("No EPG URLs configured in Settings")
            return
        }
        if (showFeedback) showToast("Syncing EPG guide...")
        bgExecutor.execute {
            val res = epgRepository.refreshFromUrls(urls)
            mainHandler.post {
                res.onSuccess { count ->
                    settings.epgLastSyncMs = System.currentTimeMillis()
                    channelAdapter.refreshEpgLabels()
                    updateBannerLabels()
                    settingsOverlay.refreshValuesIfVisible()
                    if (showFeedback) showToast("EPG synced ($count channels)")
                }.onFailure { err ->
                    if (showFeedback) showToast("EPG sync failed: ${err.message ?: "Error"}")
                }
            }
        }
    }

    private fun triggerManifestRefresh(showFeedback: Boolean) {
        if (showFeedback) showToast("Syncing channels...")
        val urls = settings.manifestUrls
        bgExecutor.execute {
            val res = repository.refreshFromManifests(urls)
            mainHandler.post {
                res.onSuccess { fresh ->
                    settings.lastSyncMs = System.currentTimeMillis()
                    settings.catalogSchemaVersion = 2
                    applyLoadedChannels(fresh, autoTuneIfIdle = currentChannel == null)
                    settingsOverlay.refreshValuesIfVisible()
                    if (showFeedback) showToast("Synced ${fresh.size} channels")
                }.onFailure { err ->
                    if (showFeedback) showToast("Sync failed: ${err.message ?: "Network error"}")
                }
            }
        }
    }

    private fun applyLoadedChannels(channels: List<Channel>, autoTuneIfIdle: Boolean) {
        stateStore.updateCatalog(channels, repository)
        refreshTvLauncherRowAsync()
        val deepLink = pendingDeepLinkChannel
        if (!deepLink.isNullOrBlank()) {
            val match = stateStore.findByNormalizedName(deepLink)
            if (match != null) {
                pendingDeepLinkChannel = null
                tuneChannel(match, preferredLangOverride())
                setUiState(UiState.BANNER)
            }
        }
        if (uiState == UiState.TV_GUIDE && !isSearchMode) {
            val hadFocus = menuRecyclerView.focusedChild != null
            renderTvGuideMenu()
            if (!hadFocus) {
                scrollMenuToTopAndFocusFirst()
            }
        }
        if (uiState == UiState.CHANNEL_LIST) {
            val hadFocus = channelRecyclerView.focusedChild != null
            channelAdapter.submit(activeZapList, currentChannel?.normalizedName, settings.favourites)
            if (hadFocus && !isPhonePortrait()) {
                val lm = channelRecyclerView.layoutManager as? LinearLayoutManager
                val focusIdx = (lm?.findFirstVisibleItemPosition() ?: 0).coerceAtLeast(0)
                channelRecyclerView.post {
                    if (uiState == UiState.CHANNEL_LIST && channelRecyclerView.focusedChild == null) {
                        channelRecyclerView.findViewHolderForAdapterPosition(focusIdx)?.itemView?.requestFocus()
                    }
                }
            }
        }
        val visibleChannels = ChannelZapNavigator.visiblePool(activeZapList, allChannels, settings.excludedLanguages)
        if (autoTuneIfIdle && settings.hasCompletedSetup && currentChannel == null && visibleChannels.isNotEmpty()) {
            val lastName = settings.lastChannelNormalizedName
            val initial = visibleChannels.firstOrNull { it.normalizedName == lastName } ?: visibleChannels.first()
            tuneChannel(initial, settings.preferredAudioLang.ifBlank { null })
        }
    }

    private fun renderTvGuideMenu() {
        isSearchMode = false
        menuBackIcon.visibility = View.GONE
        menuHeaderTitle.text = "TV Guide"
        menuSubtitle.visibility = View.GONE
        searchBarContainer.visibility = View.GONE
        portraitBackIcon.visibility = View.GONE
        portraitHeaderTitle.text = "TV Guide"
        portraitSearchContainer.visibility = View.GONE

        val categories = repository.buildCategories(
            channels = allChannels,
            excludedLanguages = settings.excludedLanguages,
            hiddenCategories = settings.hiddenCategories,
            categoryOrder = settings.categoryOrder
        )
        val rawKeys = ChannelZapNavigator.buildTvGuideIds(categories).toMutableList()
        val settingsIdx = rawKeys.indexOf("settings")
        val customGroupKeys = settings.customGroups.keys.map { "grp:$it" }
        if (settingsIdx >= 0) {
            rawKeys.addAll(settingsIdx, customGroupKeys)
            val newSettingsIdx = rawKeys.indexOf("settings")
            rawKeys.add(newSettingsIdx, "recordings")
            rawKeys.add(newSettingsIdx + 1, "multiview")
        } else {
            rawKeys.addAll(customGroupKeys)
            rawKeys.add("recordings")
            rawKeys.add("multiview")
        }
        val items = rawKeys.map { key ->
            when (key) {
                "recent" -> MenuItem(key, "Recently Viewed", R.drawable.ic_recent)
                "all" -> MenuItem(key, "All", R.drawable.ic_all)
                "search" -> MenuItem(key, "Search", R.drawable.ic_search)
                "fav" -> MenuItem(key, "My Favourites", R.drawable.ic_heart)
                "hd" -> MenuItem(key, "HD Channels", R.drawable.ic_hd)
                "recordings" -> MenuItem(key, "Recordings & DVR", R.drawable.ic_dvr)
                "multiview" -> MenuItem(key, "Multi-View (2x2)", R.drawable.ic_multiview)
                "settings" -> MenuItem(key, "Settings", R.drawable.ic_settings)
                else -> {
                    if (key.startsWith("grp:")) {
                        val gName = key.removePrefix("grp:")
                        MenuItem(key, gName, R.drawable.ic_group, "${settings.customGroups[gName]?.size ?: 0}")
                    } else {
                        val cat = key.removePrefix("cat:")
                        MenuItem(key, cat, iconForCategory(cat))
                    }
                }
            }
        }
        menuAdapter.submitList(items)
    }

    private fun renderLanguageMenu(category: String) {
        isSearchMode = false
        selectedCategory = category
        menuBackIcon.visibility = View.VISIBLE
        menuHeaderTitle.text = category
        menuSubtitle.visibility = View.VISIBLE
        searchBarContainer.visibility = View.GONE
        portraitBackIcon.visibility = View.VISIBLE
        portraitHeaderTitle.text = "$category · Language"
        portraitSearchContainer.visibility = View.GONE

        val langs = repository.buildLanguagesForCategory(allChannels, category, settings.excludedLanguages)
        val items = ArrayList<MenuItem>(langs.size + 1)
        items.add(MenuItem("lang:All", "All Languages", R.drawable.ic_all))
        for (lang in langs) {
            items.add(MenuItem("lang:$lang", lang, R.drawable.ic_category))
        }
        menuAdapter.submitList(items)
    }

    private fun scrollMenuToTopAndFocusFirst() {
        val lm = menuRecyclerView.layoutManager as? LinearLayoutManager
        lm?.scrollToPositionWithOffset(0, 0)
        menuRecyclerView.post {
            if (uiState == UiState.TV_GUIDE || uiState == UiState.LANGUAGE_PICKER) {
                menuRecyclerView.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
            }
        }
    }

    private fun onMenuItemSelected(item: MenuItem) {
        when {
            item.id == "recent" -> openChannelList(FilterMode.RecentlyViewed, "Recently Viewed", fromLang = false)
            item.id == "all" -> openChannelList(FilterMode.All, "All Channels", fromLang = false)
            item.id == "fav" -> openChannelList(FilterMode.Favourites, "My Favourites", fromLang = false)
            item.id == "hd" -> openChannelList(FilterMode.HdChannels, "HD Channels", fromLang = false)
            item.id == "search" -> {
                isSearchMode = true
                mainHandler.removeCallbacks(hideTvGuideRunnable)
                searchBarContainer.visibility = View.VISIBLE
                portraitSearchContainer.visibility = View.VISIBLE
                menuAdapter.submitList(emptyList())
                if (isPhonePortrait()) {
                    portraitSearchEditText.setText("")
                    portraitSearchEditText.requestFocus()
                } else {
                    searchEditText.setText("")
                    searchEditText.requestFocus()
                }
            }
            item.id.startsWith("search_ch:") -> {
                val norm = item.id.removePrefix("search_ch:")
                val ch = searchPreviewResults.firstOrNull { it.normalizedName == norm }
                    ?: allChannels.firstOrNull { it.normalizedName == norm }
                hideSoftKeyboard()
                if (ch != null) {
                    val q = if (isPhonePortrait()) {
                        portraitSearchEditText.text?.toString()?.trim().orEmpty()
                    } else {
                        searchEditText.text?.toString()?.trim().orEmpty()
                    }
                    if (q.isNotEmpty()) {
                        activeFilterMode = FilterMode.Search(q)
                        activeFilterLabel = "Search: $q"
                        activeZapList = searchPreviewResults
                    }
                    isSearchMode = false
                    tuneChannel(ch, preferredLangOverride())
                    if (!isPhonePortrait()) {
                        setUiState(UiState.BANNER)
                    }
                }
            }
            item.id == "recordings" -> setUiState(UiState.RECORDINGS)
            item.id == "multiview" -> openMultiView()
            item.id == "settings" -> {
                if (parentalControl.isSettingsLocked()) {
                    pinPromptOverlay.show("Settings Locked", "Enter 4-digit PIN to open Settings", onVerify = { pin ->
                        val ok = parentalControl.verifyPin(pin)
                        if (ok) setUiState(UiState.SETTINGS)
                        ok
                    })
                } else setUiState(UiState.SETTINGS)
            }
            item.id.startsWith("grp:") -> {
                val gName = item.id.removePrefix("grp:")
                openChannelList(FilterMode.CustomGroup(gName), gName, fromLang = false)
            }
            item.id.startsWith("cat:") -> {
                val category = item.id.removePrefix("cat:")
                val openCat = {
                    if (settings.noLanguageFilterMode) openChannelList(FilterMode.Category(category, language = null), category, fromLang = false)
                    else { selectedCategory = category; setUiState(UiState.LANGUAGE_PICKER) }
                }
                if (parentalControl.isCategoryLocked(category)) {
                    pinPromptOverlay.show("$category Locked", "Enter 4-digit PIN to unlock", onVerify = { pin ->
                        val ok = parentalControl.verifyPin(pin)
                        if (ok) openCat()
                        ok
                    })
                } else openCat()
            }
            item.id.startsWith("lang:") -> {
                val lang = item.id.removePrefix("lang:")
                val cat = selectedCategory ?: return
                val mode = FilterMode.Category(cat, if (lang == "All") null else lang)
                val label = if (lang == "All") cat else "$cat • $lang"
                openChannelList(mode, label, fromLang = true)
            }
        }
    }

    private fun openChannelList(mode: FilterMode, label: String, fromLang: Boolean) {
        val list = stateStore.filterWithCurrentSettings(repository, mode)
        if (list.isEmpty()) {
            showToast("No channels in $label")
            return
        }
        activeFilterMode = mode
        activeFilterLabel = label
        activeZapList = list
        cameFromLanguagePicker = fromLang
        channelListHeader.text = "$label · ${list.size}"
        portraitBackIcon.visibility = View.VISIBLE
        portraitHeaderTitle.text = "$label · ${list.size}"
        portraitSearchContainer.visibility = View.GONE
        channelAdapter.submit(list, currentChannel?.normalizedName, settings.favourites)
        setUiState(UiState.CHANNEL_LIST)
    }

    private fun onFiltersUpdated() {
        if (uiState == UiState.TV_GUIDE) renderTvGuideMenu()
        stateStore.recomputeActiveZapList(repository)
    }

    private fun tuneChannel(channel: Channel, preferredLanguage: String?) {
        if (parentalControl.isChannelLocked(channel)) {
            pinPromptOverlay.show("${channel.name} Locked", "Enter 4-digit PIN to watch", onVerify = { pin ->
                val ok = parentalControl.verifyPin(pin)
                if (ok) performTuneChannel(channel, preferredLanguage)
                ok
            })
            return
        }
        performTuneChannel(channel, preferredLanguage)
    }

    private fun performTuneChannel(channel: Channel, preferredLanguage: String?) {
        saveActiveRecordingResumePosition()
        currentChannel = channel
        sourceStatusLabel = ""
        settings.recordRecentlyViewed(channel.normalizedName)
        channelAdapter.updateState(channel.normalizedName, settings.favourites)
        updateBannerLabels()
        refreshTvLauncherRowAsync()
        val rememberedProvider = settings.getPreferredSource(channel.normalizedName)
        playerManager.playChannel(
            channel = channel,
            preferredProvider = rememberedProvider,
            preferredLanguageName = preferredLanguage,
            defaultMaxHeight = settings.defaultQualityHeight
        )
    }

    private fun jumpToChannelNumber(number: Int) {
        val match = ChannelZapNavigator.findByChannelNumber(allChannels, number)
        if (match == null) {
            showToast("Channel #$number not found")
            return
        }
        tuneChannel(match, preferredLangOverride())
        setUiState(UiState.BANNER)
    }

    private fun handleDigitInput(digit: Int) {
        if (digitBuffer.length >= 4) digitBuffer.setLength(0)
        digitBuffer.append(digit)
        digitOsd.text = "${digitBuffer}_"
        digitOsd.visibility = View.VISIBLE
        mainHandler.removeCallbacks(commitDigitsRunnable)
        mainHandler.postDelayed(commitDigitsRunnable, 2_000L)
    }

    private fun commitDirectDigits() {
        mainHandler.removeCallbacks(commitDigitsRunnable)
        val num = digitBuffer.toString().toIntOrNull()
        digitBuffer.setLength(0)
        digitOsd.visibility = View.GONE
        if (num != null) {
            jumpToChannelNumber(num)
        }
    }

    private fun preferredLangOverride(): String? {
        val explicit = settings.preferredAudioLang
        if (explicit.isNotBlank()) return explicit
        val mode = activeFilterMode
        return if (mode is FilterMode.Category) mode.language else null
    }

    private fun zapBy(delta: Int) {
        val pool = ChannelZapNavigator.visiblePool(activeZapList, allChannels, settings.excludedLanguages)
        val next = ChannelZapNavigator.step(pool, currentChannel, delta) ?: return
        tuneChannel(next, preferredLangOverride())
        if (uiState == UiState.FULLSCREEN || uiState == UiState.BANNER) {
            setUiState(UiState.BANNER)
        }
    }

    private fun updateBannerLabels() {
        val ch = currentChannel ?: return
        bannerChannelTitle.text = ChannelZapNavigator.formatBannerTitle(ch)
        thumbLoader.load(bannerThumb, ch.poster, 240, 135)
        val hdTag = if (ch.isHd) " · HD" else ""
        val qTag = " · ${playerManager.currentSelectedHeightLabel()}"
        val aTag = " · ${playerManager.currentSelectedAudioLabel()}"
        val ccTag = if (settings.subtitlesEnabled) " · ${playerManager.currentSelectedSubtitleLabel()}" else ""
        val tsState = playerManager.getTimeshiftState()
        val tsTag = if (tsState.liveOffsetMs > 8_000L) " · -${tsState.liveOffsetMs / 1000L}s" else ""
        val srcTag = if (sourceStatusLabel.isNotBlank()) " · $sourceStatusLabel" else ""
        bannerMetaLine.text = "${ch.category} · ${ch.languages.joinToString(", ")}$hdTag$qTag$aTag$ccTag$tsTag$srcTag"
        bannerMetaLine.visibility = View.VISIBLE

        val epg = epgRepository.getNowNext(ch.name)
        if (epg != null && (epg.now != null || epg.next != null)) {
            val parts = ArrayList<String>(2)
            epg.now?.let { parts.add("Now: ${it.title}") }
            epg.next?.let {
                val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it.startMs))
                parts.add("Next ($timeStr): ${it.title}")
            }
            bannerEpgLine.text = parts.joinToString("  ·  ")
            bannerEpgLine.visibility = View.VISIBLE
        } else {
            bannerEpgLine.visibility = View.GONE
        }

        val isFav = ch.normalizedName in settings.favourites
        btnBannerFav.setImageResource(if (isFav) R.drawable.ic_heart else R.drawable.ic_heart_outline)
        btnBannerFav.imageTintList = if (isFav) {
            ColorStateList.valueOf(Color.parseColor("#FF3B30"))
        } else {
            AccentStyler.pillTextColor(AccentStyler.parseColor(settings.accentColorHex))
        }

        val isRec = DvrRecordingService.isServiceRecording
        btnBannerRecord.setImageResource(if (isRec) R.drawable.ic_stop else R.drawable.ic_record)
        btnBannerRecord.imageTintList = null

        val isPaused = playerManager.isPaused()
        btnBannerPauseResume.setImageResource(if (isPaused) R.drawable.ic_play else R.drawable.ic_pause)
        btnBannerPauseResume.contentDescription = if (isPaused) "Resume" else "Pause"
    }

    private fun openQualityPicker() {
        trackPickerMode = TrackPickerMode.QUALITY
        qualityOptions = playerManager.getAvailableVideoQualities()
        trackPickerTitle.text = "Video Quality"
        trackPickerAdapter.submitList(qualityOptions.map { SimplePillItem("q:${it.maxHeight}", it.label) })
        setUiState(UiState.TRACK_PICKER)
    }

    private fun openAudioPicker() {
        trackPickerMode = TrackPickerMode.AUDIO
        audioOptions = playerManager.getAvailableAudioTracks()
        if (audioOptions.isEmpty()) {
            showToast("Only default audio available")
            return
        }
        trackPickerTitle.text = "Audio Language"
        trackPickerAdapter.submitList(
            audioOptions.mapIndexed { idx, opt -> SimplePillItem("a:$idx", opt.label, opt.languageCode.uppercase()) }
        )
        setUiState(UiState.TRACK_PICKER)
    }

    private fun openSubtitlePicker() {
        trackPickerMode = TrackPickerMode.SUBTITLES
        subtitleOptions = playerManager.getAvailableSubtitleTracks()
        if (subtitleOptions.size <= 1) {
            showToast("No subtitle tracks on this stream")
            return
        }
        trackPickerTitle.text = "Subtitles / Captions"
        trackPickerAdapter.submitList(
            subtitleOptions.mapIndexed { idx, opt ->
                SimplePillItem("s:$idx", opt.label, opt.languageCode.uppercase())
            }
        )
        setUiState(UiState.TRACK_PICKER)
    }

    private fun onTrackPickerSelected(item: SimplePillItem) {
        when (trackPickerMode) {
            TrackPickerMode.QUALITY -> if (item.id.startsWith("q:")) {
                val h = item.id.removePrefix("q:").toIntOrNull() ?: 0
                playerManager.selectVideoQuality(h)
            }
            TrackPickerMode.AUDIO -> if (item.id.startsWith("a:")) {
                val idx = item.id.removePrefix("a:").toIntOrNull() ?: 0
                audioOptions.getOrNull(idx)?.let { playerManager.selectAudioTrack(it) }
            }
            TrackPickerMode.SUBTITLES -> if (item.id.startsWith("s:")) {
                val idx = item.id.removePrefix("s:").toIntOrNull() ?: 0
                subtitleOptions.getOrNull(idx)?.let { opt ->
                    settings.subtitlesEnabled = !opt.isOff
                    playerManager.selectSubtitleTrack(opt)
                }
            }
        }
        updateBannerLabels()
        setUiState(UiState.BANNER)
    }

    private fun performTimeshiftSeek(deltaMs: Long) {
        if (settings.timeshiftPreset.backBufferMs <= 0) {
            showToast("Enable Timeshift Buffer in Settings first")
            return
        }
        val ok = playerManager.seekRelative(deltaMs)
        if (ok) {
            val sec = deltaMs / 1000L
            showToast(if (sec < 0) "Rewind ${-sec}s" else "Forward +${sec}s")
            updateBannerLabels()
        } else {
            showToast("Timeshift seeking not available on this stream")
        }
    }

    private fun openMultiView() {
        val pool = ChannelZapNavigator.visiblePool(activeZapList, allChannels, settings.excludedLanguages)
        if (pool.isEmpty()) {
            showToast("No channels available for Multi-View")
            return
        }
        playerManager.stopForBackground()
        setUiState(UiState.MULTI_VIEW)
        multiViewController.show(pool, currentChannel)
    }

    private fun toggleNextProgramReminder() {
        val ch = currentChannel ?: return
        val nextProg = epgRepository.getNowNext(ch.name)?.next
        if (nextProg == null) {
            showToast("No upcoming EPG program found (configure XMLTV EPG in Settings)")
            return
        }
        val added = reminderController.toggleReminder(ch, nextProg)
        val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nextProg.startMs))
        showToast(
            if (added) "Reminder set: ${nextProg.title} at $timeStr"
            else "Reminder removed: ${nextProg.title}"
        )
    }

    private fun showReminderAlert(reminder: ProgramReminder) {
        if (isFinishing) return
        AlertDialog.Builder(this)
            .setTitle("Program Starting Soon")
            .setMessage("${reminder.programTitle}\non ${reminder.channelName}")
            .setPositiveButton("Tune Now") { _, _ ->
                val ch = allChannels.firstOrNull { it.normalizedName == reminder.channelNormalizedName }
                if (ch != null) {
                    if (uiState == UiState.MULTI_VIEW) multiViewController.hide()
                    tuneChannel(ch, preferredLangOverride())
                    setUiState(UiState.BANNER)
                }
            }
            .setNegativeButton("Dismiss", null)
            .show()
    }

    private fun setUiState(next: UiState) {
        uiState = next
        mainHandler.removeCallbacks(hideBannerRunnable)
        mainHandler.removeCallbacks(hideTvGuideRunnable)

        refreshPortraitOrOverlayVisibility()
        if (next != UiState.BANNER) {
            bannerMetaLine.visibility = View.GONE
            bannerEpgLine.visibility = View.GONE
        }

        if (next == UiState.SETTINGS) settingsOverlay.show() else settingsOverlay.hide()
        if (next == UiState.DONATE) donateOverlay.show() else donateOverlay.hide()
        if (next == UiState.RECORDINGS) recordingsOverlay.show() else recordingsOverlay.hide()
        if (next == UiState.NUM_PAD) numberPadOverlay.show() else numberPadOverlay.hide()
        if (next != UiState.MULTI_VIEW && multiViewController.isVisible()) multiViewController.hide()
        if (next == UiState.QR_SETUP) qrSetupOverlay.show() else qrSetupOverlay.hide()
        if (next == UiState.SETUP) setupOverlay.show() else setupOverlay.hide()

        when (next) {
            UiState.TV_GUIDE -> {
                renderTvGuideMenu()
                if (isPhonePortrait()) {
                    portraitRecyclerView.adapter = menuAdapter
                    portraitRecyclerView.scrollToPosition(0)
                } else {
                    scrollMenuToTopAndFocusFirst()
                    resetTvGuideAutoHide()
                }
            }
            UiState.LANGUAGE_PICKER -> {
                selectedCategory?.let { renderLanguageMenu(it) }
                if (isPhonePortrait()) {
                    portraitRecyclerView.adapter = menuAdapter
                    portraitRecyclerView.scrollToPosition(0)
                } else {
                    scrollMenuToTopAndFocusFirst()
                }
            }
            UiState.CHANNEL_LIST -> {
                val idx = activeZapList.indexOfFirst { it.normalizedName == currentChannel?.normalizedName }
                    .coerceAtLeast(0)
                if (isPhonePortrait()) {
                    portraitRecyclerView.adapter = channelAdapter
                    (portraitRecyclerView.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(idx, 20)
                } else {
                    val lm = channelRecyclerView.layoutManager as? LinearLayoutManager
                    lm?.scrollToPositionWithOffset(idx, 40)
                    channelRecyclerView.post {
                        if (uiState != UiState.CHANNEL_LIST) return@post
                        val vh = channelRecyclerView.findViewHolderForAdapterPosition(idx)
                            ?: lm?.findFirstVisibleItemPosition()?.takeIf { it >= 0 }
                                ?.let { channelRecyclerView.findViewHolderForAdapterPosition(it) }
                        vh?.itemView?.requestFocus()
                    }
                }
            }
            UiState.BANNER -> {
                updateBannerLabels()
                resetBannerAutoHide()
                bannerContainer.post {
                    if (uiState != UiState.BANNER) return@post
                    val target = findViewById<View>(lastBannerFocusedViewId)
                        ?.takeIf { it.visibility == View.VISIBLE && it.isFocusable }
                        ?: btnBannerPauseResume
                    if (!target.hasFocus()) target.requestFocus()
                }
            }
            UiState.TRACK_PICKER -> {
                trackPickerRecyclerView.post {
                    trackPickerRecyclerView.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                }
            }
            UiState.FULLSCREEN, UiState.SETTINGS, UiState.DONATE, UiState.RECORDINGS, UiState.NUM_PAD, UiState.MULTI_VIEW, UiState.QR_SETUP, UiState.SETUP -> Unit
        }
        updateVideoSurfaceAndBlur()
    }

    private fun refreshPortraitOrOverlayVisibility() {
        val portrait = isPhonePortrait()
        val isModal = uiState == UiState.SETTINGS || uiState == UiState.DONATE ||
            uiState == UiState.RECORDINGS || uiState == UiState.SETUP ||
            uiState == UiState.NUM_PAD || uiState == UiState.MULTI_VIEW ||
            uiState == UiState.QR_SETUP

        if (portrait) {
            leftMenuContainer.visibility = View.GONE
            channelListContainer.visibility = View.GONE
            bannerContainer.visibility = View.GONE
            trackPickerContainer.visibility = View.GONE
            portraitBrowserContainer.visibility = if (isModal) View.GONE else View.VISIBLE
            btnPortraitFullscreen.visibility = if (isModal) View.GONE else View.VISIBLE
            if (uiState == UiState.FULLSCREEN || uiState == UiState.BANNER) {
                portraitRecyclerView.adapter = menuAdapter
                renderTvGuideMenu()
            }
        } else {
            portraitBrowserContainer.visibility = View.GONE
            btnPortraitFullscreen.visibility = View.GONE
            leftMenuContainer.visibility =
                if (uiState == UiState.TV_GUIDE || uiState == UiState.LANGUAGE_PICKER) View.VISIBLE else View.GONE
            channelListContainer.visibility =
                if (uiState == UiState.CHANNEL_LIST) View.VISIBLE else View.GONE
            bannerContainer.visibility =
                if (uiState == UiState.BANNER) View.VISIBLE else View.GONE
            trackPickerContainer.visibility =
                if (uiState == UiState.TRACK_PICKER) View.VISIBLE else View.GONE
        }
    }

    private fun updateVideoSurfaceAndBlur() {
        val blurRadius = if (SettingsOverlay.isBlurSupported(this)) settings.overlayBlurRadius else 0
        val useBlur = blurRadius > 0 && !isPhonePortrait() && !isInPipMode
        val targetSurfaceVis = if (useBlur) View.GONE else View.VISIBLE
        val targetTextureVis = if (useBlur) View.VISIBLE else View.GONE
        if (playerSurface.visibility != targetSurfaceVis) {
            playerSurface.visibility = targetSurfaceVis
        }
        if (playerTexture.visibility != targetTextureVis) {
            playerTexture.visibility = targetTextureVis
        }
        playerManager.setUseTextureView(useBlur)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (useBlur && uiState != UiState.FULLSCREEN) {
                val r = blurRadius.toFloat()
                playerTexture.setRenderEffect(
                    RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP)
                )
            } else {
                playerTexture.setRenderEffect(null)
            }
        }
    }

    private fun resetBannerAutoHide() {
        mainHandler.removeCallbacks(hideBannerRunnable)
        val timeoutSec = settings.bannerTimeoutSeconds
        if (uiState == UiState.BANNER && timeoutSec > 0) {
            mainHandler.postDelayed(hideBannerRunnable, timeoutSec * 1000L)
        }
    }

    private fun resetTvGuideAutoHide() {
        mainHandler.removeCallbacks(hideTvGuideRunnable)
        if (uiState == UiState.TV_GUIDE && !isSearchMode) {
            mainHandler.postDelayed(hideTvGuideRunnable, TV_GUIDE_TIMEOUT_MS)
        }
    }

    private fun showToast(msg: String) {
        mainHandler.removeCallbacks(hideToastRunnable)
        toastBadge.text = msg
        toastBadge.visibility = View.VISIBLE
        mainHandler.postDelayed(hideToastRunnable, 2_800L)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (uiState == UiState.BANNER) resetBannerAutoHide()
            else if (uiState == UiState.TV_GUIDE && !isSearchMode) resetTvGuideAutoHide()

            if (!isPhonePortrait() && (event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN)) {
                if (uiState == UiState.CHANNEL_LIST && channelRecyclerView.focusedChild == null) {
                    val lm = channelRecyclerView.layoutManager as? LinearLayoutManager
                    val first = (lm?.findFirstVisibleItemPosition() ?: 0).coerceAtLeast(0)
                    channelRecyclerView.findViewHolderForAdapterPosition(first)?.itemView?.requestFocus()
                    return true
                }
                if ((uiState == UiState.TV_GUIDE || uiState == UiState.LANGUAGE_PICKER) &&
                    !isSearchMode && menuRecyclerView.focusedChild == null
                ) {
                    val lm = menuRecyclerView.layoutManager as? LinearLayoutManager
                    val first = (lm?.findFirstVisibleItemPosition() ?: 0).coerceAtLeast(0)
                    menuRecyclerView.findViewHolderForAdapterPosition(first)?.itemView?.requestFocus()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyEventController.handleKeyDown(keyCode)) return true
        return super.onKeyDown(keyCode, event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (pinPromptOverlay.isVisible()) {
            pinPromptOverlay.handleBack()
            return
        }
        if (digitBuffer.isNotEmpty()) {
            digitBuffer.setLength(0)
            mainHandler.removeCallbacks(commitDigitsRunnable)
            digitOsd.visibility = View.GONE
            return
        }
        when (uiState) {
            UiState.SETUP -> setupOverlay.handleBack()
            UiState.DONATE -> donateOverlay.handleBack()
            UiState.RECORDINGS -> recordingsOverlay.handleBack()
            UiState.NUM_PAD -> numberPadOverlay.handleBack()
            UiState.MULTI_VIEW -> multiViewController.handleBack()
            UiState.QR_SETUP -> qrSetupOverlay.handleBack()
            UiState.SETTINGS -> {
                if (!settingsOverlay.handleBack()) setUiState(UiState.TV_GUIDE)
            }
            UiState.TRACK_PICKER -> setUiState(UiState.BANNER)
            UiState.BANNER -> setUiState(UiState.FULLSCREEN)
            UiState.CHANNEL_LIST -> {
                if (cameFromLanguagePicker && selectedCategory != null) {
                    setUiState(UiState.LANGUAGE_PICKER)
                } else {
                    setUiState(UiState.TV_GUIDE)
                }
            }
            UiState.LANGUAGE_PICKER -> setUiState(UiState.TV_GUIDE)
            UiState.TV_GUIDE -> {
                if (isSearchMode) {
                    hideSoftKeyboard()
                    renderTvGuideMenu()
                    if (!isPhonePortrait()) scrollMenuToTopAndFocusFirst()
                    return
                }
                if (isPhonePortrait()) {
                    val now = System.currentTimeMillis()
                    if (now - lastBackPressMs <= 2_500L) {
                        finish()
                    } else {
                        lastBackPressMs = now
                        showToast("Press Back again to exit")
                    }
                    return
                }
                lastBackPressMs = System.currentTimeMillis()
                exitBackCount = 1
                setUiState(UiState.FULLSCREEN)
            }
            UiState.FULLSCREEN -> {
                if (!isTvDevice && !isPhonePortrait()) {
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    setUiState(UiState.TV_GUIDE)
                    return
                }
                val now = System.currentTimeMillis()
                if (now - lastBackPressMs <= 2_500L && exitBackCount >= 1) {
                    finish()
                } else {
                    lastBackPressMs = now
                    exitBackCount = 0
                    setUiState(UiState.TV_GUIDE)
                }
            }
        }
    }

    // TvPlayerManager.Listener
    override fun onPlaybackStateChanged(isBuffering: Boolean, isPlaying: Boolean) {
        bufferingSpinner.visibility = if (isBuffering) View.VISIBLE else View.GONE
    }

    override fun onVideoSizeChanged(width: Int, height: Int, pixelWidthHeightRatio: Float) {
        videoWidth = width
        videoHeight = height
        videoPixelRatio = pixelWidthHeightRatio
        applyAspectRatio()
    }

    private fun applyAspectRatio() {
        val portrait = isPhonePortrait()
        val cw = rootContainer.width
        val ch = if (portrait) portraitVideoHeightPx() else rootContainer.height
        if (cw <= 0 || ch <= 0) return

        val containerRatio = cw.toFloat() / ch.toFloat()
        val videoRatio = if (videoWidth > 0 && videoHeight > 0) {
            (videoWidth.toFloat() * videoPixelRatio) / videoHeight.toFloat()
        } else {
            containerRatio
        }

        val (targetW, targetH) = when {
            portrait -> fitBox(cw, ch, videoRatio)
            settings.aspectMode == AspectMode.FILL -> {
                if (containerRatio > videoRatio) cw to (cw / videoRatio).roundToInt()
                else (ch * videoRatio).roundToInt() to ch
            }
            settings.aspectMode == AspectMode.FIT -> fitBox(cw, ch, videoRatio)
            settings.aspectMode == AspectMode.RATIO_16_9 -> fitBox(cw, ch, 16f / 9f)
            settings.aspectMode == AspectMode.RATIO_4_3 -> fitBox(cw, ch, 4f / 3f)
            else -> fitBox(cw, ch, videoRatio)
        }

        val targetGravity = if (portrait) (Gravity.TOP or Gravity.CENTER_HORIZONTAL) else Gravity.CENTER
        val lpSurface = playerSurface.layoutParams as? FrameLayout.LayoutParams
        if (lpSurface != null && (lpSurface.width != targetW || lpSurface.height != targetH || lpSurface.gravity != targetGravity)) {
            lpSurface.width = targetW
            lpSurface.height = targetH
            lpSurface.gravity = targetGravity
            playerSurface.layoutParams = lpSurface
        }
        val lpTexture = playerTexture.layoutParams as? FrameLayout.LayoutParams
        if (lpTexture != null && (lpTexture.width != targetW || lpTexture.height != targetH || lpTexture.gravity != targetGravity)) {
            lpTexture.width = targetW
            lpTexture.height = targetH
            lpTexture.gravity = targetGravity
            playerTexture.layoutParams = lpTexture
        }
    }

    private fun fitBox(cw: Int, ch: Int, ratio: Float): Pair<Int, Int> {
        val containerRatio = cw.toFloat() / ch.toFloat()
        return if (containerRatio > ratio) {
            (ch * ratio).roundToInt() to ch
        } else {
            cw to (cw / ratio).roundToInt()
        }
    }

    override fun onTracksUpdated() {
        if (uiState == UiState.BANNER) updateBannerLabels()
    }

    override fun onSourceInfoChanged(label: String) {
        sourceStatusLabel = label
        if (uiState == UiState.BANNER) updateBannerLabels()
    }

    override fun onSourceSucceeded(channelNormalizedName: String, provider: String) {
        settings.setPreferredSource(channelNormalizedName, provider)
    }

    override fun onChannelFailed(message: String) {
        showToast(message)
    }

    override fun onSubtitleTextChanged(text: String) {
        if (text.isBlank() || isInPipMode || uiState == UiState.MULTI_VIEW) {
            subtitleOverlay.visibility = View.GONE
        } else {
            subtitleOverlay.text = text
            subtitleOverlay.visibility = View.VISIBLE
        }
    }

    override fun onReconnectStatus(message: String) {
        showToast(message)
    }

    // StreamRecorder.Listener
    override fun onRecordingStarted(channelName: String) {
        recIndicator.text = "REC 00:00"
        recIndicator.visibility = View.VISIBLE
        updateBannerLabels()
        showToast("Recording $channelName")
    }

    override fun onRecordingProgress(elapsedSeconds: Int, totalBytes: Long) {
        val m = elapsedSeconds / 60
        val s = elapsedSeconds % 60
        recIndicator.text = String.format(Locale.US, "REC %02d:%02d", m, s)
    }

    override fun onRecordingStopped(savedLocation: String) {
        recIndicator.visibility = View.GONE
        updateBannerLabels()
        showToast("Saved: $savedLocation")
    }

    override fun onRecordingError(message: String) {
        recIndicator.visibility = View.GONE
        updateBannerLabels()
        showToast(message)
    }

    // SettingsOverlay.Host
    override fun getAllDiscoveredLanguages(): List<String> =
        allChannels.flatMap { it.languages }.distinct().sorted()

    override fun getAllDiscoveredCategories(): List<String> =
        repository.buildCategories(allChannels, settings.excludedLanguages)

    override fun getChannelCountSummary(): String =
        "Loaded ${allChannels.size} channels"

    override fun getSleepTimerLabel(): String =
        SleepTimerController.formatLabel(sleepTimerController.remainingMinutes())

    override fun getEpgSummary(): String =
        if (epgRepository.hasData()) "${epgRepository.channelCount()} channels indexed"
        else if (settings.epgUrls.isNotEmpty()) "Configured (${settings.epgUrls.size} URL)"
        else "Not configured"

    override fun isParentalPinSet(): Boolean = parentalControl.isPinConfigured()
    override fun hasRemoteRulesOverride(): Boolean = rulesManager.hasRemoteOverride()

    private fun promptSetNewPin(onComplete: () -> Unit) {
        pinPromptOverlay.show("Set New 4-Digit PIN", "Choose a 4-digit parental control PIN", onVerify = { firstPin ->
            pinPromptOverlay.show("Confirm 4-Digit PIN", "Re-enter the same 4 digits", onVerify = { secondPin ->
                if (firstPin == secondPin && parentalControl.setPin(firstPin)) {
                    showToast("Parental PIN saved")
                    settingsOverlay.refreshValuesIfVisible()
                    onComplete()
                    true
                } else false
            })
            true
        })
    }

    private fun backupFileLocation(): File = File(getExternalFilesDir(null) ?: filesDir, "cnctv_backup.json")

    private fun exportSettingsBackup() {
        try {
            val out = backupFileLocation()
            out.writeText(BackupManager.exportToJson(settings), Charsets.UTF_8)
            showToast("Backup exported: ${out.absolutePath}")
        } catch (e: Exception) { showToast("Export failed: ${e.message ?: "error"}") }
    }

    private fun importSettingsBackup() {
        val file = backupFileLocation()
        if (!file.exists()) { showToast("No backup found at ${file.absolutePath}"); return }
        try {
            BackupManager.importFromJson(file.readText(Charsets.UTF_8), settings).onSuccess { count ->
                applyAccentTheme(AccentStyler.parseColor(settings.accentColorHex))
                applyBackgroundOpacity(settings.bgOpacityPercent)
                stateStore.reapplyCustomNumbers(repository)
                onFiltersUpdated()
                settingsOverlay.refreshValuesIfVisible()
                showToast("Restored $count settings from backup")
                if (settings.manifestUrls.isNotEmpty()) triggerManifestRefresh(showFeedback = false)
            }.onFailure { err -> showToast("Import failed: ${err.message ?: "invalid JSON"}") }
        } catch (e: Exception) { showToast("Import error: ${e.message ?: "error"}") }
    }

    private fun applyQrPayload(payload: QrConfigPayload) {
        if (payload.backupJson.isNotBlank()) {
            BackupManager.importFromJson(payload.backupJson, settings).onSuccess { count ->
                applyAccentTheme(AccentStyler.parseColor(settings.accentColorHex))
                applyBackgroundOpacity(settings.bgOpacityPercent)
                stateStore.reapplyCustomNumbers(repository)
                onFiltersUpdated()
                showToast("Restored $count settings via QR")
                qrSetupOverlay.hide()
                setUiState(qrReturnState)
                if (settings.manifestUrls.isNotEmpty()) triggerManifestRefresh(showFeedback = true)
            }.onFailure { showToast("Invalid backup JSON sent via QR") }
            return
        }
        var updated = false
        if (payload.manifestUrls.isNotEmpty()) { settings.manifestUrls = payload.manifestUrls; updated = true }
        if (payload.epgUrls.isNotEmpty()) { settings.epgUrls = payload.epgUrls; updated = true }
        if (updated) {
            qrSetupOverlay.hide()
            setUiState(qrReturnState)
            settingsOverlay.refreshValuesIfVisible()
            showToast("Configuration received from phone!")
            if (payload.manifestUrls.isNotEmpty() && qrReturnState != UiState.SETUP) triggerManifestRefresh(showFeedback = true)
            if (payload.epgUrls.isNotEmpty()) triggerEpgRefresh(showFeedback = false)
        } else showToast("No URLs or backup JSON provided")
    }

    private fun updateRemoteClassificationRules() {
        val url = settings.remoteRulesUrl
        if (url.isBlank()) { showToast("Configure a remote channel_rules.json URL first"); return }
        showToast("Downloading remote rules...")
        bgExecutor.execute {
            val res = rulesManager.updateFromRemote(url)
            mainHandler.post {
                res.onSuccess { count ->
                    repository = CatalogRepository(File(filesDir, "catalog_cache.json"), LanguageClassifier(rulesManager.loadActiveRulesJson()))
                    settingsOverlay.refreshValuesIfVisible()
                    showToast("Updated $count channel rules — re-syncing...")
                    if (settings.manifestUrls.isNotEmpty()) triggerManifestRefresh(showFeedback = false)
                }.onFailure { err -> showToast("Rules update failed: ${err.message ?: "error"}") }
            }
        }
    }

    private fun runSingleChannelHealthCheck(channel: Channel) {
        showToast("Checking ${channel.name}...")
        bgExecutor.execute {
            val res = healthChecker.checkSingleChannel(channel)
            mainHandler.post {
                val dead = settings.deadChannels.toMutableSet()
                if (res.status == StreamHealthStatus.DEAD) dead.add(channel.normalizedName) else dead.remove(channel.normalizedName)
                settings.deadChannels = dead
                showToast(if (res.status == StreamHealthStatus.HEALTHY) "${channel.name}: Healthy (${res.latencyMs}ms)" else "${channel.name}: Stream appears offline/dead")
            }
        }
    }

    private fun runBatchHealthCheck() {
        val sample = activeZapList.ifEmpty { allChannels }.take(40)
        if (sample.isEmpty()) { showToast("No channels loaded to check"); return }
        showToast("Checking ${sample.size} channels...")
        bgExecutor.execute {
            val results = healthChecker.checkBatch(sample)
            val deadSet = settings.deadChannels.toMutableSet()
            var healthyCount = 0; var deadCount = 0
            for (r in results) {
                if (r.status == StreamHealthStatus.HEALTHY) { healthyCount++; deadSet.remove(r.channelNormalizedName) }
                else { deadCount++; deadSet.add(r.channelNormalizedName) }
            }
            settings.deadChannels = deadSet
            mainHandler.post {
                onFiltersUpdated()
                settingsOverlay.refreshValuesIfVisible()
                showToast("Health check done: $healthyCount OK, $deadCount dead")
            }
        }
    }

    private fun deduplicateCatalogStreams() {
        val (cleaned, removed) = StreamHealthChecker.deduplicateChannelStreams(allChannels)
        stateStore.updateCatalog(cleaned, repository)
        showToast(if (removed > 0) "Removed $removed duplicate stream URLs" else "No duplicate stream URLs found")
    }

    private fun refreshTvLauncherRowAsync() {
        if (!isTvDevice || !settings.tvLauncherRowEnabled || allChannels.isEmpty()) return
        val snapshot = allChannels.toList()
        bgExecutor.execute { tvLauncherPublisher.publishHomeChannelRow(snapshot) }
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        bgExecutor.shutdownNow()
        saveActiveRecordingResumePosition()
        sleepTimerController.release()
        reminderController.stop()
        scheduleManager.stop()
        DvrRecordingService.attachListener(null)
        healthChecker.cancel()
        qrSetupOverlay.release()
        multiViewController.releaseAllPlayers()
        donateOverlay.release()
        playerManager.release()
        thumbLoader.shutdown()
    }

    private fun iconForCategory(category: String): Int = when (category.lowercase()) {
        "news" -> R.drawable.ic_news
        "sports" -> R.drawable.ic_sports
        "movies" -> R.drawable.ic_movies
        "music" -> R.drawable.ic_music
        "entertainment" -> R.drawable.ic_entertainment
        "kids" -> R.drawable.ic_kids
        "infotainment" -> R.drawable.ic_infotainment
        "lifestyle" -> R.drawable.ic_lifestyle
        "devotional" -> R.drawable.ic_devotional
        "educational" -> R.drawable.ic_educational
        "business" -> R.drawable.ic_business
        "comedy" -> R.drawable.ic_comedy
        "shopping" -> R.drawable.ic_shopping
        "others" -> R.drawable.ic_others
        else -> R.drawable.ic_category
    }

    companion object {
        private const val REQ_VOICE_SEARCH = 2001
        private const val REQ_STORAGE_PERM = 2002
        private const val REQ_PICK_DVR_FOLDER = 2003
        private const val TV_GUIDE_TIMEOUT_MS = 10_000L
    }
}
