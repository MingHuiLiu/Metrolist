package com.metrolist.android.ui.menu

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metrolist.android.MainActivity
import com.metrolist.android.playback.SongDownloadManager
import com.metrolist.android.playback.summarizeCollectionBatch
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.KIND_DOWNLOAD
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.collection_batch_cancelled
import com.metrolist.shared.generated.resources.collection_batch_counts
import com.metrolist.shared.generated.resources.collection_batch_failed
import com.metrolist.shared.generated.resources.collection_batch_missing
import com.metrolist.shared.generated.resources.collection_batch_preparing
import com.metrolist.shared.generated.resources.collection_batch_resolving
import com.metrolist.shared.generated.resources.collection_batch_title
import com.metrolist.shared.generated.resources.downloads
import com.metrolist.shared.generated.resources.error_occurred
import com.metrolist.shared.generated.resources.percent_symbol
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

@Composable
internal fun CollectionBatchStatus(
    key: String,
    showTitle: Boolean = false,
    showDownloadsLink: Boolean = true,
) {
    val manager: SongDownloadManager = koinInject()
    val batches by manager.collectionBatches.batches.collectAsStateWithLifecycle()
    val batch = batches.firstOrNull { it.key == key } ?: return
    val database: MusicDatabase = koinInject()
    val requests by manager.requests.collectAsStateWithLifecycle()
    val downloaded by remember(database) {
        database.dao().cachedAudioIdsByKind(KIND_DOWNLOAD)
    }.collectAsStateWithLifecycle(initialValue = null)
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            if (showTitle) batch.title else stringResource(Res.string.collection_batch_title),
            style = MaterialTheme.typography.titleSmall,
        )
        if (batch.preparing) {
            if (batch.totalItems > 0) {
                Text(stringResource(Res.string.collection_batch_resolving, batch.resolved, batch.totalItems))
                LinearProgressIndicator(
                    progress = { (batch.resolved.toFloat() / batch.totalItems).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Text(stringResource(Res.string.collection_batch_preparing))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        } else if (downloaded == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            val summary = summarizeCollectionBatch(batch.songIds, requests, downloaded.orEmpty().toSet())
            Text(
                stringResource(
                    Res.string.collection_batch_counts,
                    summary.completed,
                    summary.total,
                    (summary.progress * 100).toInt(),
                    summary.running,
                    summary.queued,
                    summary.paused,
                    stringResource(Res.string.percent_symbol),
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            LinearProgressIndicator(progress = { summary.progress }, modifier = Modifier.fillMaxWidth())
            if (summary.failed > 0) Text(stringResource(Res.string.collection_batch_failed, summary.failed), color = MaterialTheme.colorScheme.error)
            if (summary.cancelled > 0) Text(stringResource(Res.string.collection_batch_cancelled, summary.cancelled))
            if (summary.missing > 0) Text(stringResource(Res.string.collection_batch_missing, summary.missing))
            if (batch.error) Text(stringResource(Res.string.error_occurred), color = MaterialTheme.colorScheme.error)
        }
        if (showDownloadsLink) {
            TextButton(
                onClick = {
                    context.startActivity(
                        Intent(context, MainActivity::class.java)
                            .setAction(MainActivity.ACTION_DOWNLOADS)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    )
                },
            ) { Text(stringResource(Res.string.downloads)) }
        }
    }
}
