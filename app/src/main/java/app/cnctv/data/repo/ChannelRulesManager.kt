package app.cnctv.data.repo

import android.content.Context
import org.json.JSONObject
import java.io.File

class ChannelRulesManager(
    private val context: Context,
    private val fetcher: HttpStreamFetcher = DefaultHttpStreamFetcher()
) {
    private val localOverrideFile: File = File(context.filesDir, "remote_channel_rules.json")

    fun loadActiveRulesJson(): String {
        if (localOverrideFile.exists() && localOverrideFile.length() > 2L) {
            try {
                val text = localOverrideFile.readText(Charsets.UTF_8)
                if (isValidRulesJson(text)) return text
            } catch (_: Exception) {}
        }
        return loadBundledRulesJson()
    }

    fun loadBundledRulesJson(): String =
        context.assets.open("channel_rules.json").bufferedReader(Charsets.UTF_8).use { it.readText() }

    fun hasRemoteOverride(): Boolean =
        localOverrideFile.exists() && localOverrideFile.length() > 2L

    fun clearRemoteOverride() {
        if (localOverrideFile.exists()) localOverrideFile.delete()
    }

    fun updateFromRemote(remoteUrl: String): Result<Int> {
        val trimmed = remoteUrl.trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("Remote rules URL is empty"))
        return try {
            val text = fetcher.openStream(trimmed).use { it.bufferedReader(Charsets.UTF_8).readText() }
            if (!isValidRulesJson(text)) {
                return Result.failure(IllegalArgumentException("Invalid channel_rules.json format"))
            }
            val obj = JSONObject(text)
            val tmp = File(localOverrideFile.parentFile, "${localOverrideFile.name}.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (localOverrideFile.exists()) localOverrideFile.delete()
            if (!tmp.renameTo(localOverrideFile)) {
                tmp.copyTo(localOverrideFile, overwrite = true)
                tmp.delete()
            }
            Result.success(obj.length())
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    companion object {
        fun isValidRulesJson(json: String): Boolean {
            return try {
                val obj = JSONObject(json)
                if (obj.length() == 0) return false
                val keys = obj.keys()
                var validEntries = 0
                while (keys.hasNext()) {
                    val k = keys.next()
                    val arr = obj.optJSONArray(k)
                    if (arr != null && arr.length() > 0) validEntries++
                }
                validEntries > 0
            } catch (_: Exception) {
                false
            }
        }
    }
}
