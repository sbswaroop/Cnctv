package app.cnctv.player

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import app.cnctv.data.model.SavedRecording
import app.cnctv.data.prefs.SettingsStore
import java.io.File

class RecordingsRepository(
    private val context: Context,
    private val settings: SettingsStore
) {

    fun listRecordings(): List<SavedRecording> {
        val result = ArrayList<SavedRecording>()
        val seenKeys = HashSet<String>()

        // 1. Custom SAF external/USB/network folder if configured
        val treeStr = settings.recordingTreeUri
        if (treeStr.isNotBlank()) {
            querySafTree(Uri.parse(treeStr), result, seenKeys)
        }

        // 2. MediaStore Movies/cnc_tv (API 29+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            queryMediaStore(result, seenKeys)
        }

        // 3. Direct filesystem directories (Public Movies/cnc_tv & App external Movies/cnc_tv)
        val dirs = buildList {
            try {
                @Suppress("DEPRECATION")
                add(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "cnc_tv"))
            } catch (_: Exception) {
            }
            add(File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir, "cnc_tv"))
        }
        for (dir in dirs) {
            if (!dir.exists() || !dir.isDirectory) continue
            dir.listFiles()?.forEach { f ->
                if (!f.isFile) return@forEach
                val lower = f.name.lowercase()
                if (!lower.endsWith(".mp4") && !lower.endsWith(".ts") && !lower.endsWith(".mkv")) return@forEach
                val key = "${f.name}:${f.length()}"
                if (seenKeys.add(key)) {
                    val uriStr = f.absolutePath
                    result.add(
                        SavedRecording(
                            id = uriStr,
                            displayName = f.name,
                            uriString = uriStr,
                            filePath = f.absolutePath,
                            sizeBytes = f.length(),
                            modifiedMs = f.lastModified(),
                            resumePositionMs = settings.getRecordingResumePosition(uriStr)
                        )
                    )
                }
            }
        }

        result.sortByDescending { it.modifiedMs }
        return result
    }

    fun renameRecording(rec: SavedRecording, rawNewName: String): Boolean {
        val cleaned = rawNewName.trim().replace(Regex("[^a-zA-Z0-9._ -]"), "_")
        if (cleaned.isEmpty()) return false
        val ext = rec.displayName.substringAfterLast('.', "mp4")
        val finalName = if (cleaned.contains('.')) cleaned else "$cleaned.$ext"

        return try {
            if (rec.filePath != null) {
                val src = File(rec.filePath)
                val dst = File(src.parentFile, finalName)
                src.renameTo(dst)
            } else {
                val uri = Uri.parse(rec.uriString)
                if (DocumentsContract.isDocumentUri(context, uri)) {
                    DocumentsContract.renameDocument(context.contentResolver, uri, finalName) != null
                } else {
                    val values = ContentValues().apply {
                        put(MediaStore.Video.Media.DISPLAY_NAME, finalName)
                    }
                    context.contentResolver.update(uri, values, null, null) > 0
                }
            }
        } catch (_: Exception) {
            false
        }
    }

    fun deleteRecording(rec: SavedRecording): Boolean {
        return try {
            val ok = if (rec.filePath != null) {
                File(rec.filePath).delete()
            } else {
                val uri = Uri.parse(rec.uriString)
                if (DocumentsContract.isDocumentUri(context, uri)) {
                    DocumentsContract.deleteDocument(context.contentResolver, uri)
                } else {
                    context.contentResolver.delete(uri, null, null) > 0
                }
            }
            if (ok) {
                settings.setRecordingResumePosition(rec.uriString, 0L)
            }
            ok
        } catch (_: Exception) {
            false
        }
    }

    fun enforceStorageQuota(maxGb: Int): Int {
        if (maxGb <= 0) return 0
        val maxBytes = maxGb.toLong() * 1024L * 1024L * 1024L
        val all = listRecordings()
        val toDelete = selectOldestToPrune(all, maxBytes)
        var deleted = 0
        for (rec in toDelete) {
            if (deleteRecording(rec)) deleted++
        }
        return deleted
    }

    private fun queryMediaStore(out: MutableList<SavedRecording>, seenKeys: MutableSet<String>) {
        try {
            val projection = arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.DATE_MODIFIED,
                MediaStore.Video.Media.RELATIVE_PATH
            )
            val selection = "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?"
            val args = arrayOf("%cnc_tv%")
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                args,
                "${MediaStore.Video.Media.DATE_MODIFIED} DESC"
            )?.use { c ->
                val idIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val modIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)
                while (c.moveToNext()) {
                    val id = c.getLong(idIdx)
                    val name = c.getString(nameIdx) ?: continue
                    val size = c.getLong(sizeIdx)
                    val modMs = c.getLong(modIdx) * 1000L
                    val key = "$name:$size"
                    if (seenKeys.add(key)) {
                        val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                        val uriStr = uri.toString()
                        out.add(
                            SavedRecording(
                                id = uriStr,
                                displayName = name,
                                uriString = uriStr,
                                filePath = null,
                                sizeBytes = size,
                                modifiedMs = modMs,
                                resumePositionMs = settings.getRecordingResumePosition(uriStr)
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun querySafTree(treeUri: Uri, out: MutableList<SavedRecording>, seenKeys: MutableSet<String>) {
        try {
            val parentId = DocumentsContract.getTreeDocumentId(treeUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            )
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                val idIdx = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val sizeIdx = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
                val modIdx = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                while (c.moveToNext()) {
                    val docId = c.getString(idIdx) ?: continue
                    val name = c.getString(nameIdx) ?: continue
                    val lower = name.lowercase()
                    if (!lower.endsWith(".mp4") && !lower.endsWith(".ts") && !lower.endsWith(".mkv")) continue
                    val size = c.getLong(sizeIdx)
                    val modMs = c.getLong(modIdx)
                    val key = "$name:$size"
                    if (seenKeys.add(key)) {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        val uriStr = docUri.toString()
                        out.add(
                            SavedRecording(
                                id = uriStr,
                                displayName = name,
                                uriString = uriStr,
                                filePath = null,
                                sizeBytes = size,
                                modifiedMs = modMs,
                                resumePositionMs = settings.getRecordingResumePosition(uriStr)
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        fun selectOldestToPrune(recordings: List<SavedRecording>, maxBytes: Long): List<SavedRecording> {
            if (maxBytes <= 0L) return emptyList()
            var total = recordings.sumOf { it.sizeBytes }
            if (total <= maxBytes) return emptyList()
            val sortedOldest = recordings.sortedBy { it.modifiedMs }
            val toDelete = ArrayList<SavedRecording>()
            for (rec in sortedOldest) {
                if (total <= maxBytes) break
                toDelete.add(rec)
                total -= rec.sizeBytes
            }
            return toDelete
        }

        fun formatFileSize(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format(java.util.Locale.US, "%.1f MB", mb)
            return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
        }
    }
}
