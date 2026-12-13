package com.metrolist.android.ui.menu

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.metrolist.android.playback.SongDownloadManager
import com.metrolist.android.ui.download.rememberDownloadPermissionGate
import com.metrolist.shared.api.playlistSongs
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.action_download
import com.metrolist.shared.generated.resources.add_to_playlist
import com.metrolist.shared.generated.resources.add_to_queue
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.collection_select
import com.metrolist.shared.generated.resources.deselect_all
import com.metrolist.shared.generated.resources.error_occurred
import com.metrolist.shared.generated.resources.loading
import com.metrolist.shared.generated.resources.play_next
import com.metrolist.shared.generated.resources.queued_downloads
import com.metrolist.shared.generated.resources.select_all
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.state.GlobalYouTubeRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

internal fun collectionItems(items: List<YTItem>): List<YTItem> =
    items
        .filter { it is SongItem || it is AlbumItem || it is ArtistItem || it is PlaylistItem }
        .distinctBy { it::class to it.id }

/** Resolve selected collections before enqueueing; don't silently drop a failed album or playlist. */
internal suspend fun resolveCollectionSongs(
    items: List<YTItem>,
    onProgress: (Int, Int) -> Unit = { _, _ -> },
): List<SongItem> {
    val repository = GlobalYouTubeRepository.instance
    val songs = mutableListOf<SongItem>()
    val collections = collectionItems(items)
    onProgress(0, collections.size)
    for ((index, item) in collections.withIndex()) {
        when (item) {
            is SongItem -> songs += item
            is AlbumItem -> {
                val album = checkNotNull(repository.getAlbum(item.id, loadAllPages = true))
                check(album.playlistPage?.hasMore != true && album.playlistPage?.isOffline != true)
                songs += album.songs
            }

            is ArtistItem -> songs += resolveCollectionSongs(repository.getArtistCatalogItems(item.id))
            is PlaylistItem -> {
                songs += repository.getPlaylistResult(item.id, allowOfflineFallback = false).getOrThrow().playlistSongs()
            }

            else -> Unit
        }
        onProgress(index + 1, collections.size)
    }
    return songs.filterNot { it.isUnavailable || it.isLocal }.distinctBy { it.id }
}

@Composable
internal fun rememberCollectionBatchAction(key: String, title: String): (suspend () -> List<YTItem>, ((List<SongItem>) -> Unit)?) -> Unit {
    val context = LocalContext.current
    val scope = LocalLifecycleOwner.current.lifecycleScope
    val manager: SongDownloadManager = koinInject()
    val permission = rememberDownloadPermissionGate()
    val error = stringResource(Res.string.error_occurred)
    return { load, action ->
        val run: () -> Unit = run@{
            if (action == null && !manager.collectionBatches.begin(key, title)) return@run
            scope.launch {
                try {
                    val songs = resolveCollectionSongs(load()) { done, total ->
                        if (action == null) manager.collectionBatches.progress(key, done, total)
                    }
                    if (action == null) {
                        manager.collectionBatches.target(key, songs.mapTo(mutableSetOf()) { it.id })
                        val count = manager.downloadAll(songs)
                        manager.collectionBatches.finish(key, error = songs.isEmpty())
                        Toast.makeText(context, getPluralString(Res.plurals.queued_downloads, count, count), Toast.LENGTH_SHORT).show()
                    } else {
                        action(songs)
                    }
                } catch (e: CancellationException) {
                    if (action == null) manager.collectionBatches.finish(key, error = true)
                    throw e
                } catch (_: Exception) {
                    if (action == null) manager.collectionBatches.finish(key, error = true)
                    Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                }
            }
        }
        if (action == null) permission(run) else run()
    }
}

@Composable
internal fun CollectionBatchDialog(
    load: suspend () -> List<YTItem>,
    onDismiss: () -> Unit,
    runBatch: (suspend () -> List<YTItem>, ((List<SongItem>) -> Unit)?) -> Unit,
    onAddToQueue: ((List<SongItem>) -> Unit)? = null,
    onPlayNext: ((List<SongItem>) -> Unit)? = null,
    onAddToPlaylist: ((List<SongItem>) -> Unit)? = null,
) {
    var entries by remember { mutableStateOf<List<YTItem>?>(null) }
    var selected by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        try {
            entries = collectionItems(load())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    val items = entries.orEmpty()
    val allSelected = items.isNotEmpty() && selected.size == items.size
    fun perform(action: ((List<SongItem>) -> Unit)? = null) {
        val snapshot = items.filterIndexed { index, _ -> index in selected }
        runBatch({ snapshot }, action)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.collection_select) + " (${selected.size}/${items.size})") },
        text = {
            Column {
                if (failed) {
                    Text(stringResource(Res.string.error_occurred))
                } else if (entries == null) {
                    Text(stringResource(Res.string.loading))
                } else {
                    TextButton(
                        enabled = items.isNotEmpty(),
                        onClick = { selected = if (allSelected) emptySet() else items.indices.toSet() },
                    ) {
                        Text(stringResource(if (allSelected) Res.string.deselect_all else Res.string.select_all))
                    }
                    LazyColumn(Modifier.heightIn(max = 280.dp)) {
                        items(items.size) { index ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = index in selected,
                                    onCheckedChange = { checked ->
                                        selected = if (checked) selected + index else selected - index
                                    },
                                )
                                Text(items[index].title)
                            }
                        }
                    }
                    onPlayNext?.let { action ->
                        TextButton(enabled = selected.isNotEmpty(), onClick = { perform(action) }) {
                            Text(stringResource(Res.string.play_next))
                        }
                    }
                    onAddToQueue?.let { action ->
                        TextButton(enabled = selected.isNotEmpty(), onClick = { perform(action) }) {
                            Text(stringResource(Res.string.add_to_queue))
                        }
                    }
                    onAddToPlaylist?.let { action ->
                        TextButton(enabled = selected.isNotEmpty(), onClick = { perform(action) }) {
                            Text(stringResource(Res.string.add_to_playlist))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = selected.isNotEmpty(), onClick = { perform() }) {
                Text(stringResource(Res.string.action_download))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) }
        },
    )
}
