package com.iquintero.kavern.data.repository

import com.iquintero.kavern.core.network.KavitaApis
import com.iquintero.kavern.core.network.ServerReachability
import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.domain.model.filter.KavitaCombination
import com.iquintero.kavern.domain.model.filter.KavitaSortField
import com.iquintero.kavern.domain.model.filter.SmartFilter
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowseMetadataRepositoryTest {
    private val servers = mutableListOf<LocalHttpServer>()

    @After
    fun cleanUp() = servers.forEach { it.close() }

    private fun library(id: Int) =
        """{"id":$id,"name":"L$id","type":2,"includeInDashboard":true,"includeInRecommended":true,"manageCollections":true,""" +
            """"manageReadingLists":true,"includeInSearch":true,"allowScrobbling":true,"collapseSeriesRelationships":false,""" +
            """"allowMetadataMatching":true,"enableMetadata":true,"removePrefixForSortName":false,"inheritWebLinksFromFirstChapter":false}"""

    private fun server(libraries: List<Int> = listOf(3, 5)): LocalHttpServer =
        LocalHttpServer {
            when (it.path) {
                "/api/library/libraries" -> 200 to libraries.joinToString(",", "[", "]") { id -> library(id) }
                "/api/metadata/languages" -> 200 to """[{"isoCode":"en","title":"English"}]"""
                "/api/Collection" -> 200 to """[{"id":1,"title":"Favourites"}]"""
                "/api/Filter" -> 200 to """[{"id":9,"name":"Unread","filter":"abc"}]"""
                "/api/Metadata/tags" -> 200 to """[{"id":1,"title":"Epic"}]"""
                "/api/Metadata/genres" -> 200 to """[{"id":2,"title":"Sci-fi"}]"""
                "/api/Filter/decode" -> 200 to """{"statements":[],"combination":0,"sortOptions":{"sortField":1,"isAscending":true}}"""
                else -> 404 to ""
            }
        }.also { servers += it }

    private fun repository(url: String) = BrowseMetadataRepository(flowOf(KavitaConfig(url, "KEY", "KEY", 1)), KavitaApis(ServerReachability()))

    @Test
    fun `everything the filters offer is returned together`() {
        val kavita = server()
        val loaded = runBlocking { repository(kavita.url).load(emptyList()) }
        assertEquals("English", loaded.languages.single().title)
        assertEquals("Favourites", loaded.collections.single().title)
        assertEquals(listOf(3, 5), loaded.libraries.map { it.id })
        assertEquals("Unread", loaded.smartFilters.single().name)
        assertEquals("Epic", loaded.tags.single().title)
        assertEquals("Sci-fi", loaded.genres.single().title)
    }

    @Test
    fun `tags and genres are those of the libraries chosen`() {
        val kavita = server()
        runBlocking { repository(kavita.url).load(listOf(5)) }
        assertEquals("libraryIds=5", kavita.seen.single { it.path == "/api/Metadata/tags" }.query)
        assertEquals("libraryIds=5", kavita.seen.single { it.path == "/api/Metadata/genres" }.query)
    }

    @Test
    fun `with no library chosen they are those of every library`() {
        val kavita = server()
        runBlocking { repository(kavita.url).load(emptyList()) }
        assertEquals("libraryIds=3%2C5", kavita.seen.single { it.path == "/api/Metadata/tags" }.query)
    }

    @Test
    fun `with no libraries at all tags and genres are not asked for`() {
        val kavita = server(libraries = emptyList())
        val loaded = runBlocking { repository(kavita.url).load(emptyList()) }
        assertTrue(loaded.tags.isEmpty() && loaded.genres.isEmpty())
        assertTrue(kavita.seen.none { it.path.startsWith("/api/Metadata") })
    }

    @Test
    fun `a saved filter is decoded by the server`() {
        val kavita = server()
        val decoded = runBlocking { repository(kavita.url).decode("abc") }
        assertEquals(SmartFilter(emptyList(), KavitaCombination.MatchAny, KavitaSortField.SortName, sortDescending = false), decoded)
        val request = kavita.seen.single { it.path == "/api/Filter/decode" }
        assertEquals("POST", request.method)
        assertTrue(request.body, "abc" in request.body)
    }
}
