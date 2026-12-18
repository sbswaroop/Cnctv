package app.cnctv.ui.controller

import android.os.Handler
import android.os.Looper
import app.cnctv.data.model.Channel
import app.cnctv.data.model.EpgProgram
import app.cnctv.data.model.ProgramReminder
import app.cnctv.data.prefs.SettingsStore

class ReminderController(
    private val settings: SettingsStore,
    private val onReminderTriggered: (ProgramReminder) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var running = false

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            checkDueReminders(System.currentTimeMillis())
            handler.postDelayed(this, CHECK_INTERVAL_MS)
        }
    }

    fun start() {
        if (running) return
        running = true
        pruneExpired(System.currentTimeMillis())
        handler.removeCallbacks(tickRunnable)
        handler.postDelayed(tickRunnable, 5_000L)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tickRunnable)
    }

    fun toggleReminder(channel: Channel, program: EpgProgram): Boolean {
        val id = buildId(channel.normalizedName, program.startMs)
        val current = settings.programReminders.toMutableList()
        val existingIdx = current.indexOfFirst { it.id == id }
        return if (existingIdx >= 0) {
            current.removeAt(existingIdx)
            settings.programReminders = current
            false
        } else {
            current.add(
                ProgramReminder(
                    id = id,
                    channelNormalizedName = channel.normalizedName,
                    channelName = channel.name,
                    programTitle = program.title,
                    startMs = program.startMs
                )
            )
            current.sortBy { it.startMs }
            settings.programReminders = current
            true
        }
    }

    fun hasReminder(channelNormalizedName: String, startMs: Long): Boolean {
        val id = buildId(channelNormalizedName, startMs)
        return settings.programReminders.any { it.id == id }
    }

    fun getPendingReminders(): List<ProgramReminder> {
        pruneExpired(System.currentTimeMillis())
        return settings.programReminders
    }

    fun removeReminder(id: String) {
        settings.programReminders = settings.programReminders.filterNot { it.id == id }
    }

    private fun checkDueReminders(nowMs: Long) {
        val reminders = settings.programReminders
        if (reminders.isEmpty()) return
        val remaining = ArrayList<ProgramReminder>(reminders.size)
        val triggered = ArrayList<ProgramReminder>()
        for (r in reminders) {
            if (r.startMs <= nowMs + LEAD_TIME_MS && r.startMs >= nowMs - GRACE_WINDOW_MS) {
                triggered.add(r)
            } else if (r.startMs > nowMs + LEAD_TIME_MS) {
                remaining.add(r)
            }
        }
        if (remaining.size != reminders.size) {
            settings.programReminders = remaining
        }
        triggered.forEach { onReminderTriggered(it) }
    }

    private fun pruneExpired(nowMs: Long) {
        val current = settings.programReminders
        val fresh = current.filter { it.startMs >= nowMs - GRACE_WINDOW_MS }
        if (fresh.size != current.size) {
            settings.programReminders = fresh
        }
    }

    companion object {
        private const val CHECK_INTERVAL_MS = 15_000L
        private const val LEAD_TIME_MS = 30_000L
        private const val GRACE_WINDOW_MS = 5L * 60L * 1000L

        fun buildId(channelNormalizedName: String, startMs: Long): String =
            "$channelNormalizedName@$startMs"
    }
}
