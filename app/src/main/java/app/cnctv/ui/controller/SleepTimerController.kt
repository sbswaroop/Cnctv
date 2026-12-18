package app.cnctv.ui.controller

import android.os.Handler
import android.os.Looper
import kotlin.math.ceil

class SleepTimerController(
    private val onTick: (remainingMinutes: Int) -> Unit,
    private val onExpired: () -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var endTimeMs: Long = 0L

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (endTimeMs <= 0L) return
            val remMs = endTimeMs - System.currentTimeMillis()
            if (remMs <= 0L) {
                endTimeMs = 0L
                onTick(0)
                onExpired()
                return
            }
            val mins = ceil(remMs / 60_000.0).toInt().coerceAtLeast(1)
            onTick(mins)
            handler.postDelayed(this, 15_000L)
        }
    }

    fun isActive(): Boolean = endTimeMs > System.currentTimeMillis()

    fun remainingMinutes(): Int {
        if (endTimeMs <= 0L) return 0
        val remMs = endTimeMs - System.currentTimeMillis()
        if (remMs <= 0L) return 0
        return ceil(remMs / 60_000.0).toInt().coerceAtLeast(1)
    }

    fun setTimerMinutes(minutes: Int) {
        handler.removeCallbacks(tickRunnable)
        if (minutes <= 0) {
            endTimeMs = 0L
            onTick(0)
            return
        }
        endTimeMs = System.currentTimeMillis() + minutes * 60_000L
        onTick(minutes)
        handler.postDelayed(tickRunnable, 15_000L)
    }

    fun cycleNextPreset(): Int {
        val cur = remainingMinutes()
        val next = nextPresetMinutes(cur)
        setTimerMinutes(next)
        return next
    }

    fun release() {
        endTimeMs = 0L
        handler.removeCallbacks(tickRunnable)
    }

    companion object {
        val PRESET_MINUTES = listOf(0, 15, 30, 45, 60, 90, 120)

        fun nextPresetMinutes(currentRemaining: Int): Int {
            if (currentRemaining <= 0) return PRESET_MINUTES[1]
            for (p in PRESET_MINUTES) {
                if (p > currentRemaining) return p
            }
            return 0
        }

        fun formatLabel(minutes: Int): String =
            if (minutes <= 0) "Off" else "${minutes}m"
    }
}
