package com.iquintero.kavern.data.repository

import com.iquintero.kavern.core.logging.LoggingManager
import com.iquintero.kavern.core.network.ServerConnectivity
import com.iquintero.kavern.core.network.ServerReachability
import com.iquintero.kavern.core.network.networkStatus
import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.data.api.KavitaApis
import com.iquintero.kavern.data.cache.CacheManager
import com.iquintero.kavern.domain.model.filter.SeriesQuery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Proxy

/**
 * That a repository asks the server only when the one shared answer says it can be used, and learns from what happens to its own
 * calls. Series is the one that is tried here; the others check the same thing the same way.
 */
class SeriesRepositoryImplTest {
    private val scope = CoroutineScope(Job())
    private val network = MutableStateFlow(networkStatus())
    private val reachability = ServerReachability(scope = scope)
    private val connectivity = ServerConnectivity(network, reachability)
    private val servers = mutableListOf<LocalHttpServer>()
    private val noCache = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(CacheManager::class.java)) { _, _, _ -> null } as CacheManager

    @Before
    fun quietLog() = LoggingManager.setErrorsEnabled(false)

    @After
    fun cleanUp() {
        LoggingManager.setErrorsEnabled(true)
        servers.forEach { it.close() }
        scope.cancel()
    }

    private fun server() = LocalHttpServer { 200 to "[]" }.also { servers += it }

    private fun repository(url: String) = SeriesRepositoryImpl(flowOf(KavitaConfig(url, "KEY", "KEY", 1)), KavitaApis(reachability), connectivity, noCache)

    private fun SeriesRepositoryImpl.list(): Result<List<*>> = runCatching { runBlocking { getSeries(SeriesQuery(), prefetchThumbnails = false) } }

    @Test
    fun `a server that can be used is asked`() {
        val kavita = server()
        assertTrue(repository(kavita.url).list().isSuccess)
        assertEquals(1, kavita.seen.size)
        assertEquals("KEY", kavita.seen.single().headers["x-api-key"])
    }

    @Test
    fun `a server nobody has tried yet is asked`() {
        val kavita = server()
        repository(kavita.url).list()
        assertEquals(1, kavita.seen.size)
    }

    @Test
    fun `no network and the user's offline mode both keep the app from asking`() {
        val kavita = server()
        val repository = repository(kavita.url)
        network.value = networkStatus(online = false)
        assertOffline(repository.list())
        network.value = networkStatus(offlineMode = true)
        assertOffline(repository.list())
        assertTrue("the server was asked", kavita.seen.isEmpty())
    }

    @Test
    fun `a server known not to answer is not waited for`() {
        val kavita = server()
        reachability.markUnreachable()
        assertOffline(repository(kavita.url).list())
        assertTrue(kavita.seen.isEmpty())
    }

    @Test
    fun `the server is asked again as soon as the connection is back`() {
        val kavita = server()
        val repository = repository(kavita.url)
        network.value = networkStatus(online = false)
        assertOffline(repository.list())
        network.value = networkStatus()
        assertTrue(repository.list().isSuccess)
        assertEquals(1, kavita.seen.size)
    }

    @Test
    fun `a server that cannot be connected to is only tried once, then not waited for`() {
        val repository = repository("http://127.0.0.1:1")
        val first = repository.list()
        assertTrue("the first try has to find out", first.isFailure && first.exceptionOrNull()?.message != "Offline")
        assertTrue("its own failed call told the app", reachability.isUnreachable())
        assertOffline(repository.list())
    }

    @Test
    fun `the book to read next in a series is the one the server names as the continue point`() {
        val kavita = LocalHttpServer { 200 to """{"id":77,"title":"Golden Son"}""" }.also { servers += it }
        assertEquals(77, runBlocking { repository(kavita.url).getContinueChapterId(5) })
        assertEquals("seriesId=5", kavita.seen.single().query)
    }

    @Test
    fun `no book is named when the server cannot say or cannot be used`() {
        val failing = LocalHttpServer { 404 to "" }.also { servers += it }
        assertEquals(null, runBlocking { repository(failing.url).getContinueChapterId(5) })
        val kavita = server()
        network.value = networkStatus(online = false)
        assertEquals(null, runBlocking { repository(kavita.url).getContinueChapterId(5) })
        assertTrue(kavita.seen.isEmpty())
    }

    private fun assertOffline(result: Result<List<*>>) {
        val error = result.exceptionOrNull()
        assertTrue("expected the offline error, got $error", error is IOException && error.message == "Offline")
    }
}
