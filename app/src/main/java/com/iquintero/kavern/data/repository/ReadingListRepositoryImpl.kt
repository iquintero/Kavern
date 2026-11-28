package com.iquintero.kavern.data.repository

import com.iquintero.kavern.core.network.KavitaApis
import com.iquintero.kavern.core.network.ServerConnectivity
import com.iquintero.kavern.core.storage.AppPreferences
import com.iquintero.kavern.data.mapper.toDomain
import com.iquintero.kavern.domain.model.ReadingList
import com.iquintero.kavern.domain.repository.ReadingListRepository
import kotlinx.coroutines.flow.first
import java.io.IOException

class ReadingListRepositoryImpl(
    private val appPreferences: AppPreferences,
    private val apis: KavitaApis,
    private val connectivity: ServerConnectivity,
) : ReadingListRepository {
    override suspend fun getReadingLists(
        includePromoted: Boolean,
        sortByLastModified: Boolean,
        pageNumber: Int,
        pageSize: Int,
    ): List<ReadingList> {
        val config = appPreferences.kavitaConfigFlow.first()
        if (!config.isConfigured) return emptyList()

        if (!connectivity.canUseServer()) throw IOException("Offline")

        val api = apis.createAuthenticated(config)
        val response =
            api.getReadingLists(
                includePromoted = includePromoted,
                sortByLastModified = sortByLastModified,
                pageNumber = pageNumber,
                pageSize = pageSize,
            )

        if (!response.isSuccessful) {
            val body = response.errorBody()?.string()
            throw Exception("Error loading reading lists: HTTP ${response.code()} ${response.message()} body=$body")
        }

        val dtos = response.body() ?: emptyList()
        return dtos.map { it.toDomain() }
    }
}
