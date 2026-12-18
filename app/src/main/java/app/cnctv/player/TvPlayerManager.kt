package app.cnctv.player

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.SurfaceView
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.DrmSessionManager
import androidx.media3.exoplayer.drm.ExoMediaDrm
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.HttpMediaDrmCallback
import androidx.media3.exoplayer.drm.MediaDrmCallback
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import app.cnctv.data.model.BufferPreset
import app.cnctv.data.model.Channel
import app.cnctv.data.model.SubtitleTrackOption
import app.cnctv.data.model.TimeshiftPreset
import app.cnctv.data.model.TimeshiftState
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max

data class VideoQualityOption(val maxHeight: Int, val label: String)
data class AudioTrackOption(val groupIndex: Int, val trackIndex: Int, val label: String, val languageCode: String)
data class ActiveStreamSnapshot(val channel: Channel, val candidate: PlaybackCandidate?)

@OptIn(UnstableApi::class)
class TvPlayerManager(
    private val context: Context,
    private val surfaceView: SurfaceView,
    private val textureView: TextureView? = null,
    private val listener: Listener,
    initialBufferPreset: BufferPreset = BufferPreset.BALANCED,
    initialLiveDelaySeconds: Int = 0,
    initialUseTextureView: Boolean = false,
    initialTimeshiftPreset: TimeshiftPreset = TimeshiftPreset.FIVE_MIN,
    initialAutoReconnect: Boolean = true,
    initialSubtitlesEnabled: Boolean = false,
    initialPreferredSubtitleLang: String? = null
) {

    interface Listener {
        fun onPlaybackStateChanged(isBuffering: Boolean, isPlaying: Boolean)
        fun onVideoSizeChanged(width: Int, height: Int, pixelWidthHeightRatio: Float)
        fun onTracksUpdated()
        fun onSourceInfoChanged(label: String)
        fun onSourceSucceeded(channelNormalizedName: String, provider: String)
        fun onChannelFailed(message: String)
        fun onSubtitleTextChanged(text: String) {}
        fun onReconnectStatus(message: String) {}
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newCachedThreadPool()
    private val session = PlaybackSession()
    private val activeHttpConn = AtomicReference<HttpURLConnection?>(null)
    private var currentFallbackFuture: Future<*>? = null

    private var bufferPreset: BufferPreset = initialBufferPreset
    private var liveDelaySeconds: Int = initialLiveDelaySeconds
    private var timeshiftPreset: TimeshiftPreset = initialTimeshiftPreset
    private var autoReconnectEnabled: Boolean = initialAutoReconnect
    private var subtitlesEnabled: Boolean = initialSubtitlesEnabled
    private var preferredSubtitleCode: String? = mapLanguageToIso(initialPreferredSubtitleLang)
    private var useTextureView: Boolean = initialUseTextureView && textureView != null

    private var activeChannel: Channel? = null
    private var activeLocalUri: String? = null
    private var activePreferredProvider: String? = null
    private var activePreferredLangName: String? = null
    private var activeCandidate: PlaybackCandidate? = null
    private var candidates: MutableList<PlaybackCandidate> = mutableListOf()
    private var candidateIndex = -1
    private var preferredLangCode: String? = null
    private var activeMaxHeight: Int = 0
    private var activeExactHeight: Int = 0
    private var isStoppedForBackground = false
    private var isUserPaused = false
    private var lastResumeUptimeMs: Long = 0L
    private var lastGen: Long = 0L

    private var reconnectAttempt: Int = 0
    private var pendingReconnectRunnable: Runnable? = null

    private val stallWatchdogRunnable = Runnable {
        val gen = currentActiveGeneration()
        if (gen >= 0 && !isStoppedForBackground && !isUserPaused &&
            player.playbackState == Player.STATE_BUFFERING
        ) {
            handleStreamFailureOrStall(gen, isStall = true)
        }
    }

    // Must be initialized BEFORE buildPlayer() runs
    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            val buffering = playbackState == Player.STATE_BUFFERING
            val playing = playbackState == Player.STATE_READY && player.playWhenReady
            listener.onPlaybackStateChanged(buffering, playing)

            mainHandler.removeCallbacks(stallWatchdogRunnable)
            if (buffering && autoReconnectEnabled && !isUserPaused && !isStoppedForBackground) {
                mainHandler.postDelayed(stallWatchdogRunnable, STALL_TIMEOUT_MS)
            }

            if (playbackState == Player.STATE_READY) {
                reconnectAttempt = 0
                cancelPendingReconnect()
                val ch = activeChannel
                val cand = activeCandidate
                if (ch != null && cand != null) {
                    listener.onSourceSucceeded(ch.normalizedName, cand.provider)
                }
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                listener.onVideoSizeChanged(
                    videoSize.width,
                    videoSize.height,
                    videoSize.pixelWidthHeightRatio
                )
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (activeExactHeight > 0) {
                val selectedMatches = tracks.groups.any { g ->
                    g.type == C.TRACK_TYPE_VIDEO && g.isSelected &&
                        (0 until g.length).any { i -> g.isTrackSelected(i) && g.getTrackFormat(i).height == activeExactHeight }
                }
                val hasTarget = tracks.groups.any { g ->
                    g.type == C.TRACK_TYPE_VIDEO &&
                        (0 until g.length).any { i -> g.getTrackFormat(i).height == activeExactHeight }
                }
                if (hasTarget && !selectedMatches) {
                    applyTrackConstraints(clearAudioOverride = false, clearVideoOverride = false)
                }
            }
            listener.onTracksUpdated()
        }

        override fun onCues(cueGroup: CueGroup) {
            if (!subtitlesEnabled) {
                listener.onSubtitleTextChanged("")
                return
            }
            val text = cueGroup.cues
                .mapNotNull { it.text?.toString()?.trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
            listener.onSubtitleTextChanged(text)
        }

        override fun onPlayerError(error: PlaybackException) {
            mainHandler.removeCallbacks(stallWatchdogRunnable)
            val recentlyResumed = lastResumeUptimeMs > 0L &&
                (SystemClock.uptimeMillis() - lastResumeUptimeMs) in 1L..8_000L
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW ||
                (recentlyResumed && player.isCurrentMediaItemLive)
            ) {
                lastResumeUptimeMs = 0L
                isUserPaused = false
                player.seekToDefaultPosition()
                player.prepare()
                player.playWhenReady = true
                return
            }
            val gen = currentActiveGeneration()
            if (gen >= 0) {
                mainHandler.post { handleStreamFailureOrStall(gen, isStall = false) }
            }
        }
    }

    private var player: ExoPlayer = buildPlayer()

    private fun buildPlayer(): ExoPlayer {
        val delayMs = liveDelaySeconds * 1000
        val minBuf = max(bufferPreset.minBufferMs, delayMs + 4_000)
        val maxBuf = max(bufferPreset.maxBufferMs, minBuf + 12_000)
        val backBufMs = timeshiftPreset.backBufferMs.coerceAtLeast(0)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(minBuf, maxBuf, bufferPreset.playbackBufferMs, bufferPreset.rebufferMs)
            .setBackBuffer(backBufMs, backBufMs > 0)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        return ExoPlayer.Builder(context.applicationContext)
            .setLoadControl(loadControl)
            .build()
            .apply {
                if (useTextureView && textureView != null) {
                    setVideoTextureView(textureView)
                } else {
                    surfaceView.setSecure(false)
                    setVideoSurfaceView(surfaceView)
                }
                playWhenReady = true
                addListener(playerListener)
            }
    }

    fun setUseTextureView(enable: Boolean) {
        val targetUseTexture = enable && textureView != null
        if (useTextureView == targetUseTexture) return
        useTextureView = targetUseTexture
        if (useTextureView && textureView != null) {
            player.clearVideoSurfaceView(surfaceView)
            player.setVideoTextureView(textureView)
        } else {
            textureView?.let { player.clearVideoTextureView(it) }
            surfaceView.setSecure(false)
            player.setVideoSurfaceView(surfaceView)
        }
    }

    private fun currentActiveGeneration(): Long =
        if (session.isActiveGeneration(lastGen)) lastGen else -1L

    fun playChannel(
        channel: Channel,
        preferredProvider: String?,
        preferredLanguageName: String?,
        defaultMaxHeight: Int
    ) {
        cancelInFlightFallback()
        cancelPendingReconnect()
        mainHandler.removeCallbacks(stallWatchdogRunnable)
        player.stop()
        player.clearMediaItems()
        listener.onSubtitleTextChanged("")

        isStoppedForBackground = false
        isUserPaused = false
        lastResumeUptimeMs = 0L
        reconnectAttempt = 0
        val gen = session.startNewTune(channel, preferredProvider)
        lastGen = gen
        activeLocalUri = null
        activeChannel = channel
        activePreferredProvider = preferredProvider
        activePreferredLangName = preferredLanguageName
        activeCandidate = null
        preferredLangCode = mapLanguageToIso(preferredLanguageName)
        activeMaxHeight = defaultMaxHeight
        activeExactHeight = 0

        candidates = StreamResolver.buildDirectCandidates(channel, preferredProvider).toMutableList()
        candidateIndex = -1
        applyTrackConstraints(clearAudioOverride = true, clearVideoOverride = true, clearTextOverride = true)

        if (candidates.isEmpty()) {
            tryBridgeFallbackAsync(gen)
        } else {
            tryNextCandidateOrFallback(gen)
        }
    }


    fun playLocalFile(uriString: String, displayTitle: String, resumePositionMs: Long = 0L) {
        cancelInFlightFallback()
        cancelPendingReconnect()
        mainHandler.removeCallbacks(stallWatchdogRunnable)
        session.invalidate()
        player.stop()
        player.clearMediaItems()
        listener.onSubtitleTextChanged("")

        isStoppedForBackground = false
        isUserPaused = false
        activeChannel = null
        activeCandidate = null
        activeLocalUri = uriString
        listener.onSourceInfoChanged("DVR · $displayTitle")

        val uri = if (uriString.startsWith("/")) Uri.fromFile(java.io.File(uriString)) else Uri.parse(uriString)
        val mediaItem = MediaItem.fromUri(uri)
        player.setMediaItem(mediaItem)
        player.prepare()
        if (resumePositionMs > 0L) {
            player.seekTo(resumePositionMs)
        }
        player.playWhenReady = true
    }

    fun isPlayingLocalFile(): Boolean = !activeLocalUri.isNullOrBlank()

    fun getActiveLocalUri(): String? = activeLocalUri

    fun getCurrentPositionMs(): Long = player.currentPosition.coerceAtLeast(0L)

    fun getActiveStreamSnapshot(): ActiveStreamSnapshot? {
        val ch = activeChannel ?: return null
        return ActiveStreamSnapshot(ch, activeCandidate)
    }

    fun updatePreferences(
        preferredLanguageName: String?,
        defaultMaxHeight: Int,
        enableSubtitles: Boolean = subtitlesEnabled,
        preferredSubtitleLang: String? = null
    ) {
        activePreferredLangName = preferredLanguageName
        preferredLangCode = mapLanguageToIso(preferredLanguageName)
        activeMaxHeight = defaultMaxHeight
        activeExactHeight = 0
        subtitlesEnabled = enableSubtitles
        if (preferredSubtitleLang != null) {
            preferredSubtitleCode = mapLanguageToIso(preferredSubtitleLang)
        }
        if (!subtitlesEnabled) {
            listener.onSubtitleTextChanged("")
        }
        applyTrackConstraints(clearAudioOverride = false, clearVideoOverride = true, clearTextOverride = false)
    }

    fun updateAutoReconnect(enabled: Boolean) {
        autoReconnectEnabled = enabled
        if (!enabled) {
            cancelPendingReconnect()
            mainHandler.removeCallbacks(stallWatchdogRunnable)
        }
    }

    fun updateBufferSettings(
        preset: BufferPreset,
        delaySeconds: Int,
        timeshift: TimeshiftPreset = timeshiftPreset
    ) {
        if (bufferPreset == preset && liveDelaySeconds == delaySeconds && timeshiftPreset == timeshift) return
        bufferPreset = preset
        liveDelaySeconds = delaySeconds
        timeshiftPreset = timeshift
        mainHandler.removeCallbacks(stallWatchdogRunnable)
        cancelPendingReconnect()
        val old = player
        old.removeListener(playerListener)
        old.release()
        player = buildPlayer()
        val ch = activeChannel
        if (ch != null && !isStoppedForBackground) {
            playChannel(ch, activePreferredProvider, activePreferredLangName, activeMaxHeight)
        }
    }

    fun stopForBackground() {
        isStoppedForBackground = true
        isUserPaused = false
        lastResumeUptimeMs = 0L
        session.invalidate()
        cancelInFlightFallback()
        cancelPendingReconnect()
        mainHandler.removeCallbacks(stallWatchdogRunnable)
        player.playWhenReady = false
        player.stop()
        player.clearMediaItems()
        listener.onSubtitleTextChanged("")
        listener.onPlaybackStateChanged(isBuffering = false, isPlaying = false)
    }

    fun resumeCurrentChannel() {
        if (!isStoppedForBackground) return
        isUserPaused = false
        val ch = activeChannel ?: return
        playChannel(ch, activePreferredProvider, activePreferredLangName, activeMaxHeight)
    }

    fun isPaused(): Boolean = isUserPaused

    fun togglePauseResume(): Boolean {
        val ch = activeChannel ?: return false
        return if (!isUserPaused) {
            isUserPaused = true
            mainHandler.removeCallbacks(stallWatchdogRunnable)
            player.playWhenReady = false
            listener.onPlaybackStateChanged(isBuffering = false, isPlaying = false)
            true
        } else {
            isUserPaused = false
            lastResumeUptimeMs = SystemClock.uptimeMillis()
            val state = player.playbackState
            if (isStoppedForBackground || state == Player.STATE_IDLE || state == Player.STATE_ENDED) {
                playChannel(ch, activePreferredProvider, activePreferredLangName, activeMaxHeight)
            } else {
                player.playWhenReady = true
            }
            false
        }
    }

    // --- Timeshift controls ---
    fun seekRelative(deltaMs: Long): Boolean {
        if (activeChannel == null || !player.isCurrentMediaItemSeekable) return false
        val current = player.currentPosition.coerceAtLeast(0L)
        val duration = player.duration
        val target = if (duration != C.TIME_UNSET && duration > 0L) {
            (current + deltaMs).coerceIn(0L, duration)
        } else {
            (current + deltaMs).coerceAtLeast(0L)
        }
        player.seekTo(target)
        return true
    }

    fun seekToLive(): Boolean {
        if (activeChannel == null) return false
        isUserPaused = false
        player.seekToDefaultPosition()
        player.playWhenReady = true
        return true
    }

    fun getTimeshiftState(): TimeshiftState {
        val offset = player.currentLiveOffset.let { if (it == C.TIME_UNSET || it < 0L) 0L else it }
        return TimeshiftState(
            isSeekable = player.isCurrentMediaItemSeekable,
            isPaused = isUserPaused,
            liveOffsetMs = offset,
            backBufferMs = timeshiftPreset.backBufferMs
        )
    }

    private fun cancelPendingReconnect() {
        pendingReconnectRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingReconnectRunnable = null
    }

    private fun handleStreamFailureOrStall(gen: Long, isStall: Boolean) {
        if (!session.isActiveGeneration(gen)) return

        // Step 1: Try remaining direct candidates or bridge failover first
        val hasMoreDirect = (candidateIndex + 1) < candidates.size
        if (hasMoreDirect) {
            tryNextCandidateOrFallback(gen)
            return
        }

        // Step 2: Try bridge fallback if available
        val channel = activeChannel
        if (channel != null && tryBridgeFallbackAsync(gen, allowAutoReconnectOnExhaust = true)) {
            return
        }

        // Step 3: If all candidates exhausted and auto-reconnect is enabled, retry with exponential backoff
        if (autoReconnectEnabled && channel != null && reconnectAttempt < MAX_RECONNECT_ATTEMPTS) {
            val attempt = reconnectAttempt++
            val delayMs = computeBackoffDelayMs(attempt)
            val reason = if (isStall) "Stream stalled" else "Connection lost"
            listener.onReconnectStatus("$reason · Reconnecting in ${delayMs / 1000}s (${attempt + 1}/$MAX_RECONNECT_ATTEMPTS)")
            listener.onPlaybackStateChanged(isBuffering = true, isPlaying = false)
            cancelPendingReconnect()
            val retryTask = Runnable {
                if (!session.isActiveGeneration(gen) || isStoppedForBackground) return@Runnable
                val cand = activeCandidate ?: candidates.firstOrNull()
                if (cand != null) {
                    prepareCandidate(cand)
                } else {
                    playChannel(channel, activePreferredProvider, activePreferredLangName, activeMaxHeight)
                }
            }
            pendingReconnectRunnable = retryTask
            mainHandler.postDelayed(retryTask, delayMs)
            return
        }

        listener.onPlaybackStateChanged(isBuffering = false, isPlaying = false)
        listener.onChannelFailed(if (isStall) "Stream stalled" else "Stream unavailable")
    }

    private fun cancelInFlightFallback() {
        currentFallbackFuture?.cancel(true)
        currentFallbackFuture = null
        activeHttpConn.getAndSet(null)?.let { conn ->
            ioExecutor.execute {
                try {
                    conn.disconnect()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun tryNextCandidateOrFallback(gen: Long) {
        if (!session.isActiveGeneration(gen)) return
        candidateIndex++
        if (candidateIndex < candidates.size) {
            prepareCandidate(candidates[candidateIndex])
        } else {
            tryBridgeFallbackAsync(gen)
        }
    }

    private fun tryBridgeFallbackAsync(gen: Long, allowAutoReconnectOnExhaust: Boolean = false): Boolean {
        val channel = activeChannel ?: return false
        val sourceIdx = session.nextBridgeSourceIndex(gen)
        if (sourceIdx < 0) {
            if (!allowAutoReconnectOnExhaust) {
                handleStreamFailureOrStall(gen, isStall = false)
            }
            return false
        }
        val source = channel.sources.getOrNull(sourceIdx) ?: run {
            return tryBridgeFallbackAsync(gen, allowAutoReconnectOnExhaust)
        }

        listener.onPlaybackStateChanged(isBuffering = true, isPlaying = false)
        currentFallbackFuture = ioExecutor.submit {
            val bridgeCandidates = ArrayList<PlaybackCandidate>()
            if (session.isActiveGeneration(gen)) {
                var conn: HttpURLConnection? = null
                try {
                    val encodedId = URLEncoder.encode(source.rawCncId, "UTF-8")
                    val ep = "${source.addonBase}/stream/tv/$encodedId.json"
                    conn = (URL(ep).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 8_000
                        readTimeout = 10_000
                        setRequestProperty("User-Agent", "cnc-tv/1.0 (AndroidTV)")
                    }
                    activeHttpConn.set(conn)
                    if (conn.responseCode in 200..299 && session.isActiveGeneration(gen)) {
                        val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                        bridgeCandidates.addAll(
                            StreamResolver.parseBridgeStreamResponse(body, sourceIdx, source.provider)
                        )
                    }
                } catch (_: Exception) {
                    // Proceed to next source
                } finally {
                    activeHttpConn.compareAndSet(conn, null)
                    try {
                        conn?.disconnect()
                    } catch (_: Exception) {
                    }
                }
            }

            mainHandler.post {
                if (!session.isActiveGeneration(gen)) return@post
                if (bridgeCandidates.isEmpty()) {
                    tryBridgeFallbackAsync(gen)
                } else {
                    val insertAt = candidates.size
                    candidates.addAll(bridgeCandidates)
                    candidateIndex = insertAt - 1
                    tryNextCandidateOrFallback(gen)
                }
            }
        }
        return true
    }

    private fun prepareCandidate(cand: PlaybackCandidate) {
        activeCandidate = cand
        val dataSourceFactory = buildHttpDataSourceFactory(cand)
        val formatTag = when (cand) {
            is PlaybackCandidate.DirectDashClearKey -> "DASH"
            is PlaybackCandidate.DirectDashWidevine -> "DASH WV"
            is PlaybackCandidate.DirectHls -> "HLS"
            is PlaybackCandidate.BridgeProxyHls -> "HLS Proxy"
        }
        listener.onSourceInfoChanged("${cand.provider} · $formatTag")

        val mediaItemBuilder = MediaItem.Builder().setUri(Uri.parse(cand.url))
        if (liveDelaySeconds > 0) {
            mediaItemBuilder.setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(liveDelaySeconds * 1000L)
                    .build()
            )
        }
        val mediaItem = mediaItemBuilder.build()

        val mediaSource: MediaSource = when (cand) {
            is PlaybackCandidate.DirectDashClearKey -> {
                val drmManager = if (cand.licenseUrl.isNotBlank()) {
                    buildClearKeyDrmManager(cand.licenseUrl, cand.userAgent, cand.headers)
                } else {
                    DrmSessionManager.DRM_UNSUPPORTED
                }
                DashMediaSource.Factory(dataSourceFactory)
                    .setDrmSessionManagerProvider { drmManager }
                    .createMediaSource(mediaItem)
            }
            is PlaybackCandidate.DirectDashWidevine -> {
                val drmManager = buildWidevineDrmManager(cand.licenseUrl, dataSourceFactory)
                DashMediaSource.Factory(dataSourceFactory)
                    .setDrmSessionManagerProvider { drmManager }
                    .createMediaSource(mediaItem)
            }
            is PlaybackCandidate.DirectHls,
            is PlaybackCandidate.BridgeProxyHls -> {
                HlsMediaSource.Factory(dataSourceFactory)
                    .setAllowChunklessPreparation(true)
                    .createMediaSource(mediaItem)
            }
        }

        player.stop()
        player.setMediaSource(mediaSource)
        player.prepare()
        player.playWhenReady = true
    }

    private fun buildHttpDataSourceFactory(cand: PlaybackCandidate): DefaultHttpDataSource.Factory {
        val headers = LinkedHashMap<String, String>(cand.headers)
        if (cand.cookie.isNotBlank()) {
            headers["Cookie"] = cand.cookie
        }
        return DefaultHttpDataSource.Factory()
            .setUserAgent(cand.userAgent.ifBlank { "cnc-tv/1.0 (AndroidTV)" })
            .setConnectTimeoutMs(12_000)
            .setReadTimeoutMs(15_000)
            .setAllowCrossProtocolRedirects(true)
            .apply {
                if (headers.isNotEmpty()) setDefaultRequestProperties(headers)
            }
    }

    private fun buildClearKeyDrmManager(
        licenseUrl: String,
        userAgent: String,
        extraHeaders: Map<String, String>
    ): DrmSessionManager {
        val callback = object : MediaDrmCallback {
            override fun executeProvisionRequest(
                uuid: UUID,
                request: ExoMediaDrm.ProvisionRequest
            ): ByteArray = ByteArray(0)

            override fun executeKeyRequest(
                uuid: UUID,
                request: ExoMediaDrm.KeyRequest
            ): ByteArray {
                val conn = (URL(licenseUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", userAgent.ifBlank { StreamResolver.JTV_DEFAULT_UA })
                    extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                return try {
                    val code = conn.responseCode
                    if (code !in 200..299) throw IllegalStateException("ClearKey HTTP $code")
                    conn.inputStream.use { it.readBytes() }
                } finally {
                    conn.disconnect()
                }
            }
        }
        return DefaultDrmSessionManager.Builder()
            .setUuidAndExoMediaDrmProvider(C.CLEARKEY_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
            .build(callback)
    }

    private fun buildWidevineDrmManager(
        licenseUrl: String,
        httpFactory: DefaultHttpDataSource.Factory
    ): DrmSessionManager {
        val callback = HttpMediaDrmCallback(licenseUrl, httpFactory)
        val l3Provider = ExoMediaDrm.Provider { uuid ->
            val drm = FrameworkMediaDrm.DEFAULT_PROVIDER.acquireExoMediaDrm(uuid)
            try {
                (drm as? FrameworkMediaDrm)?.setPropertyString("securityLevel", "L3")
            } catch (_: Throwable) {
            }
            drm
        }
        return DefaultDrmSessionManager.Builder()
            .setUuidAndExoMediaDrmProvider(C.WIDEVINE_UUID, l3Provider)
            .build(callback)
    }

    private fun applyTrackConstraints(
        clearAudioOverride: Boolean,
        clearVideoOverride: Boolean = false,
        clearTextOverride: Boolean = false
    ) {
        val builder = player.trackSelectionParameters.buildUpon()
        if (clearAudioOverride) {
            builder.clearOverridesOfType(C.TRACK_TYPE_AUDIO)
        }
        if (clearVideoOverride || activeExactHeight <= 0) {
            builder.clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        }
        if (clearTextOverride) {
            builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
        }
        if (activeExactHeight > 0) {
            var appliedOverride = false
            for (group in player.currentTracks.groups) {
                if (group.type != C.TRACK_TYPE_VIDEO) continue
                var bestIdx = -1
                var bestBitrate = Int.MIN_VALUE
                for (i in 0 until group.length) {
                    if (!group.isTrackSupported(i)) continue
                    val fmt = group.getTrackFormat(i)
                    if (fmt.height == activeExactHeight && fmt.bitrate >= bestBitrate) {
                        bestBitrate = fmt.bitrate
                        bestIdx = i
                    }
                }
                if (bestIdx >= 0) {
                    builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, bestIdx))
                    appliedOverride = true
                    break
                }
            }
            if (appliedOverride) {
                builder.clearVideoSizeConstraints()
            } else {
                builder.setMinVideoSize(0, activeExactHeight)
                builder.setMaxVideoSize(Int.MAX_VALUE, activeExactHeight)
            }
        } else if (activeMaxHeight > 0) {
            builder.clearVideoSizeConstraints()
            builder.setMaxVideoSize(Int.MAX_VALUE, activeMaxHeight)
        } else {
            builder.clearVideoSizeConstraints()
        }
        val lang = preferredLangCode
        if (!lang.isNullOrBlank()) {
            builder.setPreferredAudioLanguage(lang)
        } else {
            builder.setPreferredAudioLanguages()
        }
        builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subtitlesEnabled)
        val subLang = preferredSubtitleCode
        if (subtitlesEnabled && !subLang.isNullOrBlank()) {
            builder.setPreferredTextLanguage(subLang)
        } else {
            builder.setPreferredTextLanguages()
        }
        player.trackSelectionParameters = builder.build()
    }

    fun getAvailableVideoQualities(): List<VideoQualityOption> {
        val heights = LinkedHashSet<Int>()
        for (group in player.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSupported(i)) continue
                val h = group.getTrackFormat(i).height
                if (h > 0) heights.add(h)
            }
        }
        val sorted = heights.sortedDescending().map { VideoQualityOption(it, "${it}p") }
        return listOf(VideoQualityOption(0, "Auto")) + sorted
    }

    fun selectVideoQuality(maxHeight: Int) {
        activeExactHeight = maxHeight
        activeMaxHeight = maxHeight
        applyTrackConstraints(clearAudioOverride = false, clearVideoOverride = maxHeight <= 0)
        if (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING) {
            if (player.isCurrentMediaItemLive) {
                player.seekToDefaultPosition()
            } else {
                player.seekTo(player.currentPosition)
            }
        }
    }

    fun getAvailableAudioTracks(): List<AudioTrackOption> {
        val tracks = ArrayList<AudioTrackOption>()
        player.currentTracks.groups.forEachIndexed { gIdx, group ->
            if (group.type != C.TRACK_TYPE_AUDIO) return@forEachIndexed
            for (tIdx in 0 until group.length) {
                val fmt = group.getTrackFormat(tIdx)
                val code = fmt.language ?: ""
                val rawLabel = fmt.label?.takeIf { it.isNotBlank() } ?: isoToDisplayName(code)
                tracks.add(AudioTrackOption(gIdx, tIdx, rawLabel, code))
            }
        }
        return tracks
    }

    fun selectAudioTrack(option: AudioTrackOption) {
        val group = player.currentTracks.groups.getOrNull(option.groupIndex) ?: return
        if (group.type != C.TRACK_TYPE_AUDIO || option.trackIndex !in 0 until group.length) return
        val params = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex))
            .build()
        player.trackSelectionParameters = params
    }

    fun getAvailableSubtitleTracks(): List<SubtitleTrackOption> {
        val tracks = ArrayList<SubtitleTrackOption>()
        tracks.add(SubtitleTrackOption(-1, -1, "Off", "", isOff = true))
        player.currentTracks.groups.forEachIndexed { gIdx, group ->
            if (group.type != C.TRACK_TYPE_TEXT) return@forEachIndexed
            for (tIdx in 0 until group.length) {
                val fmt = group.getTrackFormat(tIdx)
                val code = fmt.language ?: ""
                val rawLabel = fmt.label?.takeIf { it.isNotBlank() } ?: isoToDisplayName(code)
                tracks.add(SubtitleTrackOption(gIdx, tIdx, rawLabel, code, isOff = false))
            }
        }
        return tracks
    }

    fun selectSubtitleTrack(option: SubtitleTrackOption) {
        if (option.isOff) {
            subtitlesEnabled = false
            listener.onSubtitleTextChanged("")
            val params = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            player.trackSelectionParameters = params
            return
        }
        val group = player.currentTracks.groups.getOrNull(option.groupIndex) ?: return
        if (group.type != C.TRACK_TYPE_TEXT || option.trackIndex !in 0 until group.length) return
        subtitlesEnabled = true
        val params = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex))
            .build()
        player.trackSelectionParameters = params
    }

    fun currentSelectedSubtitleLabel(): String {
        if (!subtitlesEnabled) return "CC Off"
        for (group in player.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_TEXT || !group.isSelected) continue
            for (i in 0 until group.length) {
                if (group.isTrackSelected(i)) {
                    val fmt = group.getTrackFormat(i)
                    val label = fmt.label?.takeIf { it.isNotBlank() } ?: isoToDisplayName(fmt.language ?: "")
                    return "CC: $label"
                }
            }
        }
        return "CC On"
    }

    fun currentSelectedHeightLabel(): String {
        if (activeMaxHeight > 0) return "${activeMaxHeight}p"
        for (group in player.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO || !group.isSelected) continue
            for (i in 0 until group.length) {
                if (group.isTrackSelected(i)) {
                    val h = group.getTrackFormat(i).height
                    if (h > 0) return "Auto (${h}p)"
                }
            }
        }
        return "Auto"
    }

    fun currentSelectedAudioLabel(): String {
        for (group in player.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_AUDIO || !group.isSelected) continue
            for (i in 0 until group.length) {
                if (group.isTrackSelected(i)) {
                    val fmt = group.getTrackFormat(i)
                    return fmt.label?.takeIf { it.isNotBlank() } ?: isoToDisplayName(fmt.language ?: "")
                }
            }
        }
        return "Default"
    }

    fun release() {
        session.invalidate()
        cancelInFlightFallback()
        cancelPendingReconnect()
        mainHandler.removeCallbacks(stallWatchdogRunnable)
        ioExecutor.shutdownNow()
        player.release()
    }

    companion object {
        private const val STALL_TIMEOUT_MS = 15_000L
        const val MAX_RECONNECT_ATTEMPTS = 4

        fun computeBackoffDelayMs(attempt: Int): Long {
            val clamped = attempt.coerceIn(0, 5)
            return (2_000L shl clamped).coerceAtMost(32_000L)
        }

        fun mapLanguageToIso(langName: String?): String? = when (langName?.lowercase()?.trim()) {
            "hindi" -> "hi"
            "english" -> "en"
            "tamil" -> "ta"
            "telugu" -> "te"
            "malayalam" -> "ml"
            "kannada" -> "kn"
            "bengali" -> "bn"
            "marathi" -> "mr"
            "gujarati" -> "gu"
            "punjabi" -> "pa"
            "odia" -> "or"
            "urdu" -> "ur"
            "assamese" -> "as"
            "bhojpuri" -> "bho"
            else -> null
        }

        fun isoToDisplayName(code: String): String = when (code.lowercase().trim()) {
            "hi", "hin" -> "Hindi"
            "en", "eng" -> "English"
            "ta", "tam" -> "Tamil"
            "te", "tel" -> "Telugu"
            "ml", "mal" -> "Malayalam"
            "kn", "kan" -> "Kannada"
            "bn", "ben" -> "Bengali"
            "mr", "mar" -> "Marathi"
            "gu", "guj" -> "Gujarati"
            "pa", "pan" -> "Punjabi"
            "or", "ori" -> "Odia"
            "ur", "urd" -> "Urdu"
            "", "und" -> "Default"
            else -> code.uppercase()
        }
    }
}
