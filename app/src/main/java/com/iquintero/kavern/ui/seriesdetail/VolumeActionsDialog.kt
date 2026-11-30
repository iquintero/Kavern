package com.iquintero.kavern.ui.seriesdetail

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.iquintero.kavern.R
import com.iquintero.kavern.data.repository.ChangeResult
import com.iquintero.kavern.data.repository.VolumeRepository
import com.iquintero.kavern.domain.model.DownloadState
import com.iquintero.kavern.domain.repository.DownloadsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What can be done with a volume that was long-pressed: keep it on the device, take it off again, or mark it read. The work runs
 * in [scope], which outlives the dialog, since the dialog closes as soon as one of its buttons is pressed.
 */
@Composable
internal fun VolumeActionsDialog(
    volumeId: Int,
    label: String,
    state: DownloadState,
    seriesId: Int,
    offlineMode: Boolean,
    signedIn: Boolean,
    downloads: DownloadsRepository,
    volumes: VolumeRepository,
    scope: CoroutineScope,
    onDownload: () -> Unit,
    onChanged: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current

    fun toast(message: Int) = Toast.makeText(context, context.getString(message), Toast.LENGTH_SHORT).show()

    fun remove() {
        scope.launch {
            downloads.forgetVolume(volumeId)
            toast(R.string.settings_downloads_clear_downloaded_toast)
        }
    }

    fun mark(read: Boolean) {
        if (offlineMode) return toast(R.string.general_offline_mode)
        if (!signedIn) return toast(R.string.general_no_server_logged_in)
        scope.launch {
            if (volumes.markVolumeRead(seriesId, volumeId, read) is ChangeResult.Done) {
                toast(if (read) R.string.series_detail_mark_volume_read else R.string.series_detail_mark_volume_unread)
                onChanged()
            } else {
                toast(R.string.general_error)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    when (state) {
                        DownloadState.Complete -> R.string.series_detail_remove_volume_title
                        DownloadState.Partial -> R.string.series_detail_resume_volume_title
                        DownloadState.None -> R.string.series_detail_download_volume_title
                    },
                ),
            )
        },
        text = {
            Text(
                stringResource(
                    when (state) {
                        DownloadState.Complete -> R.string.series_detail_remove_volume_body
                        DownloadState.Partial -> R.string.series_detail_resume_volume_body
                        DownloadState.None -> R.string.series_detail_download_volume_body
                    },
                    label,
                ),
            )
        },
        confirmButton = {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        onDismiss()
                        when {
                            state == DownloadState.Complete -> remove()
                            offlineMode -> toast(R.string.general_offline_mode)
                            else -> onDownload()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        stringResource(
                            when (state) {
                                DownloadState.Complete -> R.string.series_detail_remove_volume_confirm
                                DownloadState.Partial -> R.string.series_detail_resume_volume_confirm
                                DownloadState.None -> R.string.series_detail_download_volume_confirm
                            },
                        ),
                    )
                }
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        mark(read = true)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.series_detail_mark_volume_read))
                }
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        mark(read = false)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.series_detail_mark_volume_unread))
                }
                if (state == DownloadState.Partial) {
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            remove()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.series_detail_remove_volume_confirm))
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.general_cancel))
                }
            }
        },
    )
}
