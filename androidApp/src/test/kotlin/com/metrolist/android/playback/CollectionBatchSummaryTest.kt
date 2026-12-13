package com.metrolist.android.playback

import com.metrolist.shared.model.SongItem
import org.junit.Assert.assertEquals
import org.junit.Test

class CollectionBatchSummaryTest {
    private fun request(id: String, state: DownloadQueueState, bytes: Long = 0, total: Long? = null) =
        DownloadRequest(
            song = SongItem(id, id, null, emptyList(), null),
            state = state,
            enqueuedAt = 0,
            downloadedBytes = bytes,
            totalBytes = total,
        )

    @Test
    fun countsAllStatesAndPartialTransfer() {
        val summary = summarizeCollectionBatch(
            setOf("done", "running", "queued", "paused", "failed", "cancelled", "missing"),
            listOf(
                request("running", DownloadQueueState.RUNNING, 50, 100),
                request("queued", DownloadQueueState.QUEUED),
                request("paused", DownloadQueueState.PAUSED),
                request("failed", DownloadQueueState.PREVIOUSLY_FAILED),
                request("cancelled", DownloadQueueState.CANCELLED),
                request("unrelated", DownloadQueueState.RUNNING, 90, 100),
            ),
            setOf("done"),
        )
        assertEquals(7, summary.total)
        assertEquals(1, summary.completed)
        assertEquals(1, summary.running)
        assertEquals(1, summary.queued)
        assertEquals(1, summary.paused)
        assertEquals(1, summary.failed)
        assertEquals(1, summary.cancelled)
        assertEquals(1, summary.missing)
        assertEquals(1.5f / 7, summary.progress, 0.001f)
    }

    @Test
    fun completedTracksRemainVisibleAfterQueueCleanupAndRemovalIsReflected() {
        val ids = setOf("a", "b")
        assertEquals(1f, summarizeCollectionBatch(ids, emptyList(), ids).progress, 0f)
        val removed = summarizeCollectionBatch(ids, emptyList(), setOf("a"))
        assertEquals(1, removed.completed)
        assertEquals(1, removed.missing)
        assertEquals(0.5f, removed.progress, 0f)
    }

    @Test
    fun unknownTransferSizeDoesNotInventProgress() {
        val summary = summarizeCollectionBatch(
            setOf("a"),
            listOf(request("a", DownloadQueueState.RUNNING, 100)),
            emptySet(),
        )
        assertEquals(1, summary.running)
        assertEquals(0f, summary.progress, 0f)
    }
}
