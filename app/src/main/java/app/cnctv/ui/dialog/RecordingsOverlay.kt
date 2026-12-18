package app.cnctv.ui.dialog

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.cnctv.R
import app.cnctv.data.model.SavedRecording
import app.cnctv.data.model.ScheduledRecording
import app.cnctv.player.RecordingsRepository
import app.cnctv.player.ScheduledRecordingManager
import app.cnctv.ui.AccentStyler
import app.cnctv.ui.adapter.SimplePillAdapter
import app.cnctv.ui.adapter.SimplePillItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecordingsOverlay(
    private val context: Context,
    private val rootView: View,
    private val recordingsRepo: RecordingsRepository,
    private val scheduleManager: ScheduledRecordingManager,
    private val onPlayRecording: (SavedRecording) -> Unit,
    private val onRequestQuickSchedule: () -> Unit,
    private val onToast: (String) -> Unit,
    private val onClose: () -> Unit
) {

    private val backBtn: ImageView = rootView.findViewById(R.id.recordingsBackBtn)
    private val summaryText: TextView = rootView.findViewById(R.id.recordingsSummaryText)
    private val btnSchedule: TextView = rootView.findViewById(R.id.btnRecordingsSchedule)
    private val recycler: RecyclerView = rootView.findViewById(R.id.recordingsRecyclerView)

    private var savedList: List<SavedRecording> = emptyList()
    private var scheduledList: List<ScheduledRecording> = emptyList()
    private val dateFormat = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault())

    private val adapter = SimplePillAdapter(
        onItemClick = { item -> handleItemClick(item) },
        onItemLongClick = { item -> handleItemLongClick(item) }
    )

    init {
        recycler.layoutManager = LinearLayoutManager(context)
        recycler.itemAnimator = null
        recycler.adapter = adapter
        backBtn.setOnClickListener { handleBack() }
        btnSchedule.setOnClickListener { onRequestQuickSchedule() }
    }

    fun applyAccent(color: Int) {
        adapter.setAccentColor(color)
        val d = context.resources.displayMetrics.density
        backBtn.background = AccentStyler.pillBackground(color, 14f * d)
        btnSchedule.background = AccentStyler.pillBackground(color, 16f * d, Color.parseColor("#26FFFFFF"))
        btnSchedule.setTextColor(AccentStyler.pillTextColor(color))
    }

    fun isVisible(): Boolean = rootView.visibility == View.VISIBLE

    fun show() {
        rootView.visibility = View.VISIBLE
        refresh()
        recycler.post {
            val first = recycler.findViewHolderForAdapterPosition(0)?.itemView
            if (first != null) first.requestFocus() else btnSchedule.requestFocus()
        }
    }

    fun hide() {
        rootView.visibility = View.GONE
    }

    fun handleBack(): Boolean {
        if (!isVisible()) return false
        hide()
        onClose()
        return true
    }

    fun refresh() {
        savedList = recordingsRepo.listRecordings()
        scheduledList = scheduleManager.getSchedules()
        val totalBytes = savedList.sumOf { it.sizeBytes }
        summaryText.text =
            "${savedList.size} saved (${RecordingsRepository.formatFileSize(totalBytes)}) · ${scheduledList.size} scheduled · OK: Play · Long-press: Manage"

        val items = ArrayList<SimplePillItem>()
        for (s in scheduledList) {
            val whenStr = dateFormat.format(Date(s.startMs))
            items.add(
                SimplePillItem(
                    id = "sched:${s.id}",
                    title = "⏱ ${s.programTitle} (${s.channelName})",
                    value = "$whenStr · ${s.durationMinutes}m [${s.status}]"
                )
            )
        }
        for (r in savedList) {
            val dateStr = dateFormat.format(Date(r.modifiedMs))
            val sizeStr = RecordingsRepository.formatFileSize(r.sizeBytes)
            val resumeTag = if (r.resumePositionMs > 5_000L) " · Resume ${r.resumePositionMs / 60_000L}m" else ""
            items.add(
                SimplePillItem(
                    id = "rec:${r.id}",
                    title = r.displayName,
                    value = "$sizeStr · $dateStr$resumeTag"
                )
            )
        }
        if (items.isEmpty()) {
            items.add(
                SimplePillItem(
                    id = "empty",
                    title = "No recordings yet",
                    value = "Press Record in the banner or + Schedule Timer"
                )
            )
        }
        adapter.submitList(items)
    }

    private fun handleItemClick(item: SimplePillItem) {
        when {
            item.id.startsWith("rec:") -> {
                val id = item.id.removePrefix("rec:")
                val rec = savedList.firstOrNull { it.id == id } ?: return
                hide()
                onPlayRecording(rec)
            }
            item.id.startsWith("sched:") -> {
                val id = item.id.removePrefix("sched:")
                val sched = scheduledList.firstOrNull { it.id == id } ?: return
                AlertDialog.Builder(context)
                    .setTitle(sched.programTitle)
                    .setMessage("Channel: ${sched.channelName}\nStarts: ${dateFormat.format(Date(sched.startMs))}\nDuration: ${sched.durationMinutes}m (Pre: ${sched.preRollMinutes}m, Post: ${sched.postRollMinutes}m)")
                    .setPositiveButton("Cancel Timer") { _, _ ->
                        scheduleManager.cancelSchedule(sched.id)
                        onToast("Scheduled recording cancelled")
                        refresh()
                    }
                    .setNegativeButton("Close", null)
                    .show()
            }
        }
    }

    private fun handleItemLongClick(item: SimplePillItem): Boolean {
        if (!item.id.startsWith("rec:")) return false
        val id = item.id.removePrefix("rec:")
        val rec = savedList.firstOrNull { it.id == id } ?: return false

        AlertDialog.Builder(context)
            .setTitle(rec.displayName)
            .setItems(arrayOf("Play / Resume", "Rename", "Delete")) { _, which ->
                when (which) {
                    0 -> {
                        hide()
                        onPlayRecording(rec)
                    }
                    1 -> showRenameDialog(rec)
                    2 -> {
                        if (recordingsRepo.deleteRecording(rec)) {
                            onToast("Deleted ${rec.displayName}")
                            refresh()
                        } else {
                            onToast("Unable to delete recording")
                        }
                    }
                }
            }
            .show()
        return true
    }

    private fun showRenameDialog(rec: SavedRecording) {
        val input = EditText(context).apply {
            setText(rec.displayName.substringBeforeLast('.'))
            inputType = InputType.TYPE_CLASS_TEXT
            setPadding(36, 24, 36, 24)
        }
        AlertDialog.Builder(context)
            .setTitle("Rename Recording")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val ok = recordingsRepo.renameRecording(rec, input.text.toString())
                onToast(if (ok) "Recording renamed" else "Rename failed")
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
