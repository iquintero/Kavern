package com.iquintero.kavern.data.repository

import com.iquintero.kavern.core.network.KavitaApis
import com.iquintero.kavern.core.network.ServerReachability
import com.iquintero.kavern.core.storage.KavitaConfig
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class StatsRepositoryTest {
    private val servers = mutableListOf<LocalHttpServer>()

    @After
    fun cleanUp() = servers.forEach { it.close() }

    private fun server(answer: (Seen) -> Pair<Int, String>) = LocalHttpServer(answer).also { servers += it }

    private fun repository(
        url: String,
        userId: Int,
    ) = StatsRepository(flowOf(KavitaConfig(url, "KEY", "KEY", userId)), KavitaApis(ServerReachability()))

    private val everything: (Seen) -> Pair<Int, String> = {
        when {
            it.path == "/api/Account" -> 200 to """{"id":42,"username":"ann","email":null}"""
            it.path.endsWith("/read") -> 200 to "{}"
            it.path.endsWith("/reading-count-by-day") -> 200 to "[]"
            else -> 200 to "[]"
        }
    }

    @Test
    fun `everything is asked for the account, the days by the last thirty`() {
        val kavita = server(everything)
        runBlocking { repository(kavita.url, userId = 7).load() }
        val paths = kavita.seen.map { it.path }
        assertEquals(
            setOf("/api/Stats/user/7/read", "/api/Stats/reading-count-by-day", "/api/Stats/pages-per-year", "/api/Stats/words-per-year"),
            paths.toSet(),
        )
        assertEquals("userId=7&days=30", kavita.seen.single { it.path.endsWith("by-day") }.query)
        assertTrue("the account was asked for its number though it was known", "/api/Account" !in paths)
    }

    @Test
    fun `the account number is asked for when it is not known yet`() {
        val kavita = server(everything)
        runBlocking { repository(kavita.url, userId = 0).load() }
        assertTrue(kavita.seen.any { it.path == "/api/Account" })
        assertTrue(kavita.seen.any { it.path == "/api/Stats/user/42/read" })
        assertEquals("userId=42", kavita.seen.single { it.path.endsWith("pages-per-year") }.query)
    }

    @Test
    fun `what the server gives is returned`() {
        val kavita =
            server {
                when {
                    it.path.endsWith("/pages-per-year") -> 200 to """[{"value":2026,"count":1200}]"""
                    else -> everything(it)
                }
            }
        val stats = runBlocking { repository(kavita.url, 7).load() }
        assertEquals(1, stats.pagesPerYear.size)
        assertEquals(2026, stats.pagesPerYear.single().value)
    }

    @Test
    fun `a part the server refuses is empty and the rest is still returned`() {
        val kavita = server { if (it.path.endsWith("/words-per-year")) 403 to "" else everything(it) }
        val stats = runBlocking { repository(kavita.url, 7).load() }
        assertTrue(stats.wordsPerYear.isEmpty())
        assertTrue(stats.user != null)
    }

    @Test
    fun `a server that cannot be reached fails the whole load`() {
        try {
            runBlocking { repository("http://127.0.0.1:1", 7).load() }
            fail("a load of nothing came back")
        } catch (_: java.io.IOException) {
        }
    }
}
