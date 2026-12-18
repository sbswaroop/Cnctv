package app.cnctv.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.cnctv.data.model.Channel
import app.cnctv.data.model.EpgProgram
import app.cnctv.data.model.ScheduledRecording
import app.cnctv.data.prefs.SettingsStore

class ScheduledRecordingManager(
    private val context: Context,
    private val settings: SettingsStore,
    private val channelLookup: (String) -> Channel?,
    private val onStatusMessage: (String) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var activeScheduledId: String? = null

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            evaluateSchedules(System.currentTimeMillis())
            handler.postDelayed(this, CHECK_INTERVAL_MS)
        }
    }

    fun start() {
        if (running) return
        running = true
        handler.removeCallbacks(tickRunnable)
        handler.postDelayed(tickRunnable, 4_000L)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tickRunnable)
    }

    fun scheduleProgram(channel: Channel, program: EpgProgram): ScheduledRecording {
        val durMins = ((program.endMs - program.startMs) / 60_000L).toInt().coerceIn(5, 360)
        return addSchedule(
            channel = channel,
            title = program.title,
            startMs = program.startMs,
            durationMinutes = durMins
        )
    }

    fun scheduleQuickTimer(
        channel: Channel,
        delayMinutes: Int,
        durationMinutes: Int,
        title: String = "${channel.name} Timed Recording"
    ): ScheduledRecording {
        val startMs = System.currentTimeMillis() + (delayMinutes.coerceAtLeast(0) * 60_000L)
        return addSchedule(channel, title, startMs, durationMinutes.coerceIn(1, 360))
    }

    private fun addSchedule(
        channel: Channel,
        title: String,
        startMs: Long,
        durationMinutes: Int
    ): ScheduledRecording {
        val id = "${channel.normalizedName}@$startMs"
        val item = ScheduledRecording(
            id = id,
            channelNormalizedName = channel.normalizedName,
            channelName = channel.name,
            programTitle = title,
            startMs = startMs,
            durationMinutes = durationMinutes,
            preRollMinutes = settings.dvrPreRollMinutes,
            postRollMinutes = settings.dvrPostRollMinutes,
            status = "SCHEDULED"
        )
        val list = settings.scheduledRecordings.filterNot { it.id == id }.toMutableList()
        list.add(item)
        list.sortBy { it.effectiveStartMs }
        settings.scheduledRecordings = list
        return item
    }

    fun cancelSchedule(id: String) {
        if (activeScheduledId == id) {
            activeScheduledId = null
            DvrRecordingService.stopRecording(context)
        }
        settings.scheduledRecordings = settings.scheduledRecordings.filterNot { it.id == id }
    }

    fun getSchedules(): List<ScheduledRecording> = settings.scheduledRecordings

    private fun evaluateSchedules(nowMs: Long) {
        val list = settings.scheduledRecordings
        if (list.isEmpty()) return

        val updated = ArrayList<ScheduledRecording>(list.size)
        var changed = false

        for (item in list) {
            if (nowMs >= item.effectiveEndMs) {
                if (activeScheduledId == item.id) {
                    activeScheduledId = null
                    DvrRecordingService.stopRecording(context)
                    onStatusMessage("Scheduled recording finished: ${item.programTitle}")
                }
                changed = true
                continue
            }

            if (nowMs in item.effectiveStartMs until item.effectiveEndMs) {
                if (activeScheduledId == null && !DvrRecordingService.isServiceRecording) {
                    val ch = channelLookup(item.channelNormalizedName)
                    if (ch != null) {
                        activeScheduledId = item.id
                        DvrRecordingService.startRecording(context, ch, null)
                        onStatusMessage("Scheduled DVR started: ${item.programTitle}")
                        updated.add(item.copy(status = "RECORDING"))
                        changed = true
                        continue
                    }
                }
            }
            updated.add(item)
        }

        if (changed) {
            settings.scheduledRecordings = updated
        }
    }

    companion object {
        private const val CHECK_INTERVAL_MS = 15_000L
    }
}
