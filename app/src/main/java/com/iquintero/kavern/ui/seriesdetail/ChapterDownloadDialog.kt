package com.iquintero.kavern.ui.seriesdetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.iquintero.kavern.R
import com.iquintero.kavern.domain.model.DownloadState

/**
 * Asks what to do with a chapter that was long-pressed, by how much of it is on the device: download it, finish the download, or
 * take it off. [onDownload] is asked for when there is something left to download, [onRemove] when there is something to remove.
 */
@Composable
internal fun ChapterDownloadDialog(
    state: DownloadState,
    label: String,
    onDownload: () -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    when (state) {
                        DownloadState.Complete -> R.string.series_detail_remove_chapter_title
                        DownloadState.Partial -> R.string.series_detail_resume_chapter_title
                        DownloadState.None -> R.string.series_detail_download_chapter_title
                    },
                ),
            )
        },
        text = {
            Text(
                stringResource(
                    when (state) {
                        DownloadState.Complete -> R.string.series_detail_remove_chapter_body
                        DownloadState.Partial -> R.string.series_detail_resume_chapter_body
                        DownloadState.None -> R.string.series_detail_download_chapter_body
                    },
                    label,
                ),
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    onDismiss()
                    if (state == DownloadState.Complete) onRemove() else onDownload()
                },
            ) {
                Text(
                    stringResource(
                        when (state) {
                            DownloadState.Complete -> R.string.series_detail_remove_chapter_confirm
                            DownloadState.Partial -> R.string.series_detail_resume_chapter_confirm
                            DownloadState.None -> R.string.series_detail_download_chapter_confirm
                        },
                    ),
                )
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state == DownloadState.Partial) {
                    Button(
                        onClick = {
                            onDismiss()
                            onRemove()
                        },
                    ) {
                        Text(stringResource(R.string.series_detail_remove_chapter_confirm))
                    }
                }
                Button(onClick = onDismiss) {
                    Text(stringResource(R.string.general_cancel))
                }
            }
        },
    )
}
