package app.cnctv.ui.controller

import android.view.KeyEvent

class KeyEventController(
    private val isSetupOrPinVisible: () -> Boolean,
    private val isMultiViewVisible: () -> Boolean,
    private val isSearchMode: () -> Boolean,
    private val isFullscreen: () -> Boolean,
    private val isBanner: () -> Boolean,
    private val isTvGuide: () -> Boolean,
    private val hasPendingDigits: () -> Boolean,
    private val isPaused: () -> Boolean,
    private val onDigit: (Int) -> Unit,
    private val onCommitDigits: () -> Unit,
    private val onMultiViewCycle: (Int) -> Unit,
    private val onZapBy: (Int) -> Unit,
    private val onTimeshiftSeek: (Long) -> Unit,
    private val onOpenNumPad: () -> Unit,
    private val onVoiceSearch: () -> Unit,
    private val onToggleTvGuide: () -> Unit,
    private val onTogglePlayPause: () -> Unit,
    private val onShowBanner: () -> Unit,
    private val onShowTvGuide: () -> Unit
) {
    fun handleKeyDown(keyCode: Int): Boolean {
        if (isSetupOrPinVisible()) return false
        if (!isSearchMode() && (isFullscreen() || isBanner())) {
            val digit = keyCodeToDigit(keyCode)
            if (digit >= 0) { onDigit(digit); return true }
            if (hasPendingDigits() && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                onCommitDigits(); return true
            }
        }
        if (isMultiViewVisible()) {
            return when (keyCode) {
                KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { onMultiViewCycle(+1); true }
                KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { onMultiViewCycle(-1); true }
                else -> false
            }
        }
        when (keyCode) {
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { onZapBy(+1); return true }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { onZapBy(-1); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { onTimeshiftSeek(-15_000L); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { onTimeshiftSeek(+15_000L); return true }
            KeyEvent.KEYCODE_TV_NUMBER_ENTRY -> { onOpenNumPad(); return true }
            KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_VOICE_ASSIST -> { onVoiceSearch(); return true }
            KeyEvent.KEYCODE_MENU -> { onToggleTvGuide(); return true }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { onTogglePlayPause(); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (!isPaused()) onTogglePlayPause() else onShowBanner(); return true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (isPaused()) onTogglePlayPause() else onShowBanner(); return true }
        }
        if (isFullscreen()) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { onShowBanner(); return true }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> { onShowTvGuide(); return true }
            }
        }
        return false
    }

    companion object {
        fun keyCodeToDigit(keyCode: Int): Int = when (keyCode) {
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> 0
            KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_NUMPAD_1 -> 1
            KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_2 -> 2
            KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_NUMPAD_3 -> 3
            KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_NUMPAD_4 -> 4
            KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_NUMPAD_5 -> 5
            KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_NUMPAD_6 -> 6
            KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_NUMPAD_7 -> 7
            KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_NUMPAD_8 -> 8
            KeyEvent.KEYCODE_9, KeyEvent.KEYCODE_NUMPAD_9 -> 9
            else -> -1
        }
    }
}
