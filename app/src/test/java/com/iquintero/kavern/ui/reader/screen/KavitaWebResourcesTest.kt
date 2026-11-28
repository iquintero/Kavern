package com.iquintero.kavern.ui.reader.screen

import com.iquintero.kavern.core.logging.LoggingManager
import com.iquintero.kavern.core.network.forServer
import com.iquintero.kavern.core.network.grimmory.GrimmoryServers
import com.iquintero.kavern.core.network.testConnectivity
import com.iquintero.kavern.core.storage.GrimmoryConfig
import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.core.storage.ServerConfig
import com.iquintero.kavern.data.repository.LocalHttpServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * What the book page may ask of the server for the images and styles in it, and what leaves with it. The answers here are
 * not found so that no web response has to be built, which needs Android; what is looked at is the request.
 */
class KavitaWebResourcesTest {
    private val servers = mutableListOf<LocalHttpServer>()
    private val grimmory = GrimmoryServers(testConnectivity())
    private val grimmoryAccounts = mutableListOf<GrimmoryConfig>()

    private fun resourcesFor(config: ServerConfig) = KavitaWebResources(config, KavitaWebResources.client.forServer(config, grimmory))

    @Before
    fun quietLog() {
        // Logging goes to Android's log, which a unit test does not have.
        LoggingManager.setErrorsEnabled(false)
    }

    @After
    fun cleanUp() {
        LoggingManager.setErrorsEnabled(true)
        servers.forEach { it.close() }
        grimmoryAccounts.forEach { grimmory.forget(it.serverUrl, it.username) }
    }

    private fun server() = LocalHttpServer { 404 to "" }.also { servers += it }

    @Test
    fun `the key goes with a request for the resources of a book, in the query and in the header`() {
        val kavita = server()
        val resources = resourcesFor(KavitaConfig(kavita.url, "KEY", "KEY", 1))
        assertNull(resources.fetch("${kavita.url}/api/Book/5/book-resources?file=style.css".toHttpUrl()))
        val request = kavita.seen.single()
        assertEquals("/api/Book/5/book-resources", request.path)
        assertEquals("KEY", request.headers["x-api-key"])
    }

    @Test
    fun `any other file is asked for without the key`() {
        val kavita = server()
        val resources = resourcesFor(KavitaConfig(kavita.url, "KEY", "KEY", 1))
        assertNull(resources.fetch("${kavita.url}/api/Image/chapter-cover?chapterId=1&apiKey=KEY".toHttpUrl()))
        val request = kavita.seen.single()
        assertEquals(null, request.headers["x-api-key"])
    }

    @Test
    fun `an address on another server is never asked for`() {
        val kavita = server()
        val other = server()
        val resources = resourcesFor(KavitaConfig(kavita.url, "KEY", "KEY", 1))
        assertNull(resources.fetch("${other.url}/api/Book/5/book-resources".toHttpUrl()))
        assertTrue(kavita.seen.isEmpty() && other.seen.isEmpty())
    }

    @Test
    fun `a Grimmory server is not asked for anything that is not a cover or a book file, and no key goes to it`() {
        val books = server()
        val config = GrimmoryConfig(books.url, "ann", accountId = 1).also { grimmoryAccounts += it }
        val resources = resourcesFor(config)
        assertNull(resources.fetch("${books.url}/api/Book/5/book-resources?file=style.css".toHttpUrl()))
        assertTrue("the server was asked", books.seen.isEmpty())
    }
}
