package com.iquintero.kavern.data.repository

import com.iquintero.kavern.core.network.KavitaApis
import com.iquintero.kavern.core.network.ServerReachability
import com.iquintero.kavern.core.storage.KavitaConfig
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which routes are asked for the reading history, with what, and what is made of the answers. */
class HistoryRepositoryTest {
    private val servers = mutableListOf<LocalHttpServer>()
    private val apis = KavitaApis(ServerReachability())

    @After
    fun cleanUp() = servers.forEach { it.close() }

    private fun server(answer: (Seen) -> Pair<Int, String>) = LocalHttpServer(answer).also { servers += it }

    private fun repository(
        url: String,
        userId: Int = 7,
    ) = HistoryRepository(flowOf(KavitaConfig(url, "KEY", "KEY", userId)), apis)

    private fun page(
        number: Int,
        repository: HistoryRepository,
    ) = runBlocking { repository.page(number) }

    private fun library(id: Int) =
        """{"id":$id,"name":"L$id","type":2,"includeInDashboard":true,"includeInRecommended":true,"manageCollections":true,""" +
            """"manageReadingLists":true,"includeInSearch":true,"allowScrobbling":true,"collapseSeriesRelationships":false,""" +
            """"allowMetadataMatching":true,"enableMetadata":true,"removePrefixForSortName":false,"inheritWebLinksFromFirstChapter":false}"""

    private val libraries = "[${library(3)},${library(5)}]"

    private fun sessions(count: Int) = (1..count).joinToString(",", "[", "]") { """{"sessionId":$it,"seriesId":1,"seriesName":"Red Rising","pagesRead":3}""" }

    @Test
    fun `a page of sessions is asked for with the libraries of the account and the time zone of the phone`() {
        val kavita = server { if (it.path.endsWith("/library/libraries")) 200 to libraries else 200 to sessions(2) }
        val result = page(2, repository(kavita.url))
        assertTrue(result is HistoryPage.Sessions)
        result as HistoryPage.Sessions
        assertEquals(2, result.sessions.size)
        assertFalse("a short page is the last one", result.hasMore)
        val asked = kavita.seen.single { it.path == "/api/Stats/reading-history" }
        assertEquals("KEY", asked.headers["x-api-key"])
    }

    @Test
    fun `the page number, the size and the libraries are part of the question`() {
        val queries = mutableListOf<String>()
        val kavita =
            server {
                if (it.path.endsWith("/library/libraries")) {
                    200 to libraries
                } else {
                    queries += it.query.orEmpty()
                    200 to sessions(1)
                }
            }
        page(3, repository(kavita.url))
        val query = queries.single()
        assertTrue(query, "PageNumber=3" in query && "PageSize=100" in query)
        assertTrue(query, "Libraries=3" in query && "Libraries=5" in query)
        assertTrue(query, "TimeZoneId=" in query)
    }

    @Test
    fun `a full page means there may be another`() {
        val kavita = server { if (it.path.endsWith("/library/libraries")) 200 to libraries else 200 to sessions(HistoryRepository.PAGE_SIZE) }
        assertTrue((page(1, repository(kavita.url)) as HistoryPage.Sessions).hasMore)
    }

    @Test
    fun `sessions are still asked for when the libraries cannot be listed`() {
        val kavita = server { if (it.path.endsWith("/library/libraries")) 500 to "" else 200 to sessions(1) }
        assertTrue(page(1, repository(kavita.url)) is HistoryPage.Sessions)
    }

    @Test
    fun `a server from before the sessions route is asked for the old history of the account`() {
        val kavita =
            server {
                when {
                    it.path.endsWith("/library/libraries") -> 200 to libraries
                    it.path == "/api/Stats/reading-history" -> 404 to ""
                    it.path == "/api/Stats/user/reading-history" -> 200 to """[{"seriesId":1,"seriesName":"Red Rising","chapterId":9}]"""
                    else -> 500 to ""
                }
            }
        val result = page(1, repository(kavita.url, userId = 7))
        assertTrue(result is HistoryPage.Legacy)
        assertEquals(1, (result as HistoryPage.Legacy).events.size)
        assertEquals("userId=7", kavita.seen.last { it.path == "/api/Stats/user/reading-history" }.query)
        assertTrue("the account was not asked for its number when it was known", kavita.seen.none { it.path == "/api/Account" })
    }

    @Test
    fun `the account number is asked for when it is not known yet`() {
        val kavita =
            server {
                when {
                    it.path.endsWith("/library/libraries") -> 200 to libraries
                    it.path == "/api/Stats/reading-history" -> 404 to ""
                    it.path == "/api/Account" -> 200 to """{"id":42,"username":"ann","email":null}"""
                    it.path == "/api/Stats/user/reading-history" -> 200 to "[]"
                    else -> 500 to ""
                }
            }
        page(1, repository(kavita.url, userId = 0))
        assertEquals("userId=42", kavita.seen.last { it.path == "/api/Stats/user/reading-history" }.query)
    }

    @Test
    fun `an error from the server is reported with its status, and the old route is not tried`() {
        val kavita = server { if (it.path.endsWith("/library/libraries")) 200 to libraries else 500 to "" }
        val result = page(1, repository(kavita.url))
        assertEquals(HistoryPage.Failed(500, null), result)
        assertTrue(kavita.seen.none { it.path == "/api/Stats/user/reading-history" })
    }

    @Test
    fun `an error from the old route is reported too`() {
        val kavita =
            server {
                when (it.path) {
                    "/api/Stats/reading-history" -> 404 to ""
                    "/api/Stats/user/reading-history" -> 403 to ""
                    else -> 200 to libraries
                }
            }
        assertEquals(HistoryPage.Failed(403, null), page(1, repository(kavita.url)))
    }

    @Test
    fun `a server that cannot be reached is reported with what went wrong`() {
        val result = page(1, repository("http://127.0.0.1:1"))
        assertTrue(result is HistoryPage.Failed)
        result as HistoryPage.Failed
        assertNull(result.httpStatus)
        assertNotNull(result.message)
    }
}
