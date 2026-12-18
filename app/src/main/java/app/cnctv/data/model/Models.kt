package app.cnctv.data.model

data class RawStreamSpec(
    val url: String,
    val title: String,
    val poster: String,
    val nation: String,
    val licenseUrl: String,
    val userAgent: String,
    val cookie: String,
    val headers: Map<String, String>
)

data class StreamSource(
    val addonBase: String,
    val rawCncId: String,
    val provider: String,
    val streams: List<RawStreamSpec>
)

data class Channel(
    val number: Int,
    val name: String,
    val normalizedName: String,
    val category: String,
    val languages: List<String>,
    val isHd: Boolean,
    val poster: String,
    val sources: List<StreamSource>
)

enum class RefreshInterval(val label: String, val maxAgeMs: Long) {
    AUTO("Auto (6h)", 6L * 60L * 60L * 1000L),
    EVERY_DAY("Daily", 24L * 60L * 60L * 1000L),
    EVERY_WEEK("Weekly", 7L * 24L * 60L * 60L * 1000L),
    NEVER("Manual Only", Long.MAX_VALUE);

    companion object {
        fun fromName(name: String?): RefreshInterval =
            entries.firstOrNull { it.name == name } ?: AUTO
    }
}

enum class BufferPreset(
    val label: String,
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val playbackBufferMs: Int,
    val rebufferMs: Int
) {
    LOW("Low (4s)", 4_000, 14_000, 1_200, 2_000),
    BALANCED("Balanced (12s)", 12_000, 30_000, 2_000, 3_000),
    HIGH("High (25s)", 25_000, 50_000, 3_500, 5_000),
    EXTRA_HIGH("Extra High (45s)", 45_000, 80_000, 5_000, 7_000);

    companion object {
        fun fromName(name: String?): BufferPreset =
            entries.firstOrNull { it.name == name } ?: BALANCED
    }
}

enum class TimeshiftPreset(val label: String, val backBufferMs: Int) {
    OFF("Off", 0),
    FIVE_MIN("5 Min", 5 * 60 * 1_000),
    FIFTEEN_MIN("15 Min", 15 * 60 * 1_000),
    THIRTY_MIN("30 Min", 30 * 60 * 1_000);

    companion object {
        fun fromName(name: String?): TimeshiftPreset =
            entries.firstOrNull { it.name == name } ?: FIVE_MIN
    }
}

enum class AspectMode(val label: String) {
    FIT("Fit Screen"),
    FILL("Fill / Crop"),
    RATIO_16_9("16:9"),
    RATIO_4_3("4:3");

    companion object {
        fun fromName(name: String?): AspectMode =
            entries.firstOrNull { it.name == name } ?: FIT
    }
}

sealed class FilterMode {
    data object All : FilterMode()
    data object RecentlyViewed : FilterMode()
    data object Favourites : FilterMode()
    data object HdChannels : FilterMode()
    data class Category(val category: String, val language: String?) : FilterMode()
    data class CustomGroup(val groupName: String) : FilterMode()
    data class Search(val query: String) : FilterMode()
}

data class EpgProgram(
    val channelId: String,
    val title: String,
    val description: String,
    val startMs: Long,
    val endMs: Long
) {
    fun isLiveAt(nowMs: Long): Boolean = nowMs in startMs until endMs

    fun progressPercent(nowMs: Long): Int {
        val total = (endMs - startMs).coerceAtLeast(1L)
        return (((nowMs - startMs).coerceIn(0L, total) * 100L) / total).toInt()
    }
}

data class EpgNowNext(
    val now: EpgProgram?,
    val next: EpgProgram?
)

data class ProgramReminder(
    val id: String,
    val channelNormalizedName: String,
    val channelName: String,
    val programTitle: String,
    val startMs: Long
)

data class SubtitleTrackOption(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val languageCode: String,
    val isOff: Boolean = false
)

data class TimeshiftState(
    val isSeekable: Boolean,
    val isPaused: Boolean,
    val liveOffsetMs: Long,
    val backBufferMs: Int
)


data class ScheduledRecording(
    val id: String,
    val channelNormalizedName: String,
    val channelName: String,
    val programTitle: String,
    val startMs: Long,
    val durationMinutes: Int,
    val preRollMinutes: Int = 1,
    val postRollMinutes: Int = 2,
    val status: String = "SCHEDULED"
) {
    val effectiveStartMs: Long get() = startMs - (preRollMinutes * 60_000L)
    val effectiveEndMs: Long get() = startMs + ((durationMinutes + postRollMinutes) * 60_000L)
}

data class SavedRecording(
    val id: String,
    val displayName: String,
    val uriString: String,
    val filePath: String?,
    val sizeBytes: Long,
    val modifiedMs: Long,
    val resumePositionMs: Long = 0L
)


enum class StreamHealthStatus {
    UNKNOWN,
    CHECKING,
    HEALTHY,
    DEAD
}

data class StreamHealthResult(
    val channelNormalizedName: String,
    val status: StreamHealthStatus,
    val latencyMs: Long = -1L,
    val checkedAtMs: Long = 0L
)
