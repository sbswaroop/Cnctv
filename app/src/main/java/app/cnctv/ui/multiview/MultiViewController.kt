package app.cnctv.ui.multiview

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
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
import app.cnctv.R
import app.cnctv.data.model.Channel
import app.cnctv.player.PlaybackCandidate
import app.cnctv.player.StreamResolver
import app.cnctv.ui.AccentStyler
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

@OptIn(UnstableApi::class)
class MultiViewController(
    private val context: Context,
    private val rootView: View,
    private val onPromoteChannel: (Channel) -> Unit,
    private val onClose: () -> Unit
) {
    private val tiles: List<FrameLayout> = listOf(
        rootView.findViewById(R.id.mvTile0),
        rootView.findViewById(R.id.mvTile1),
        rootView.findViewById(R.id.mvTile2),
        rootView.findViewById(R.id.mvTile3)
    )
    private val textures: List<TextureView> = listOf(
        rootView.findViewById(R.id.mvTexture0),
        rootView.findViewById(R.id.mvTexture1),
        rootView.findViewById(R.id.mvTexture2),
        rootView.findViewById(R.id.mvTexture3)
    )
    private val labels: List<TextView> = listOf(
        rootView.findViewById(R.id.mvLabel0),
        rootView.findViewById(R.id.mvLabel1),
        rootView.findViewById(R.id.mvLabel2),
        rootView.findViewById(R.id.mvLabel3)
    )
    private val closeBtn: TextView = rootView.findViewById(R.id.btnMultiViewClose)

    private val players = arrayOfNulls<ExoPlayer>(4)
    private val tileChannels = arrayOfNulls<Channel>(4)
    private var channelPool: List<Channel> = emptyList()
    private var focusedIndex: Int = 0
    private var accentColor: Int = Color.parseColor("#0A84FF")

    init {
        closeBtn.setOnClickListener {
            hide()
            onClose()
        }
        tiles.forEachIndexed { idx, tile ->
            tile.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) setAudioFocusTile(idx)
            }
            tile.setOnClickListener {
                if (focusedIndex != idx) {
                    setAudioFocusTile(idx)
                } else {
                    val ch = tileChannels[idx]
                    if (ch != null) {
                        hide()
                        onPromoteChannel(ch)
                    }
                }
            }
            tile.setOnLongClickListener {
                cycleFocusedTileChannel(+1)
                true
            }
        }
        applyAccent(accentColor)
    }

    fun applyAccent(color: Int) {
        accentColor = color
        val d = context.resources.displayMetrics.density
        closeBtn.background = AccentStyler.pillBackground(color, 14f * d, Color.parseColor("#26FFFFFF"))
        closeBtn.setTextColor(AccentStyler.pillTextColor(color))
        updateTileBorders()
    }

    fun isVisible(): Boolean = rootView.visibility == View.VISIBLE

    fun show(pool: List<Channel>, initialChannel: Channel?) {
        channelPool = pool
        rootView.visibility = View.VISIBLE
        focusedIndex = 0

        val picked = buildInitialChannels(pool, initialChannel)
        for (i in 0 until 4) {
            val ch = picked.getOrNull(i)
            tileChannels[i] = ch
            if (ch != null) {
                startTilePlayer(i, ch)
            } else {
                releaseTilePlayer(i)
                labels[i].text = "Empty Slot"
            }
        }
        setAudioFocusTile(0)
        tiles[0].post { tiles[0].requestFocus() }
    }

    fun hide() {
        rootView.visibility = View.GONE
        releaseAllPlayers()
    }

    fun handleBack(): Boolean {
        if (!isVisible()) return false
        hide()
        onClose()
        return true
    }

    fun cycleFocusedTileChannel(delta: Int) {
        if (!isVisible() || channelPool.isEmpty()) return
        val current = tileChannels[focusedIndex]
        val curIdx = if (current == null) -1 else channelPool.indexOfFirst { it.normalizedName == current.normalizedName }
        val nextIdx = ((curIdx + delta) % channelPool.size + channelPool.size) % channelPool.size
        val nextCh = channelPool[nextIdx]
        tileChannels[focusedIndex] = nextCh
        startTilePlayer(focusedIndex, nextCh)
        setAudioFocusTile(focusedIndex)
    }

    private fun buildInitialChannels(pool: List<Channel>, initial: Channel?): List<Channel> {
        if (pool.isEmpty()) return emptyList()
        val result = ArrayList<Channel>(4)
        if (initial != null) result.add(initial)
        for (ch in pool) {
            if (result.size >= 4) break
            if (result.none { it.normalizedName == ch.normalizedName }) {
                result.add(ch)
            }
        }
        return result
    }

    private fun setAudioFocusTile(index: Int) {
        focusedIndex = index.coerceIn(0, 3)
        for (i in 0 until 4) {
            players[i]?.volume = if (i == focusedIndex) 1f else 0f
            val ch = tileChannels[i]
            val prefix = if (i == focusedIndex) "🔊 " else "🔇 "
            labels[i].text = if (ch != null) "$prefix${ch.number}. ${ch.name}" else "Empty Slot"
        }
        updateTileBorders()
    }

    private fun updateTileBorders() {
        val d = context.resources.displayMetrics.density
        val strokeFocused = (3f * d).toInt().coerceAtLeast(2)
        val strokeNormal = (1f * d).toInt().coerceAtLeast(1)
        for (i in 0 until 4) {
            val bg = GradientDrawable().apply {
                setColor(Color.parseColor("#FF10141C"))
                setStroke(
                    if (i == focusedIndex) strokeFocused else strokeNormal,
                    if (i == focusedIndex) accentColor else Color.parseColor("#33FFFFFF")
                )
            }
            tiles[i].background = bg
        }
    }

    private fun startTilePlayer(index: Int, channel: Channel) {
        releaseTilePlayer(index)
        val cand = StreamResolver.buildDirectCandidates(channel).firstOrNull()
        if (cand == null) {
            labels[index].text = "${channel.name} (No direct stream)"
            return
        }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(4_000, 12_000, 1_500, 2_500)
            .build()
        val p = ExoPlayer.Builder(context.applicationContext)
            .setLoadControl(loadControl)
            .build()
            .apply {
                setVideoTextureView(textures[index])
                volume = if (index == focusedIndex) 1f else 0f
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setMaxVideoSize(1280, 720)
                    .build()
                playWhenReady = true
            }
        players[index] = p

        val source = buildMediaSource(cand)
        p.setMediaSource(source)
        p.prepare()
    }

    private fun buildMediaSource(cand: PlaybackCandidate): MediaSource {
        val headers = LinkedHashMap<String, String>(cand.headers)
        if (cand.cookie.isNotBlank()) headers["Cookie"] = cand.cookie
        val factory = DefaultHttpDataSource.Factory()
            .setUserAgent(cand.userAgent.ifBlank { "cnc-tv/1.0 (AndroidTV)" })
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(12_000)
            .setAllowCrossProtocolRedirects(true)
            .apply { if (headers.isNotEmpty()) setDefaultRequestProperties(headers) }
        val mediaItem = MediaItem.fromUri(Uri.parse(cand.url))
        return when (cand) {
            is PlaybackCandidate.DirectDashClearKey -> {
                val drm: DrmSessionManager = if (cand.licenseUrl.isNotBlank()) {
                    val cb = object : MediaDrmCallback {
                        override fun executeProvisionRequest(uuid: UUID, request: ExoMediaDrm.ProvisionRequest) = ByteArray(0)
                        override fun executeKeyRequest(uuid: UUID, request: ExoMediaDrm.KeyRequest): ByteArray {
                            val conn = (URL(cand.licenseUrl).openConnection() as HttpURLConnection).apply {
                                connectTimeout = 8_000
                                readTimeout = 8_000
                                setRequestProperty("User-Agent", cand.userAgent.ifBlank { StreamResolver.JTV_DEFAULT_UA })
                                cand.headers.forEach { (k, v) -> setRequestProperty(k, v) }
                            }
                            return try { conn.inputStream.use { it.readBytes() } } finally { conn.disconnect() }
                        }
                    }
                    DefaultDrmSessionManager.Builder()
                        .setUuidAndExoMediaDrmProvider(C.CLEARKEY_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
                        .build(cb)
                } else DrmSessionManager.DRM_UNSUPPORTED
                DashMediaSource.Factory(factory).setDrmSessionManagerProvider { drm }.createMediaSource(mediaItem)
            }
            is PlaybackCandidate.DirectDashWidevine -> {
                val cb = HttpMediaDrmCallback(cand.licenseUrl, factory)
                val l3 = ExoMediaDrm.Provider { uuid ->
                    val d = FrameworkMediaDrm.DEFAULT_PROVIDER.acquireExoMediaDrm(uuid)
                    try { (d as? FrameworkMediaDrm)?.setPropertyString("securityLevel", "L3") } catch (_: Throwable) {}
                    d
                }
                val drm = DefaultDrmSessionManager.Builder()
                    .setUuidAndExoMediaDrmProvider(C.WIDEVINE_UUID, l3)
                    .build(cb)
                DashMediaSource.Factory(factory).setDrmSessionManagerProvider { drm }.createMediaSource(mediaItem)
            }
            is PlaybackCandidate.DirectHls,
            is PlaybackCandidate.BridgeProxyHls -> {
                HlsMediaSource.Factory(factory).setAllowChunklessPreparation(true).createMediaSource(mediaItem)
            }
        }
    }

    private fun releaseTilePlayer(index: Int) {
        players[index]?.let { p ->
            try {
                p.clearVideoTextureView(textures[index])
                p.release()
            } catch (_: Exception) {
            }
        }
        players[index] = null
    }

    fun releaseAllPlayers() {
        for (i in 0 until 4) {
            releaseTilePlayer(i)
            tileChannels[i] = null
        }
    }
}
