package app.cnctv.ui.controller

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.widget.EditText
import app.cnctv.data.model.Channel
import app.cnctv.data.prefs.ParentalControlManager
import app.cnctv.data.prefs.SettingsStore

class ChannelOptionsController(
    private val context: Context,
    private val settings: SettingsStore,
    private val parental: ParentalControlManager,
    private val onFavouriteToggled: (Channel, Boolean) -> Unit,
    private val onChannelsModified: () -> Unit,
    private val onScheduleChannel: (Channel) -> Unit,
    private val onCheckStreamHealth: (Channel) -> Unit,
    private val onRequirePinSetup: (onReady: () -> Unit) -> Unit,
    private val onToast: (String) -> Unit
) {
    fun showOptionsFor(channel: Channel) {
        val isFav = channel.normalizedName in settings.favourites
        val isLocked = channel.normalizedName in settings.lockedChannels
        val items = arrayOf(
            if (isFav) "Remove from My Favourites" else "Add to My Favourites",
            "Add / Remove Custom Group",
            "Set Custom Channel Number (#${channel.number})",
            "Hide Channel",
            if (isLocked) "Unlock Channel (Parental)" else "Lock Channel with PIN",
            "Schedule DVR Recording",
            "Check Stream Health"
        )
        AlertDialog.Builder(context)
            .setTitle("${channel.number}. ${channel.name}")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> onFavouriteToggled(channel, settings.toggleFavourite(channel.normalizedName))
                    1 -> showCustomGroupPicker(channel)
                    2 -> showRenumberDialog(channel)
                    3 -> {
                        settings.toggleChannelHidden(channel.normalizedName)
                        onChannelsModified()
                        onToast("Hidden ${channel.name} (restore in Settings)")
                    }
                    4 -> {
                        if (!parental.isPinConfigured()) {
                            onRequirePinSetup {
                                val locked = parental.toggleChannelLock(channel.normalizedName)
                                onToast(if (locked) "Locked ${channel.name}" else "Unlocked ${channel.name}")
                            }
                        } else {
                            val locked = parental.toggleChannelLock(channel.normalizedName)
                            onToast(if (locked) "Locked ${channel.name}" else "Unlocked ${channel.name}")
                        }
                    }
                    5 -> onScheduleChannel(channel)
                    6 -> onCheckStreamHealth(channel)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCustomGroupPicker(channel: Channel) {
        val groups = settings.customGroups.keys.toList()
        val labels = ArrayList<String>(groups.size + 1)
        for (g in groups) {
            val inGroup = settings.customGroups[g]?.contains(channel.normalizedName) == true
            labels.add(if (inGroup) "✓ $g" else "   $g")
        }
        labels.add("+ Create New Group")
        AlertDialog.Builder(context)
            .setTitle("Custom Groups · ${channel.name}")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == groups.size) showCreateGroupDialog(channel)
                else {
                    val gName = groups[which]
                    val added = settings.toggleChannelInGroup(gName, channel.normalizedName)
                    onChannelsModified()
                    onToast(if (added) "Added to '$gName'" else "Removed from '$gName'")
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showCreateGroupDialog(channel: Channel) {
        val input = EditText(context).apply {
            hint = "Group name (e.g. Match Day)"
            inputType = InputType.TYPE_CLASS_TEXT
            setPadding(36, 24, 36, 24)
        }
        AlertDialog.Builder(context)
            .setTitle("New Custom Group")
            .setView(input)
            .setPositiveButton("Create") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    settings.toggleChannelInGroup(name, channel.normalizedName)
                    onChannelsModified()
                    onToast("Created '$name' with ${channel.name}")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRenumberDialog(channel: Channel) {
        val input = EditText(context).apply {
            setText(channel.number.toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            setPadding(36, 24, 36, 24)
        }
        AlertDialog.Builder(context)
            .setTitle("Custom Number (1–9999)")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val num = input.text.toString().trim().toIntOrNull()
                if (num != null && num in 1..9999) {
                    settings.setCustomChannelNumber(channel.normalizedName, num)
                    onChannelsModified()
                    onToast("${channel.name} set to #$num")
                } else onToast("Enter a number between 1 and 9999")
            }
            .setNeutralButton("Reset Default") { _, _ ->
                settings.setCustomChannelNumber(channel.normalizedName, null)
                onChannelsModified()
                onToast("Restored default number for ${channel.name}")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
