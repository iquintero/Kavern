package com.iquintero.kavern.data.repository

import com.iquintero.kavern.core.network.KavitaApis
import com.iquintero.kavern.core.network.ServerReachability
import com.iquintero.kavern.core.storage.KavitaConfig
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class SeriesDetailRepositoryTest {
    private val servers = mutableListOf<LocalHttpServer>()

    @After
    fun cleanUp() = servers.forEach { it.close() }

    private fun server(answer: (Seen) -> Pair<Int, String>) = LocalHttpServer(answer).also { servers += it }

    private fun repository(url: String) = SeriesDetailRepository(flowOf(KavitaConfig(url, "KEY", "KEY", 1)), KavitaApis(ServerReachability()))

    private fun <T> run(block: suspend () -> T) = runBlocking { block() }

    // ---- the page

    @Test
    fun `a part that fails is left out and named, the others still come`() {
        val kavita =
            server {
                when (it.path) {
                    "/api/want-to-read" -> 200 to "true"
                    "/api/reader/has-progress" -> 200 to "false"
                    else -> 500 to ""
                }
            }
        val loaded = run { repository(kavita.url).load(seriesId = 4) }
        assertEquals(true, loaded.detail.wantToRead)
        assertEquals(false, loaded.detail.hasProgress)
        assertNull(loaded.detail.series)
        assertTrue(loaded.errors.any { it.startsWith("series: HTTP 500") })
        assertTrue(loaded.errors.any { it.startsWith("metadata: HTTP 500") })
        assertFalse("a part that worked is not an error", loaded.errors.any { it.startsWith("wantToRead") })
    }

    @Test
    fun `every part is asked for the series`() {
        val kavita = server { 500 to "" }
        run { repository(kavita.url).load(seriesId = 4) }
        val asked = kavita.seen.map { it.path }.toSet()
        listOf(
            "/api/Series/4",
            "/api/Series/metadata",
            "/api/want-to-read",
            "/api/ReadingList/lists-for-series",
            "/api/Collection/all-series",
            "/api/reader/series-bookmarks",
            "/api/Annotation/all-for-series",
            "/api/reader/time-left",
            "/api/reader/has-progress",
            "/api/reader/continue-point",
            "/api/Series/series-detail",
            "/api/Series/all-related",
            "/api/Rating/overall-series",
            "/api/library/libraries",
        ).forEach { assertTrue("$it was not asked for", it in asked) }
        assertTrue("every one of them is for series 4", kavita.seen.filter { "seriesId" in it.query.orEmpty() }.all { "seriesId=4" in it.query.orEmpty() })
    }

    @Test
    fun `the extras for Kavita plus are not asked for without the library of the series`() {
        val kavita = server { 500 to "" }
        run { repository(kavita.url).load(seriesId = 4) }
        assertTrue(kavita.seen.none { it.path.contains("plus", ignoreCase = true) })
    }

    @Test
    fun `a server that cannot be reached fails the load`() {
        try {
            run { repository("http://127.0.0.1:1").load(seriesId = 4) }
            fail("a page came back")
        } catch (_: IOException) {
        }
    }

    // ---- collections

    @Test
    fun `a series is added to a collection by its id and title`() {
        val kavita = server { 200 to "" }
        assertEquals(ChangeResult.Done, run { repository(kavita.url).addToCollection(seriesId = 4, collectionId = 7, title = "Favourites") })
        val request = kavita.seen.single()
        assertEquals("/api/Collection/update-for-series", request.path)
        assertTrue(request.body, "\"collectionTagId\":7" in request.body && "Favourites" in request.body && "[4]" in request.body)
    }

    @Test
    fun `a new collection is a collection with no id`() {
        val kavita = server { 200 to "" }
        run { repository(kavita.url).createCollection(seriesId = 4, title = "New") }
        assertTrue(kavita.seen.single().body, "\"collectionTagId\":0" in kavita.seen.single().body)
    }

    @Test
    fun `a series is taken out of a collection`() {
        val kavita = server { 200 to "" }
        run { repository(kavita.url).removeFromCollection(seriesId = 4, collectionId = 7, title = "Favourites") }
        val request = kavita.seen.single()
        assertEquals("/api/Collection/update-series", request.path)
        assertTrue(request.body, "seriesIdsToRemove" in request.body && "[4]" in request.body && "\"id\":7" in request.body)
    }

    @Test
    fun `the collections that hold a series are listed, or not known`() {
        val kavita = server { if (it.path == "/api/Collection/all-series") 200 to """[{"id":7},{"id":9}]""" else 500 to "" }
        assertEquals(setOf(7, 9), run { repository(kavita.url).collectionIdsOf(4) })
        val failing = server { 500 to "" }
        assertNull(run { repository(failing.url).collectionIdsOf(4) })
    }

    // ---- want to read, read state

    @Test
    fun `want to read is added or taken away`() {
        val kavita = server { 200 to "" }
        run { repository(kavita.url).setWantToRead(4, want = true) }
        run { repository(kavita.url).setWantToRead(4, want = false) }
        assertEquals(listOf("/api/want-to-read/add-series", "/api/want-to-read/remove-series"), kavita.seen.map { it.path })
    }

    @Test
    fun `a series is marked read or unread`() {
        val kavita = server { 200 to "" }
        run { repository(kavita.url).markSeriesRead(4, read = true) }
        run { repository(kavita.url).markSeriesRead(4, read = false) }
        assertEquals(listOf("/api/reader/mark-read", "/api/reader/mark-unread"), kavita.seen.map { it.path })
        assertTrue(kavita.seen.all { "\"seriesId\":4" in it.body })
    }

    @Test
    fun `a change the server turns down says so`() {
        val kavita = server { 403 to "" }
        val result = run { repository(kavita.url).markSeriesRead(4, read = true) }
        assertTrue(result is ChangeResult.Rejected)
        assertEquals(403, (result as ChangeResult.Rejected).code)
    }
}
