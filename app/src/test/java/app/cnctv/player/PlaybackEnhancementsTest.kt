package app.cnctv.player

import app.cnctv.data.model.TimeshiftPreset
import app.cnctv.ui.controller.SleepTimerController
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackEnhancementsTest {

    @Test
    fun backoff_delay_grows_exponentially_and_caps_at_32s() {
        assertEquals(2_000L, TvPlayerManager.computeBackoffDelayMs(0))
        assertEquals(4_000L, TvPlayerManager.computeBackoffDelayMs(1))
        assertEquals(8_000L, TvPlayerManager.computeBackoffDelayMs(2))
        assertEquals(16_000L, TvPlayerManager.computeBackoffDelayMs(3))
        assertEquals(32_000L, TvPlayerManager.computeBackoffDelayMs(4))
        assertEquals(32_000L, TvPlayerManager.computeBackoffDelayMs(10))
    }

    @Test
    fun timeshift_presets_resolve_and_default_to_five_minutes() {
        assertEquals(0, TimeshiftPreset.OFF.backBufferMs)
        assertEquals(300_000, TimeshiftPreset.fromName(null).backBufferMs)
        assertEquals(900_000, TimeshiftPreset.fromName("FIFTEEN_MIN").backBufferMs)
        assertEquals(1_800_000, TimeshiftPreset.fromName("THIRTY_MIN").backBufferMs)
    }

    @Test
    fun sleep_timer_cycles_presets_and_wraps_to_off() {
        assertEquals(15, SleepTimerController.nextPresetMinutes(0))
        assertEquals(30, SleepTimerController.nextPresetMinutes(15))
        assertEquals(45, SleepTimerController.nextPresetMinutes(30))
        assertEquals(60, SleepTimerController.nextPresetMinutes(45))
        assertEquals(90, SleepTimerController.nextPresetMinutes(60))
        assertEquals(120, SleepTimerController.nextPresetMinutes(90))
        assertEquals(0, SleepTimerController.nextPresetMinutes(120))
        assertEquals("Off", SleepTimerController.formatLabel(0))
        assertEquals("45m", SleepTimerController.formatLabel(45))
    }
}
