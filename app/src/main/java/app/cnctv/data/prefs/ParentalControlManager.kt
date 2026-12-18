package app.cnctv.data.prefs

import app.cnctv.data.model.Channel
import java.security.MessageDigest

class ParentalControlManager(private val settings: SettingsStore) {

    private var sessionUnlocked: Boolean = false

    fun isPinConfigured(): Boolean = settings.parentalPinHash.isNotBlank()
    fun isSessionUnlocked(): Boolean = sessionUnlocked
    fun lockSession() { sessionUnlocked = false }

    fun setPin(rawPin: String): Boolean {
        val cleaned = rawPin.trim()
        if (cleaned.length != 4 || !cleaned.all { it.isDigit() }) return false
        settings.parentalPinHash = hashPin(cleaned)
        sessionUnlocked = true
        return true
    }

    fun clearPin() {
        settings.parentalPinHash = ""
        settings.lockedCategories = emptySet()
        settings.lockedChannels = emptySet()
        settings.lockSettingsWithPin = false
        sessionUnlocked = false
    }

    fun verifyPin(rawPin: String): Boolean {
        if (!isPinConfigured()) return true
        val ok = hashPin(rawPin.trim()) == settings.parentalPinHash
        if (ok) sessionUnlocked = true
        return ok
    }

    fun isChannelLocked(channel: Channel): Boolean {
        if (!isPinConfigured() || sessionUnlocked) return false
        if (channel.normalizedName in settings.lockedChannels) return true
        if (channel.category in settings.lockedCategories) return true
        return false
    }

    fun isCategoryLocked(category: String): Boolean {
        if (!isPinConfigured() || sessionUnlocked) return false
        return category in settings.lockedCategories
    }

    fun isSettingsLocked(): Boolean {
        if (!isPinConfigured() || sessionUnlocked) return false
        return settings.lockSettingsWithPin
    }

    fun toggleChannelLock(normalizedName: String): Boolean {
        val set = settings.lockedChannels.toMutableSet()
        val locked = if (set.contains(normalizedName)) { set.remove(normalizedName); false } else { set.add(normalizedName); true }
        settings.lockedChannels = set
        return locked
    }

    fun toggleCategoryLock(category: String): Boolean {
        val set = settings.lockedCategories.toMutableSet()
        val locked = if (set.contains(category)) { set.remove(category); false } else { set.add(category); true }
        settings.lockedCategories = set
        return locked
    }

    companion object {
        fun hashPin(pin: String): String {
            val bytes = MessageDigest.getInstance("SHA-256")
                .digest("cnctv_pin_v1:$pin".toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
