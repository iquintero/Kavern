package com.iquintero.kavern.data.repository

import com.iquintero.kavern.core.network.KavitaApis
import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.data.api.dto.CollectionDto
import com.iquintero.kavern.data.api.dto.DecodeFilterRequest
import com.iquintero.kavern.data.api.dto.FilterDefinitionDto
import com.iquintero.kavern.data.api.dto.LanguageDto
import com.iquintero.kavern.data.api.dto.LibraryDto
import com.iquintero.kavern.data.api.dto.NamedDto
import com.iquintero.kavern.data.mapper.toSmartFilter
import com.iquintero.kavern.domain.model.filter.SmartFilter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/** What the filters of the Browse page offer to choose from. A list the server did not give is empty. */
data class BrowseMetadata(
    val languages: List<LanguageDto>,
    val collections: List<CollectionDto>,
    val libraries: List<LibraryDto>,
    val smartFilters: List<FilterDefinitionDto>,
    val tags: List<NamedDto>,
    val genres: List<NamedDto>,
)

/** The choices behind the filters of the Browse page, and the saved ("smart") filters of the account. */
class BrowseMetadataRepository internal constructor(
    private val configFlow: Flow<KavitaConfig>,
    private val apis: KavitaApis,
) {
    /** Everything the filters offer. Tags and genres are those of [selectedLibraryIds], or of every library when none is chosen. */
    suspend fun load(selectedLibraryIds: List<Int>): BrowseMetadata {
        val api = apis.createAuthenticated(configFlow.first())
        val languages = api.getLanguagesMeta().body().orEmpty()
        val collections = api.getOwnedCollections(true).body().orEmpty()
        val libraries = api.getLibrariesFilter().body().orEmpty()
        val smart = api.getFilters().body().orEmpty()
        val ids = selectedLibraryIds.ifEmpty { libraries.map { it.id } }.joinToString(",")
        val tags = if (ids.isNotEmpty()) api.getTagsForLibraries(ids).body().orEmpty() else emptyList()
        val genres = if (ids.isNotEmpty()) api.getGenresForLibraries(ids).body().orEmpty() else emptyList()
        return BrowseMetadata(languages, collections, libraries, smart, tags, genres)
    }

    /** What a saved filter stands for, or null when the server could not tell. */
    suspend fun decode(encodedFilter: String): SmartFilter? =
        apis
            .createAuthenticated(configFlow.first())
            .decodeFilter(DecodeFilterRequest(encodedFilter))
            .body()
            ?.toSmartFilter()
}
