package com.iquintero.kavern.ui.seriesdetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.iquintero.kavern.R

/** The actions of a series, behind the menu: what the actions do is for the screen to say. */
internal class SeriesMenuActions(
    val onDownloadAll: () -> Unit,
    val onClearDownloads: () -> Unit,
    val onShowFiles: () -> Unit,
    val onMarkRead: (read: Boolean) -> Unit,
)

/** The back arrow and the menu of a series. */
@Composable
internal fun SeriesTopBar(
    actions: SeriesMenuActions,
    onBack: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }

    @Composable
    fun Item(
        label: Int,
        onClick: () -> Unit,
    ) = DropdownMenuItem(
        text = { Text(stringResource(label)) },
        onClick = {
            open = false
            onClick()
        },
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.Filled.ArrowBack, contentDescription = null)
        }
        Box {
            IconButton(onClick = { open = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = null)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                Item(R.string.series_download_all, actions.onDownloadAll)
                Item(R.string.series_clear_downloads, actions.onClearDownloads)
                Item(R.string.series_detail_download_tree, actions.onShowFiles)
                Item(R.string.general_mark_read) { actions.onMarkRead(true) }
                Item(R.string.general_mark_unread) { actions.onMarkRead(false) }
            }
        }
    }
}
