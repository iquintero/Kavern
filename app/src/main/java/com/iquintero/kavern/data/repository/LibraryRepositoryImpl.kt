package com.iquintero.kavern.data.repository

import com.iquintero.kavern.core.network.KavitaApis
import com.iquintero.kavern.core.network.ServerConnectivity
import com.iquintero.kavern.core.storage.AppPreferences
import com.iquintero.kavern.data.mapper.toDomain
import com.iquintero.kavern.domain.model.Library
import com.iquintero.kavern.domain.repository.LibraryRepository
import kotlinx.coroutines.flow.first
import java.io.IOException

class LibraryRepositoryImpl(
    private val appPreferences: AppPreferences,
    private val apis: KavitaApis,
    private val connectivity: ServerConnectivity,
) : LibraryRepository {
    override suspend fun getLibraries(): List<Library> {
        val config = appPreferences.kavitaConfigFlow.first()

        if (!config.isConfigured) {
            return emptyList()
        }

        if (!connectivity.canUseServer()) {
            throw IOException("Offline")
        }

        val api =
            apis.createAuthenticated(config)

        val response = api.getLibrariesFilter()

        if (!response.isSuccessful) {
            throw Exception("HTTP ${response.code()} ${response.message()}")
        }

        val dtos = response.body() ?: emptyList()
        return dtos.map { it.toDomain() }
    }

    override suspend fun hasLibraryAccess(libraryId: Int): Boolean {
        val config = appPreferences.kavitaConfigFlow.first()

        if (!config.isConfigured) {
            return false
        }

        if (!connectivity.canUseServer()) {
            throw IOException("Offline")
        }

        val api =
            apis.createAuthenticated(config)

        val response = api.hasLibraryAccess(libraryId)

        if (!response.isSuccessful) {
            throw Exception("Error checking library access: HTTP ${response.code()} ${response.message()}")
        }

        return response.body() ?: false
    }
}
