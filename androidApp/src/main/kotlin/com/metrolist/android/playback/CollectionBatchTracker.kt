package com.metrolist.android.playback

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class CollectionBatch(
    val key: String,
    val title: String,
    val songIds: Set<String> = emptySet(),
    val preparing: Boolean = true,
    val resolved: Int = 0,
    val totalItems: Int = 0,
    val error: Boolean = false,
)

/** Keep the last requested batch for each collection, including across app restarts. */
internal class CollectionBatchTracker(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("collection_batch_status", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val state =
        MutableStateFlow(
            runCatching {
                json.decodeFromString<List<CollectionBatch>>(preferences.getString("batches", "[]") ?: "[]")
            }.getOrDefault(emptyList()).map { batch ->
                if (batch.preparing) batch.copy(preparing = false, error = true) else batch
            },
        )
    val batches = state.asStateFlow()

    @Synchronized
    fun begin(key: String, title: String): Boolean {
        if (state.value.any { it.key == key && it.preparing }) return false
        save(listOf(CollectionBatch(key, title)) + state.value.filterNot { it.key == key })
        return true
    }

    @Synchronized
    fun progress(key: String, resolved: Int, total: Int) {
        change(key) { it.copy(resolved = resolved, totalItems = total) }
    }

    @Synchronized
    fun target(key: String, ids: Set<String>) {
        change(key) { it.copy(songIds = ids) }
    }

    @Synchronized
    fun finish(key: String, error: Boolean = false) {
        change(key) { it.copy(preparing = false, error = error) }
    }

    private fun change(key: String, transform: (CollectionBatch) -> CollectionBatch) {
        save(state.value.map { if (it.key == key) transform(it) else it })
    }

    private fun save(batches: List<CollectionBatch>) {
        state.value = batches
        preferences.edit().putString("batches", json.encodeToString(batches)).apply()
    }
}

internal data class CollectionBatchSummary(
    val total: Int,
    val completed: Int,
    val queued: Int,
    val running: Int,
    val paused: Int,
    val failed: Int,
    val cancelled: Int,
    val missing: Int,
    val progress: Float,
)

internal fun summarizeCollectionBatch(
    ids: Set<String>,
    requests: List<DownloadRequest>,
    downloadedIds: Set<String>,
): CollectionBatchSummary {
    val byId = requests.associateBy { it.song.id }
    val completed = ids.count { it in downloadedIds }
    val remaining = ids.filterNot { it in downloadedIds }
    fun count(vararg states: DownloadQueueState): Int = remaining.count { byId[it]?.state in states }
    val queued = count(DownloadQueueState.QUEUED)
    val running = count(DownloadQueueState.RUNNING)
    val paused = count(DownloadQueueState.PAUSED)
    val failed = count(DownloadQueueState.FAILED, DownloadQueueState.PREVIOUSLY_FAILED)
    val cancelled = count(DownloadQueueState.CANCELLED)
    val partial =
        remaining.sumOf { id ->
            val request = byId[id]
            if (request?.state == DownloadQueueState.RUNNING) {
                request.totalBytes?.takeIf { it > 0 }?.let { (request.downloadedBytes.toDouble() / it).coerceIn(0.0, 1.0) } ?: 0.0
            } else {
                0.0
            }
        }
    return CollectionBatchSummary(
        total = ids.size,
        completed = completed,
        queued = queued,
        running = running,
        paused = paused,
        failed = failed,
        cancelled = cancelled,
        missing = ids.size - completed - queued - running - paused - failed - cancelled,
        progress = if (ids.isEmpty()) 0f else ((completed + partial) / ids.size).toFloat(),
    )
}
