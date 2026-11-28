package com.iquintero.kavern.ui.seriesdetail

import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.iquintero.kavern.core.cache.CacheManager
import com.iquintero.kavern.core.logging.LoggingManager
import com.iquintero.kavern.core.network.ServerConnectivity
import com.iquintero.kavern.core.storage.AppPreferences
import com.iquintero.kavern.core.util.runCatchingCancellable
import com.iquintero.kavern.data.api.dto.ChapterDto
import com.iquintero.kavern.data.api.dto.MarkSeriesDto
import com.iquintero.kavern.data.api.dto.ReaderProgressDto
import com.iquintero.kavern.data.api.dto.SeriesDetailDto
import com.iquintero.kavern.data.api.dto.SeriesDto
import com.iquintero.kavern.data.mapper.toDomain
import com.iquintero.kavern.data.mapper.toDto
import com.iquintero.kavern.data.repository.ChangeResult
import com.iquintero.kavern.data.repository.KavernDetailV2
import com.iquintero.kavern.data.repository.SeriesDetailRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import retrofit2.Response

class SeriesDetailViewModelV2(
    val seriesId: Int,
    private val appPreferences: AppPreferences,
    private val collectionsRepository: com.iquintero.kavern.domain.repository.CollectionsRepository,
    private val readerRepository: com.iquintero.kavern.domain.repository.ReaderRepository,
    private val cacheManager: CacheManager,
    private val details: SeriesDetailRepository,
    private val connectivity: ServerConnectivity,
) : ViewModel() {
    private val _state = MutableStateFlow(SeriesDetailUiStateV2())
    val state: StateFlow<SeriesDetailUiStateV2> = _state

    init {
        load()
    }

    fun consumeLoadedToast() {
        _state.update { it.copy(showLoadedToast = false) }
    }

    fun reload(forceRefresh: Boolean = false) {
        load(forceRefresh)
    }

    fun loadCollections() {
        if (_state.value.isLoadingCollections) return
        viewModelScope.launch {
            if (appPreferences.offlineModeFlow.first()) {
                _state.update { it.copy(collectionError = "Offline mode") }
                return@launch
            }
            _state.update { it.copy(isLoadingCollections = true, collectionError = null) }
            val result = runCatchingCancellable { collectionsRepository.getCollections() }
            result
                .onSuccess { list -> _state.update { it.copy(collections = list) } }
                .onFailure { e -> _state.update { it.copy(collectionError = e.message ?: "Failed to load collections.") } }
            _state.update { it.copy(isLoadingCollections = false) }
        }
    }

    fun toggleCollection(
        collection: com.iquintero.kavern.domain.model.Collection,
        add: Boolean,
    ) {
        viewModelScope.launch {
            if (appPreferences.offlineModeFlow.first()) {
                _state.update { it.copy(collectionError = "Offline mode") }
                return@launch
            }
            runCatchingCancellable {
                if (add) {
                    details.addToCollection(seriesId, collection.id, collection.name)
                } else {
                    details.removeFromCollection(seriesId, collection.id, collection.name)
                }
            }.onSuccess { result ->
                when (result) {
                    ChangeResult.Done -> {
                        refreshCollectionsForSeries()
                        runCatchingCancellable { collectionsRepository.getCollections() }
                            .onSuccess { list -> _state.update { it.copy(collections = list) } }
                    }
                    is ChangeResult.Rejected -> _state.update { it.copy(collectionError = "HTTP ${result.code} ${result.message}") }
                }
            }.onFailure { e ->
                _state.update { it.copy(collectionError = e.message ?: "Error updating collection.") }
            }
        }
    }

    fun createCollection(title: String) {
        if (title.isBlank()) return
        viewModelScope.launch {
            if (appPreferences.offlineModeFlow.first()) {
                _state.update { it.copy(collectionError = "Offline mode") }
                return@launch
            }
            runCatchingCancellable { details.createCollection(seriesId, title) }
                .onSuccess { result ->
                    if (result is ChangeResult.Rejected) {
                        _state.update { it.copy(collectionError = "HTTP ${result.code} ${result.message}") }
                        return@onSuccess
                    }
                    runCatchingCancellable { collectionsRepository.getCollections() }
                        .onSuccess { list -> _state.update { it.copy(collections = list) } }
                    refreshCollectionsForSeries()
                }.onFailure { e ->
                    _state.update { it.copy(collectionError = e.message ?: "Failed to create collection.") }
                }
        }
    }

    private fun refreshCollectionsForSeries() {
        viewModelScope.launch {
            if (appPreferences.offlineModeFlow.first()) {
                _state.update { it.copy(collectionError = "Offline mode") }
                return@launch
            }
            runCatchingCancellable { details.collectionIdsOf(seriesId) }
                .onSuccess { ids -> if (ids != null) _state.update { it.copy(collectionsWithSeries = ids) } }
                .onFailure { e -> _state.update { it.copy(collectionError = e.message ?: "Failed to load collections.") } }
        }
    }

    fun toggleWantToRead() {
        viewModelScope.launch {
            val current = _state.value.detail ?: return@launch
            val currentSeriesId = current.series?.id ?: seriesId
            if (appPreferences.offlineModeFlow.first()) {
                _state.update { it.copy(error = "Offline mode") }
                return@launch
            }
            val config = appPreferences.kavitaConfigFlow.first()
            if (!config.isConfigured) {
                _state.update { it.copy(error = "Not configured") }
                return@launch
            }
            val want = current.wantToRead == true
            if (details.setWantToRead(currentSeriesId, want = !want) is ChangeResult.Rejected) {
                _state.update { it.copy(error = "Failed to update want-to-read") }
                return@launch
            }
            val updatedDetail = current.copy(wantToRead = !want)
            _state.update { state ->
                state.copy(
                    detail = updatedDetail,
                )
            }
            val policy = cacheManager.policy()
            if (policy.globalEnabled && policy.libraryEnabled && policy.libraryDetailsEnabled) {
                cacheManager.cacheSeriesDetailV2(seriesId, updatedDetail)
            }
        }
    }

    fun markSeriesRead(markRead: Boolean) {
        viewModelScope.launch {
            val currentSeriesId =
                _state.value.detail
                    ?.series
                    ?.id ?: seriesId
            if (appPreferences.offlineModeFlow.first()) {
                _state.update { it.copy(error = "Offline mode") }
                return@launch
            }
            val config = appPreferences.kavitaConfigFlow.first()
            if (!config.isConfigured) {
                _state.update { it.copy(error = "Not configured") }
                return@launch
            }
            if (details.markSeriesRead(currentSeriesId, markRead) is ChangeResult.Rejected) {
                _state.update { it.copy(error = "Failed to update read state") }
                return@launch
            }
            Toast
                .makeText(
                    appPreferences.appContext,
                    appPreferences.appContext.getString(
                        if (markRead) {
                            com.iquintero.kavern.R.string.general_mark_read
                        } else {
                            com.iquintero.kavern.R.string.general_mark_unread
                        },
                    ),
                    Toast.LENGTH_SHORT,
                ).show()
            if (LoggingManager.isDebugEnabled()) {
                LoggingManager.d(
                    "SeriesDetailV2",
                    "Mark series ${if (markRead) "read" else "unread"} id=$currentSeriesId",
                )
            }
            load()
        }
    }

    private fun load(forceRefresh: Boolean = false) {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            val offlineMode = appPreferences.offlineModeFlow.first()
            val isOnline = !offlineMode && connectivity.canUseServer()
            val alwaysRefresh = appPreferences.cacheAlwaysRefreshFlow.first()
            val staleMinutes = appPreferences.cacheStaleMinutesFlow.first()
            val shouldRefresh = forceRefresh || alwaysRefresh
            val policy = cacheManager.policy()
            val canCache = policy.globalEnabled && policy.libraryEnabled && policy.libraryDetailsEnabled
            val localProgressSnapshot = readerRepository.getLatestLocalProgress(seriesId)
            if (LoggingManager.isDebugEnabled()) {
                LoggingManager.d(
                    "SeriesDetailV2",
                    "Load series=$seriesId online=$isOnline cache=$canCache refresh=$alwaysRefresh staleMinutes=$staleMinutes",
                )
            }
            val cachedDetail =
                if (canCache) cacheManager.getCachedSeriesDetailV2(seriesId) else null
            val cachedUpdatedAt =
                if (canCache) cacheManager.getSeriesDetailV2UpdatedAt(seriesId) else null
            val isStale =
                cachedUpdatedAt == null ||
                    (System.currentTimeMillis() - cachedUpdatedAt) > staleMinutes * 60L * 1000L
            if (cachedDetail != null) {
                if (LoggingManager.isDebugEnabled()) {
                    LoggingManager.d(
                        "SeriesDetailV2",
                        "Cache hit series=$seriesId stale=$isStale updatedAt=${cachedUpdatedAt ?: 0L}",
                    )
                }
                val localMerged = applyLocalProgress(cachedDetail, isOnline, localProgressSnapshot)
                val membership =
                    localMerged.collections
                        ?.map { it.id }
                        ?.toSet()
                        .orEmpty()
                _state.update {
                    it.copy(
                        detail = localMerged,
                        collectionsWithSeries = membership,
                        isLoading = true,
                        error = null,
                    )
                }
                if (!isOnline || (!shouldRefresh && !isStale)) {
                    showDebugToast(com.iquintero.kavern.R.string.debug_cache_use)
                    if (LoggingManager.isDebugEnabled()) {
                        LoggingManager.d("SeriesDetailV2", "Using cached detail only (series=$seriesId)")
                    }
                    _state.update { it.copy(isLoading = false) }
                    return@launch
                }
                val message =
                    if (shouldRefresh) {
                        com.iquintero.kavern.R.string.debug_cache_force_online
                    } else {
                        com.iquintero.kavern.R.string.debug_cache_stale_reload
                    }
                showDebugToast(message)
            } else {
                if (LoggingManager.isDebugEnabled()) {
                    LoggingManager.d("SeriesDetailV2", "Cache miss series=$seriesId online=$isOnline")
                }
                val message =
                    if (isOnline) {
                        com.iquintero.kavern.R.string.debug_cache_use_fresh
                    } else {
                        com.iquintero.kavern.R.string.debug_cache_no_cache
                    }
                showDebugToast(message)
                if (!isOnline) {
                    _state.update { it.copy(isLoading = false, error = "Offline mode") }
                    return@launch
                }
            }
            val config = appPreferences.kavitaConfigFlow.first()
            if (!config.isConfigured) {
                _state.update { it.copy(isLoading = false, error = "Not configured") }
                return@launch
            }

            try {
                val (detail, errors) = details.load(seriesId)
                val mergedDetail = applyLocalProgress(detail, isOnline, localProgressSnapshot)
                val membership =
                    mergedDetail.collections
                        ?.map { it.id }
                        ?.toSet()
                        .orEmpty()

                _state.update {
                    it.copy(
                        isLoading = false,
                        error = errors.firstOrNull(),
                        detail = mergedDetail,
                        showLoadedToast = true,
                        collectionsWithSeries = membership,
                    )
                }
                if (canCache) {
                    cacheManager.cacheSeriesDetailV2(seriesId, mergedDetail)
                    if (LoggingManager.isDebugEnabled()) {
                        LoggingManager.d("SeriesDetailV2", "Cached detail series=$seriesId")
                    }
                }
            } catch (e: Exception) {
                if (LoggingManager.isDebugEnabled()) {
                    LoggingManager.e("SeriesDetailV2", "Load failed series=$seriesId", e)
                }
                _state.update {
                    it.copy(
                        isLoading = false,
                        error = e.message ?: "Failed to load series detail",
                    )
                }
            }
        }
    }

    private suspend fun applyLocalProgress(
        detail: KavernDetailV2,
        isOnline: Boolean,
        localProgressSnapshot: com.iquintero.kavern.domain.model.ReaderProgress? = null,
    ): KavernDetailV2 {
        val local =
            localProgressSnapshot
                ?: readerRepository.getLatestLocalProgress(seriesId)
                ?: run {
                    val chapterIds =
                        buildSet {
                            detail.detail
                                ?.volumes
                                ?.flatMap { it.chapters.orEmpty() }
                                ?.map { it.id }
                                ?.let { addAll(it) }
                            detail.detail
                                ?.chapters
                                ?.map { it.id }
                                ?.let { addAll(it) }
                            detail.detail
                                ?.specials
                                ?.map { it.id }
                                ?.let { addAll(it) }
                            detail.detail
                                ?.storylineChapters
                                ?.map { it.id }
                                ?.let { addAll(it) }
                        }
                    readerRepository.getLatestLocalProgressForChapters(chapterIds)
                }
                ?: return detail
        val localProgress =
            if (local.seriesId == null) {
                local.copy(seriesId = seriesId)
            } else {
                local
            }
        val remoteProgress = detail.readerProgress?.toDomain()
        val shouldOverride =
            !isOnline ||
                remoteProgress == null ||
                localProgress.lastModifiedUtcMillis > remoteProgress.lastModifiedUtcMillis
        if (!shouldOverride) return detail
        if (LoggingManager.isDebugEnabled()) {
            LoggingManager.d(
                "SeriesDetailV2",
                "Apply local progress series=$seriesId chapter=${localProgress.chapterId} page=${localProgress.page}",
            )
        }
        val chapter =
            ChapterDto(
                id = localProgress.chapterId,
                pagesRead = localProgress.page,
                volumeId = localProgress.volumeId,
            )
        val dto: ReaderProgressDto = localProgress.toDto()
        return detail.copy(
            hasProgress = true,
            continuePoint = chapter,
            readerProgress = dto,
        )
    }

    companion object {
        fun provideFactory(
            seriesId: Int,
            appPreferences: AppPreferences,
            collectionsRepository: com.iquintero.kavern.domain.repository.CollectionsRepository,
            readerRepository: com.iquintero.kavern.domain.repository.ReaderRepository,
            cacheManager: CacheManager,
            details: SeriesDetailRepository,
            connectivity: ServerConnectivity,
        ): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    SeriesDetailViewModelV2(
                        seriesId,
                        appPreferences,
                        collectionsRepository,
                        readerRepository,
                        cacheManager,
                        details,
                        connectivity,
                    )
                }
            }
    }

    private suspend fun showDebugToast(messageRes: Int) {
        if (!appPreferences.debugToastsFlow.first()) return
        Toast
            .makeText(
                appPreferences.appContext,
                appPreferences.appContext.getString(messageRes),
                Toast.LENGTH_SHORT,
            ).show()
    }
}
