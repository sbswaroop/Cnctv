package app.cnctv.player

import app.cnctv.data.model.SavedRecording
import app.cnctv.data.model.ScheduledRecording
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DvrEnhancementsTest {

    @Test
    fun scheduled_recording_computes_effective_pre_and_post_roll_window() {
        val start = 1_700_000_000_000L
        val sched = ScheduledRecording(
            id = "star plus@$start",
            channelNormalizedName = "star plus",
            channelName = "Star Plus",
            programTitle = "Evening News",
            startMs = start,
            durationMinutes = 30,
            preRollMinutes = 2,
            postRollMinutes = 5
        )
        assertEquals(start - 2 * 60_000L, sched.effectiveStartMs)
        assertEquals(start + 35 * 60_000L, sched.effectiveEndMs)
    }

    @Test
    fun storage_quota_prunes_oldest_recordings_first_until_under_limit() {
        val recs = listOf(
            SavedRecording("3", "newest.mp4", "u3", null, 400L, modifiedMs = 3000L),
            SavedRecording("1", "oldest.mp4", "u1", null, 500L, modifiedMs = 1000L),
            SavedRecording("2", "middle.mp4", "u2", null, 400L, modifiedMs = 2000L)
        )
        // Total = 1300 bytes, limit = 800 bytes -> must prune oldest (500), remaining = 800 <= 800
        val pruned = RecordingsRepository.selectOldestToPrune(recs, maxBytes = 800L)
        assertEquals(listOf("1"), pruned.map { it.id })

        // Limit = 500 bytes -> must prune oldest (500) and middle (400), remaining = 400 <= 500
        val prunedMore = RecordingsRepository.selectOldestToPrune(recs, maxBytes = 500L)
        assertEquals(listOf("1", "2"), prunedMore.map { it.id })

        // Unlimited (0) -> prunes nothing
        assertTrue(RecordingsRepository.selectOldestToPrune(recs, maxBytes = 0L).isEmpty())
    }

    @Test
    fun formats_file_sizes_human_readably() {
        assertEquals("512 B", RecordingsRepository.formatFileSize(512L))
        assertEquals("2.0 KB", RecordingsRepository.formatFileSize(2048L))
        assertEquals("1.5 MB", RecordingsRepository.formatFileSize(1572864L))
    }
}
