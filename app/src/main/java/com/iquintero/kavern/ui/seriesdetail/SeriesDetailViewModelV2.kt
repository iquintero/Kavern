package com.iquintero.kavern.ui.seriesdetail

import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.iquintero.kavern.core.cache.CacheManager
import com.iquintero.kavern.core.logging.LoggingManager
import com.iquintero.kavern.core.network.KavitaApis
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
    private val apis: KavitaApis,
    private val connectivity: ServerConnectivity,
) : ViewModel() {
    private val _state = MutableStateFlow(SeriesDetailUiStateV2())
    val state: StateFlow<SeriesDetailUiStateV2> = _state
    private var latestConfig: com.iquintero.kavern.core.storage.KavitaConfig? = null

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
        val cfg = latestConfig ?: return
        viewModelScope.launch {
            if (appPreferences.offlineModeFlow.first()) {
                _state.update { it.copy(collectionError = "Offline mode") }
                return@launch
            }
            val api = apis.createAuthenticated(cfg)
            val result =
                runCatchingCancellable {
                    if (add) {
                        api.addSeriesToCollection(
                            com.iquintero.kavern.data.api.dto.CollectionTagBulkAddDto(
                                collectionTagId = collection.id,
                                collectionTagTitle = collection.name,
                                seriesIds = listOf(seriesId),
                            ),
                        )
                    } else {
                        api.updateSeriesForCollection(
                            com.iquintero.kavern.data.api.dto.UpdateSeriesForTagDto(
                                tag =
                                    com.iquintero.kavern.data.api.dto.AppUserCollectionDto(
                                        id = collection.id,
                                        title = collection.name,
                                        promoted = false,
                                        coverImageLocked = false,
                                    ),
                                seriesIdsToRemove = listOf(seriesId),
                            ),
                        )
                    }
                }
            result
                .onSuccess { resp ->
                    if (resp.isSuccessful) {
                        refreshCollectionsForSeries()
                        runCatchingCancellable { collectionsRepository.getCollections() }
                            .onSuccess { list -> _state.update { it.copy(collections = list) } }
                    } else {
                        _state.update { it.copy(collectionError = "HTTP ${resp.code()} ${resp.message()}") }
                    }
                }.onFailure { e ->
                    _state.update { it.copy(collectionError = e.message ?: "Error updating collection.") }
                }
        }
    }

    fun createCollection(title: String) {
        if (title.isBlank()) return
        val cfg = latestConfig ?: return
        viewModelScope.launch {
            if (appPreferences.offlineModeFlow.first()) {
                _state.update { it.copy(collectionError = "Offline mode") }
                return@launch
            }
            val api = apis.createAuthenticated(cfg)
            val response =
                runCatchingCancellable {
                    api.addSeriesToCollection(
                        com.iquintero.kavern.data.api.dto.CollectionTagBulkAddDto(
                            collectionTagId = 0,
                            collectionTagTitle = title,
                            seriesIds = listOf(seriesId),
                        ),
                    )
                }
            response
                .onSuccess { resp ->
                    if (!resp.isSuccessful) {
                        _state.update { it.copy(collectionError = "HTTP ${resp.code()} ${resp.message()}") }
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
        val cfg = latestConfig ?: return
        viewModelScope.launch {
            if (appPreferences.offlineModeFlow.first()) {
                _state.update { it.copy(collectionError = "Offline mode") }
                return@launch
            }
            val api = apis.createAuthenticated(cfg)
            runCatchingCancellable {
                api.getCollectionsForSeries(seriesId)
            }.onSuccess { resp ->
                if (resp.isSuccessful) {
                    val ids =
                        resp
                            .body()
                            .orEmpty()
                            .map { it.id }
                            .toSet()
                    _state.update { it.copy(collectionsWithSeries = ids) }
                }
            }.onFailure { e ->
                _state.update { it.copy(collectionError = e.message ?: "Failed to load collections.") }
            }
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
            val api = apis.createAuthenticated(config)
            val want = current.wantToRead == true
            val response =
                if (want) {
                    api.removeWantToRead(
                        com.iquintero.kavern.data.api.dto
                            .WantToReadDto(listOf(currentSeriesId)),
                    )
                } else {
                    api.addWantToRead(
                        com.iquintero.kavern.data.api.dto
                            .WantToReadDto(listOf(currentSeriesId)),
                    )
                }
            if (!response.isSuccessful) {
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
            val api = apis.createAuthenticated(config)
            val response =
                if (markRead) {
                    api.markSeriesRead(MarkSeriesDto(currentSeriesId))
                } else {
                    api.markSeriesUnread(MarkSeriesDto(currentSeriesId))
                }
            if (!response.isSuccessful) {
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
            latestConfig = config
            if (!config.isConfigured) {
                _state.update { it.copy(isLoading = false, error = "Not configured") }
                return@launch
            }

            try {
                val api = apis.createAuthenticated(config)
                val errors = mutableListOf<String>()

                // A failing request must not cancel its parent and reach the uncaught handler (the app crashed when the
                // server was unreachable); with a supervisor scope the failure surfaces at await() and is caught below.
                val detail =
                    supervisorScope {
                        val seriesDeferred = async { api.getSeriesById(seriesId) }
                        val metadataDeferred = async { api.getSeriesMetadata(seriesId) }
                        val wantDeferred = async { api.hasWantToRead(seriesId) }
                        val readingListsDeferred = async { api.getReadingListsForSeries(seriesId) }
                        val collectionsDeferred = async { api.getCollectionsForSeriesOwned(seriesId, ownedOnly = false) }
                        val bookmarksDeferred = async { api.getSeriesBookmarks(seriesId) }
                        val annotationsDeferred = async { api.getAnnotationsForSeries(seriesId) }
                        val timeLeftDeferred = async { api.getSeriesTimeLeft(seriesId) }
                        val hasProgressDeferred = async { api.getHasProgress(seriesId) }
                        val continuePointDeferred = async { api.getContinuePoint(seriesId) }
                        val seriesDetailDeferred = async { api.getSeriesDetail(seriesId) }
                        val relatedDeferred = async { api.getAllRelated(seriesId) }
                        val ratingDeferred = async { api.getOverallSeriesRating(seriesId) }
                        val librariesDeferred = async { api.getLibrariesFilter() }

                        val seriesResponse = seriesDeferred.await()
                        val series = seriesResponse.extract("series", errors)
                        val metadata = metadataDeferred.await().extract("metadata", errors)
                        val wantToRead = wantDeferred.await().extract("wantToRead", errors)
                        val readingLists = readingListsDeferred.await().extractList("readingLists", errors)
                        val collections = collectionsDeferred.await().extractList("collections", errors)
                        val bookmarks = bookmarksDeferred.await().extractList("bookmarks", errors)
                        val annotations = annotationsDeferred.await().extractList("annotations", errors)
                        val timeLeft = timeLeftDeferred.await().extract("timeLeft", errors)
                        val hasProgress = hasProgressDeferred.await().extract("hasProgress", errors)
                        val continuePoint = continuePointDeferred.await().extract("continuePoint", errors)
                        val readerProgress =
                            if (continuePoint != null) {
                                api.getReaderProgress(continuePoint.id).extract("readerProgress", errors)
                            } else {
                                null
                            }
                        val seriesDetail = seriesDetailDeferred.await().extract("seriesDetail", errors)
                        val related = relatedDeferred.await().extract("related", errors)
                        val rating = ratingDeferred.await().extract("rating", errors)

                        val libraries = librariesDeferred.await().extractList("libraries", errors)
                        val libraryType =
                            series?.libraryId?.let { id ->
                                libraries?.firstOrNull { it.id == id }?.type
                            }
                        val seriesDetailPlus =
                            if (libraryType != null) {
                                // Kavita+ extras only: a response this app cannot read must not take the page down.
                                try {
                                    api.getSeriesDetailPlus(seriesId, libraryType).extract("seriesDetailPlus", errors)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    LoggingManager.w("SeriesDetailV2", "Skipping series-detail-plus for series=$seriesId", e)
                                    null
                                }
                            } else {
                                null
                            }

                        KavernDetailV2(
                            series = series,
                            metadata = metadata,
                            wantToRead = wantToRead,
                            readingLists = readingLists,
                            collections = collections,
                            bookmarks = bookmarks,
                            annotations = annotations,
                            timeLeft = timeLeft,
                            hasProgress = hasProgress,
                            continuePoint = continuePoint,
                            seriesDetailPlus = seriesDetailPlus,
                            related = related,
                            detail = seriesDetail,
                            rating = rating,
                            readerProgress = readerProgress,
                        )
                    }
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

    private fun <T> Response<T>.extract(
        label: String,
        errors: MutableList<String>,
    ): T? {
        if (!isSuccessful) {
            errors.add("$label: HTTP ${code()} ${message()}")
            return null
        }
        return body()
    }

    private fun <T> Response<List<T>>.extractList(
        label: String,
        errors: MutableList<String>,
    ): List<T>? {
        if (!isSuccessful) {
            errors.add("$label: HTTP ${code()} ${message()}")
            return null
        }
        return body() ?: emptyList()
    }

    companion object {
        fun provideFactory(
            seriesId: Int,
            appPreferences: AppPreferences,
            collectionsRepository: com.iquintero.kavern.domain.repository.CollectionsRepository,
            readerRepository: com.iquintero.kavern.domain.repository.ReaderRepository,
            cacheManager: CacheManager,
            apis: KavitaApis,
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
                        apis,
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
