package com.iquintero.kavern.ui.grimmory

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.iquintero.kavern.R
import com.iquintero.kavern.data.grimmory.GrimmoryBook
import com.iquintero.kavern.data.grimmory.GrimmoryBooks
import com.iquintero.kavern.data.grimmory.GrimmoryDownloads
import com.iquintero.kavern.data.grimmory.SeriesDownload
import com.iquintero.kavern.ui.common.CoverProgressBar
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private class GrimmorySeriesViewModel(
    private val name: String,
    private val books: GrimmoryBooks,
    private val downloads: GrimmoryDownloads,
) : ViewModel() {
    private val _state = MutableStateFlow(emptyList<GrimmoryBook>())
    val state: StateFlow<List<GrimmoryBook>> = _state

    /** How many books the last ask to download the series could not start. */
    private val _skipped = MutableStateFlow(0)
    val skipped: StateFlow<Int> = _skipped

    /** How much of the series is on the device. */
    val download: StateFlow<SeriesDownload> =
        combine(_state, downloads.states) { list, states -> SeriesDownload.of(list, states) }
            .stateIn(viewModelScope, SharingStarted.Lazily, SeriesDownload(0, 0, 0))

    fun downloadAll() {
        viewModelScope.launch {
            val list = _state.value
            _skipped.value = downloads.downloadAll(list) { book -> books.parts(book) }.skipped
        }
    }

    fun removeAll() {
        viewModelScope.launch {
            _state.value.forEach { downloads.remove(it.id) }
            _skipped.value = 0
        }
    }

    fun load() {
        viewModelScope.launch { runCatching { books.inSeries(name) }.onSuccess { list -> _state.update { list } } }
    }

    companion object {
        fun factory(
            name: String,
            books: GrimmoryBooks,
            downloads: GrimmoryDownloads,
        ): ViewModelProvider.Factory = viewModelFactory { initializer { GrimmorySeriesViewModel(name, books, downloads) } }
    }
}

/** One series: its books in reading order, and a way straight to the one to read next. */
@Composable
internal fun GrimmorySeriesScreen(
    name: String,
    books: GrimmoryBooks,
    downloads: GrimmoryDownloads,
    onOpenBook: (Int) -> Unit,
    onBack: () -> Unit,
) {
    val viewModel: GrimmorySeriesViewModel = viewModel(key = "series-$name", factory = GrimmorySeriesViewModel.factory(name, books, downloads))
    val list by viewModel.state.collectAsState()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.load() }
    val next = list.filter { it.inProgress }.maxByOrNull { it.lastReadTime.orEmpty() } ?: list.firstOrNull { it.progress < GrimmoryBook.FINISHED }
    val download by viewModel.download.collectAsState()
    val skipped by viewModel.skipped.collectAsState()
    var confirmRemove by remember { mutableStateOf(false) }
    val finished = list.count { it.progress >= GrimmoryBook.FINISHED }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(stringResource(R.string.grimmory_series_remove_title)) },
            text = { Text(stringResource(R.string.grimmory_series_remove_body, name)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    viewModel.removeAll()
                }) { Text(stringResource(R.string.grimmory_series_remove_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.general_cancel)) } },
        )
    }
    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            windowInsets = WindowInsets(0),
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.general_back)) } },
        )
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text =
                            pluralStringResource(R.plurals.grimmory_series_books, list.size, list.size) +
                                " · " + stringResource(R.string.grimmory_series_finished, finished, list.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (next != null) {
                        Button(onClick = { onOpenBook(next.id) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null)
                            Text(
                                text = stringResource(R.string.grimmory_series_continue, next.title),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                    if (download.books > 0 || download.unreadable > 0) {
                        if (download.books > 0) SeriesDownloadButton(download, onDownload = viewModel::downloadAll, onRemove = { confirmRemove = true })
                        val left = download.unreadable + if (download.busy) 0 else skipped
                        if (left > 0) {
                            Text(
                                text = pluralStringResource(R.plurals.grimmory_series_skipped, left, left),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            items(list, key = { it.id }) { book ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onOpenBook(book.id) },
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverThumb(books.coverUrl(book.id), Modifier.width(64.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        book.seriesNumber?.let {
                            Text(
                                text = stringResource(R.string.grimmory_book_number, numberText(it)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(book.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            text = stringResource(R.string.home_percent_read, book.progress.toInt()),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        CoverProgressBar(progress = book.progress / WHOLE, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun SeriesDownloadButton(
    download: SeriesDownload,
    onDownload: () -> Unit,
    onRemove: () -> Unit,
) {
    val label =
        when {
            download.busy -> stringResource(R.string.grimmory_series_downloading, download.downloaded, download.books)
            download.complete -> stringResource(R.string.grimmory_series_remove_downloads)
            download.downloaded > 0 -> stringResource(R.string.grimmory_series_download_rest, download.books - download.downloaded)
            else -> stringResource(R.string.grimmory_series_download_all)
        }
    OutlinedButton(
        onClick = { if (download.complete) onRemove() else onDownload() },
        enabled = !download.busy,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Icon(if (download.complete) Icons.Filled.DownloadDone else Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}
