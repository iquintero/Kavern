package com.iquintero.kavern.ui.download

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.iquintero.kavern.core.logging.LoggingManager
import com.iquintero.kavern.core.network.NetworkMonitor
import com.iquintero.kavern.core.storage.AppPreferences
import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.data.api.dto.VolumeDto
import com.iquintero.kavern.data.cache.CacheManager
import com.iquintero.kavern.data.download.DownloadManagerV2
import com.iquintero.kavern.domain.model.DownloadJob
import com.iquintero.kavern.domain.model.DownloadJobStatus
import com.iquintero.kavern.domain.model.DownloadedItem
import com.iquintero.kavern.domain.repository.DownloadsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DownloadQueueViewModel(
    private val downloads: DownloadsRepository,
    private val cacheManager: CacheManager,
    private val enqueueWorker: suspend () -> Unit,
    configFlow: Flow<KavitaConfig>,
) : ViewModel() {
    /** Server address and keys, needed to show cover images. */
    val config: StateFlow<KavitaConfig> =
        configFlow.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Lazily,
            initialValue = KavitaConfig.None,
        )

    val tasks =
        downloads
            .jobs()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Lazily,
                initialValue = emptyList(),
            )

    val downloaded =
        downloads
            .completedItems()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Lazily,
                initialValue = emptyList(),
            )
    private val _lookup = MutableStateFlow(DownloadLookup())
    val lookup: StateFlow<DownloadLookup> = _lookup
    private var lastTasks: List<DownloadJob> = emptyList()
    private var lastDownloaded: List<DownloadedItem> = emptyList()

    init {
        viewModelScope.launch {
            tasks.collectLatest { list ->
                lastTasks = list
                updateLookup()
            }
        }
        viewModelScope.launch {
            downloaded.collectLatest { list ->
                lastDownloaded = list
                updateLookup()
            }
        }
    }

    fun cancelTask(id: Long) {
        viewModelScope.launch {
            downloads.moveJob(
                id,
                setOf(DownloadJobStatus.Pending, DownloadJobStatus.Running, DownloadJobStatus.Paused, DownloadJobStatus.Failed),
                DownloadJobStatus.Canceled,
            )
        }
    }

    fun pauseTask(id: Long) {
        viewModelScope.launch {
            downloads.moveJob(id, setOf(DownloadJobStatus.Pending, DownloadJobStatus.Running), DownloadJobStatus.Paused)
        }
    }

    fun resumeTask(id: Long) {
        requeueTask(id, DownloadJobStatus.Paused)
    }

    fun retryTask(id: Long) {
        requeueTask(id, DownloadJobStatus.Failed)
    }

    /** Removes downloaded items from the device, for example every page of a chapter. */
    fun deleteDownloads(itemIds: List<Long>) {
        viewModelScope.launch {
            itemIds.forEach { itemId ->
                try {
                    if (!downloads.deleteItem(itemId)) LoggingManager.w("DownloadQueue", "Could not delete download item $itemId")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LoggingManager.e("DownloadQueue", "Could not delete download item $itemId", e)
                }
            }
        }
    }

    fun deleteTask(id: Long) {
        viewModelScope.launch {
            downloads.removeJob(id)
        }
    }

    private fun requeueTask(
        id: Long,
        previousStatus: DownloadJobStatus,
    ) {
        viewModelScope.launch {
            val changed = downloads.moveJob(id, setOf(previousStatus), DownloadJobStatus.Pending, resetRetries = previousStatus == DownloadJobStatus.Failed)
            if (changed) enqueueWorker()
        }
    }

    private suspend fun updateLookup() {
        val seriesIds =
            buildSet {
                lastTasks.mapNotNullTo(this) { it.seriesId }
                lastDownloaded.mapNotNullTo(this) { it.seriesId }
            }
        if (seriesIds.isEmpty()) {
            _lookup.update { DownloadLookup() }
            return
        }
        val details =
            withContext(Dispatchers.IO) {
                seriesIds
                    .mapNotNull { id ->
                        cacheManager.getCachedSeriesDetailV2(id)?.let { id to it }
                    }.toMap()
            }
        val seriesNames = mutableMapOf<Int, String>()
        val volumeNames = mutableMapOf<Int, String>()
        val chapterTitles = mutableMapOf<Int, String>()
        details.forEach { (seriesId, detail) ->
            val name =
                detail.series
                    ?.name
                    ?.takeIf { it.isNotBlank() }
                    ?: detail.series
                        ?.localizedName
                        ?.takeIf { it.isNotBlank() }
            if (name != null) {
                seriesNames[seriesId] = name
            }
            val detailDto = detail.detail
            detailDto
                ?.volumes
                ?.forEach { volume ->
                    volumeNames[volume.id] = volumeLabel(volume)
                    volume.chapters?.forEach { chapter ->
                        chapterTitles[chapter.id] = chapterLabel(chapter)
                    }
                }
            detailDto
                ?.chapters
                ?.forEach { chapter ->
                    chapterTitles.putIfAbsent(chapter.id, chapterLabel(chapter))
                }
            detailDto
                ?.specials
                ?.forEach { chapter ->
                    chapterTitles.putIfAbsent(chapter.id, chapterLabel(chapter))
                }
            detailDto
                ?.storylineChapters
                ?.forEach { chapter ->
                    chapterTitles.putIfAbsent(chapter.id, chapterLabel(chapter))
                }
        }
        if (LoggingManager.isDebugEnabled()) {
            LoggingManager.d(
                "DownloadQueue",
                "Lookup updated series=${seriesNames.size} volumes=${volumeNames.size} chapters=${chapterTitles.size}",
            )
        }
        _lookup.update {
            DownloadLookup(
                seriesNames = seriesNames,
                volumeNames = volumeNames,
                chapterTitles = chapterTitles,
            )
        }
    }

    private fun volumeLabel(volume: VolumeDto): String {
        val name =
            volume.name?.takeIf { it.isNotBlank() }
                ?: volume.title?.takeIf { it.isNotBlank() }
        if (name != null) return name
        val number =
            volume.number
                ?: volume.minNumber?.takeIf { it > 0 }?.toInt()
        return number?.let { "Vol. $it" } ?: "Volume ${volume.id}"
    }

    private fun chapterLabel(chapter: com.iquintero.kavern.data.api.dto.ChapterDto): String =
        chapter.titleName?.takeIf { it.isNotBlank() }
            ?: chapter.title?.takeIf { it.isNotBlank() }
            ?: chapter.range?.takeIf { it.isNotBlank() }
            ?: "Chapter ${chapter.id}"
}

data class DownloadLookup(
    val seriesNames: Map<Int, String> = emptyMap(),
    val volumeNames: Map<Int, String> = emptyMap(),
    val chapterTitles: Map<Int, String> = emptyMap(),
)

/** Creates the view model by hand: it is made when the page is opened, from what the session holds. */
object DownloadQueueViewModelFactory {
    fun create(
        downloads: DownloadsRepository,
        preferences: AppPreferences,
        cacheManager: CacheManager,
        network: NetworkMonitor,
    ): ViewModelProvider.Factory =
        viewModelFactory {
            initializer {
                DownloadQueueViewModel(
                    downloads,
                    cacheManager,
                    enqueueWorker = { DownloadManagerV2.enqueueWorker(preferences, network) },
                    configFlow = preferences.kavitaConfigFlow,
                )
            }
        }
}
