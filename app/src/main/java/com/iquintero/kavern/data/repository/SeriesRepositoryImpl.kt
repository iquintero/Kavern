package com.iquintero.kavern.data.repository

import com.iquintero.kavern.core.logging.LoggingManager
import com.iquintero.kavern.core.network.ServerConnectivity
import com.iquintero.kavern.core.storage.AppPreferences
import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.data.api.KavitaApis
import com.iquintero.kavern.data.api.dto.FilterV2Dto
import com.iquintero.kavern.data.api.dto.SortOptionDto
import com.iquintero.kavern.data.cache.CacheManager
import com.iquintero.kavern.data.mapper.toDomain
import com.iquintero.kavern.data.mapper.toFilterV2Dto
import com.iquintero.kavern.domain.model.RecentlyUpdatedSeriesItem
import com.iquintero.kavern.domain.model.Series
import com.iquintero.kavern.domain.model.filter.KavitaSortField
import com.iquintero.kavern.domain.model.filter.SeriesQuery
import com.iquintero.kavern.domain.repository.SeriesRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.io.IOException

class SeriesRepositoryImpl internal constructor(
    private val configFlow: Flow<KavitaConfig>,
    private val apis: KavitaApis,
    private val connectivity: ServerConnectivity,
    private val cacheManager: CacheManager,
) : SeriesRepository {
    constructor(appPreferences: AppPreferences, apis: KavitaApis, connectivity: ServerConnectivity, cacheManager: CacheManager) :
        this(appPreferences.kavitaConfigFlow, apis, connectivity, cacheManager)

    override suspend fun getSeries(
        query: SeriesQuery,
        prefetchThumbnails: Boolean,
    ): List<Series> {
        val config = configFlow.first()

        if (!config.isConfigured) {
            // No API key configured, skip network call.
            return emptyList()
        }

        if (!connectivity.canUseServer()) {
            LoggingManager.w("SeriesRepo", "Offline; skipping network fetch for query=$query")
            throw IOException("Offline")
        }

        val api =
            apis.createAuthenticated(config)

        val filterDto = query.toFilterV2Dto()
        val response =
            api.getSeriesV2(
                filter = filterDto,
                pageNumber = query.page,
                pageSize = query.pageSize,
            )

        if (!response.isSuccessful) {
            val errorBody = response.errorBody()?.string()
            throw Exception(
                "Error loading series: HTTP ${response.code()} ${response.message()} body=$errorBody",
            )
        }

        val body = response.body() ?: emptyList()
        val domain = body.map { it.toDomain() }
        return if (prefetchThumbnails) {
            cacheManager.enrichThumbnails(domain)
        } else {
            domain
        }
    }

    override suspend fun getContinueChapterId(seriesId: Int): Int? {
        val config = configFlow.first()
        if (!config.isConfigured || !connectivity.canUseServer()) return null
        val response = apis.createAuthenticated(config).getContinuePoint(seriesId)
        return response
            .body()
            ?.takeIf { response.isSuccessful }
            ?.id
            ?.takeIf { it > 0 }
    }

    override suspend fun getOnDeckSeries(
        pageNumber: Int,
        pageSize: Int,
        libraryId: Int,
    ): List<Series> {
        val config = configFlow.first()

        if (!config.isConfigured) {
            return emptyList()
        }

        if (!connectivity.canUseServer()) {
            throw IOException("Offline")
        }

        val api =
            apis.createAuthenticated(config)

        val response =
            api.getOnDeckSeries(
                libraryId = libraryId,
                pageNumber = pageNumber,
                pageSize = pageSize,
            )

        if (!response.isSuccessful) {
            throw Exception("Error loading on-deck series: HTTP ${response.code()} ${response.message()}")
        }

        val body = response.body().orEmpty()
        val domain = body.map { it.toDomain() }
        return cacheManager.enrichThumbnails(domain)
    }

    override suspend fun getRecentlyUpdatedSeries(
        pageNumber: Int,
        pageSize: Int,
    ): List<RecentlyUpdatedSeriesItem> {
        val config = configFlow.first()

        if (!config.isConfigured) {
            return emptyList()
        }

        if (!connectivity.canUseServer()) {
            throw IOException("Offline")
        }

        val api =
            apis.createAuthenticated(config)

        val response =
            api.getRecentlyUpdatedSeries(
                pageNumber = pageNumber,
                pageSize = pageSize,
            )

        if (!response.isSuccessful) {
            throw Exception("Error loading recently updated series: HTTP ${response.code()} ${response.message()}")
        }

        return response.body().orEmpty().map { it.toDomain() }
    }

    override suspend fun getRecentlyAddedSeries(
        pageNumber: Int,
        pageSize: Int,
    ): List<Series> {
        val config = configFlow.first()

        if (!config.isConfigured) {
            return emptyList()
        }

        if (!connectivity.canUseServer()) {
            throw IOException("Offline")
        }

        val api =
            apis.createAuthenticated(config)

        val filter =
            FilterV2Dto(
                id = null,
                name = null,
                statements = null,
                combination = 0,
                sortOptions =
                    SortOptionDto(
                        sortField = KavitaSortField.ItemAdded.id,
                        isAscending = false,
                    ),
                limitTo = 0,
            )

        val response =
            api.getRecentlyAddedSeries(
                filter = filter,
                pageNumber = pageNumber,
                pageSize = pageSize,
            )

        if (!response.isSuccessful) {
            throw Exception("Error loading recently added series: HTTP ${response.code()} ${response.message()}")
        }

        val body = response.body().orEmpty()
        val domain = body.map { it.toDomain() }
        return cacheManager.enrichThumbnails(domain)
    }

    override suspend fun getWantToReadSeries(
        pageNumber: Int,
        pageSize: Int,
    ): List<Series> {
        val config = configFlow.first()

        if (!config.isConfigured) {
            return emptyList()
        }

        if (!connectivity.canUseServer()) {
            throw IOException("Offline")
        }

        val api =
            apis.createAuthenticated(config)

        val filter =
            FilterV2Dto(
                id = null,
                name = null,
                statements = null,
                combination = 1,
                sortOptions =
                    SortOptionDto(
                        sortField = KavitaSortField.SortName.id,
                        isAscending = true,
                    ),
                limitTo = 0,
            )

        val response =
            api.getWantToRead(
                filter = filter,
                pageNumber = pageNumber,
                pageSize = pageSize,
            )

        if (!response.isSuccessful) {
            throw Exception("Error loading want-to-read: HTTP ${response.code()} ${response.message()}")
        }

        val body = response.body().orEmpty()
        val domain = body.map { it.toDomain() }
        return cacheManager.enrichThumbnails(domain)
    }

    override suspend fun getSeriesForCollection(
        collectionId: Int,
        pageNumber: Int,
        pageSize: Int,
    ): List<Series> {
        val config = configFlow.first()

        if (!config.isConfigured) {
            return emptyList()
        }

        if (!connectivity.canUseServer()) {
            throw IOException("Offline")
        }

        val api =
            apis.createAuthenticated(config)

        val filter =
            FilterV2Dto(
                id = null,
                name = null,
                statements =
                    listOf(
                        com.iquintero.kavern.data.api.dto.FilterStatementDto(
                            field = 7,
                            value = collectionId.toString(),
                            comparison = 0,
                        ),
                    ),
                combination = 1,
                sortOptions =
                    SortOptionDto(
                        sortField = KavitaSortField.SortName.id,
                        isAscending = true,
                    ),
                limitTo = 0,
            )

        val response =
            api.getAllSeriesV2(
                filter = filter,
                pageNumber = pageNumber,
                pageSize = pageSize,
                context = 1,
            )

        if (!response.isSuccessful) {
            throw Exception("Error loading collection series: HTTP ${response.code()} ${response.message()}")
        }

        val body = response.body().orEmpty()
        val domain = body.map { it.toDomain() }
        return cacheManager.enrichThumbnails(domain)
    }

    override suspend fun getAllSeries(
        sortField: KavitaSortField,
        ascending: Boolean,
        pageNumber: Int,
        pageSize: Int,
    ): List<Series> {
        val config = configFlow.first()

        if (!config.isConfigured) {
            return emptyList()
        }

        if (!connectivity.canUseServer()) {
            throw IOException("Offline")
        }

        val api =
            apis.createAuthenticated(config)

        val filter =
            FilterV2Dto(
                id = null,
                name = null,
                statements = emptyList(),
                combination = 1,
                sortOptions = SortOptionDto(sortField = sortField.id, isAscending = ascending),
                limitTo = 0,
            )

        val response =
            api.getSeriesV2(
                filter = filter,
                pageNumber = pageNumber,
                pageSize = pageSize,
            )

        if (!response.isSuccessful) {
            throw Exception("Error loading series: HTTP ${response.code()} ${response.message()}")
        }

        return cacheManager.enrichThumbnails(response.body().orEmpty().map { it.toDomain() })
    }

    override suspend fun getSeriesForLibrary(
        libraryId: Int,
        pageNumber: Int,
        pageSize: Int,
    ): List<Series> {
        val config = configFlow.first()

        if (!config.isConfigured) {
            return emptyList()
        }

        if (!connectivity.canUseServer()) {
            throw IOException("Offline")
        }

        val api =
            apis.createAuthenticated(config)

        val filter =
            FilterV2Dto(
                id = null,
                name = null,
                statements =
                    listOf(
                        com.iquintero.kavern.data.api.dto.FilterStatementDto(
                            field = 19,
                            value = libraryId.toString(),
                            comparison = 0,
                        ),
                    ),
                combination = 1,
                sortOptions =
                    SortOptionDto(
                        sortField = KavitaSortField.SortName.id,
                        isAscending = true,
                    ),
                limitTo = 0,
            )

        val response =
            api.getSeriesV2(
                filter = filter,
                pageNumber = pageNumber,
                pageSize = pageSize,
            )

        if (!response.isSuccessful) {
            throw Exception("Error loading library series: HTTP ${response.code()} ${response.message()}")
        }

        val body = response.body().orEmpty()
        val domain = body.map { it.toDomain() }
        return cacheManager.enrichThumbnails(domain)
    }
}
