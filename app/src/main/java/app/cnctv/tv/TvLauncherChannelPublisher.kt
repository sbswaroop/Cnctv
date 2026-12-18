package app.cnctv.tv

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.net.Uri
import android.os.Build
import app.cnctv.data.model.Channel
import app.cnctv.data.prefs.SettingsStore
import java.net.URLEncoder

class TvLauncherChannelPublisher(
    private val context: Context,
    private val settings: SettingsStore
) {
    fun publishHomeChannelRow(channels: List<Channel>): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !settings.tvLauncherRowEnabled) return false
        return try {
            val picked = selectHomeChannels(channels, settings.favourites, settings.recentlyViewed)
            if (picked.isEmpty()) return false

            val resolver = context.contentResolver
            var channelId = settings.tvLauncherChannelId
            if (channelId <= 0L) {
                val chValues = ContentValues().apply {
                    put(TvContract.Channels.COLUMN_TYPE, TvContract.Channels.TYPE_PREVIEW)
                    put(TvContract.Channels.COLUMN_DISPLAY_NAME, "cnc tv · Favourites & Recent")
                    put(TvContract.Channels.COLUMN_APP_LINK_INTENT_URI, "cnctv://home")
                    put(TvContract.Channels.COLUMN_INTERNAL_PROVIDER_ID, "cnctv_home_row")
                }
                val uri = resolver.insert(TvContract.Channels.CONTENT_URI, chValues) ?: return false
                channelId = ContentUris.parseId(uri)
                settings.tvLauncherChannelId = channelId
                TvContract.requestChannelBrowsable(context, channelId)
            }

            val programsUri = TvContract.buildPreviewProgramsUriForChannel(channelId)
            resolver.delete(programsUri, null, null)

            picked.forEachIndexed { idx, ch ->
                val encoded = URLEncoder.encode(ch.normalizedName, "UTF-8")
                val values = ContentValues().apply {
                    put(TvContract.PreviewPrograms.COLUMN_CHANNEL_ID, channelId)
                    put(TvContract.PreviewPrograms.COLUMN_TYPE, TvContract.PreviewPrograms.TYPE_CHANNEL)
                    put(TvContract.PreviewPrograms.COLUMN_TITLE, "${ch.number}. ${ch.name}")
                    put(TvContract.PreviewPrograms.COLUMN_SHORT_DESCRIPTION, "${ch.category} · ${ch.languages.joinToString(", ")}")
                    if (ch.poster.isNotBlank()) put(TvContract.PreviewPrograms.COLUMN_POSTER_ART_URI, ch.poster)
                    put(TvContract.PreviewPrograms.COLUMN_INTENT_URI, "cnctv://channel/$encoded")
                    put(TvContract.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID, ch.normalizedName)
                    put(TvContract.PreviewPrograms.COLUMN_WEIGHT, (picked.size - idx))
                }
                resolver.insert(TvContract.PreviewPrograms.CONTENT_URI, values)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun removeHomeChannelRow() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val id = settings.tvLauncherChannelId
        if (id <= 0L) return
        try { context.contentResolver.delete(TvContract.buildChannelUri(id), null, null) } catch (_: Throwable) {}
        settings.tvLauncherChannelId = -1L
    }

    companion object {
        fun selectHomeChannels(allChannels: List<Channel>, favourites: Set<String>, recentNames: List<String>, limit: Int = 15): List<Channel> {
            val byKey = allChannels.associateBy { it.normalizedName }
            val result = ArrayList<Channel>(limit)
            val seen = HashSet<String>()
            for (k in recentNames) {
                if (result.size >= limit) break
                val ch = byKey[k]
                if (ch != null && seen.add(ch.normalizedName)) result.add(ch)
            }
            for (ch in allChannels) {
                if (result.size >= limit) break
                if (ch.normalizedName in favourites && seen.add(ch.normalizedName)) result.add(ch)
            }
            return result
        }

        fun extractChannelNormalizedName(intent: Intent?): String? {
            val data: Uri = intent?.data ?: return null
            if (!data.scheme.equals("cnctv", ignoreCase = true)) return null
            if (!data.host.equals("channel", ignoreCase = true)) return null
            val seg = data.lastPathSegment?.trim().orEmpty()
            return seg.ifBlank { null }
        }
    }
}
