package com.iquintero.kavern.data.repository

import com.iquintero.kavern.core.network.KavitaApis
import com.iquintero.kavern.core.network.grimmory.GrimmoryServers
import com.iquintero.kavern.core.network.grimmory.grimmoryPasswordSecret
import com.iquintero.kavern.core.network.grimmory.grimmorySecret
import com.iquintero.kavern.core.network.testConnectivity
import com.iquintero.kavern.core.storage.GrimmoryConfig
import com.iquintero.kavern.core.storage.toServer
import com.iquintero.kavern.domain.model.AppConfig
import com.iquintero.kavern.domain.repository.KavitaConnectionException
import com.iquintero.kavern.domain.repository.KavitaConnectionException.Problem
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What happens when a server is set up: what is checked first, and what is saved afterwards. */
class AuthRepositoryImplTest {
    private val saved = mutableListOf<AppConfig>()
    private val connectivity = testConnectivity()
    private val grimmory = GrimmoryServers(connectivity)
    private val repository = AuthRepositoryImpl({ saved += it }, KavitaApis(connectivity.reachability), grimmory)
    private val servers = mutableListOf<LocalHttpServer>()
    private val grimmoryAccounts = mutableListOf<Pair<String, String>>()

    @After
    fun cleanUp() {
        servers.forEach { it.close() }
        grimmoryAccounts.forEach { (url, user) -> grimmory.forget(url, user) }
    }

    private fun server(answer: (Seen) -> Pair<Int, String>) = LocalHttpServer(answer).also { servers += it }

    private fun kavita(
        url: String,
        key: String = "KEY",
    ) = AppConfig(serverUrl = url, apiKey = key, imageApiKey = key, userId = 0)

    private fun grimmory(
        url: String,
        user: String = "ann",
        password: String? = "secret",
    ): AppConfig {
        grimmoryAccounts += url to user
        val secret = password?.let { grimmoryPasswordSecret(user, it) } ?: grimmorySecret(user)
        return AppConfig(serverUrl = url, apiKey = secret, imageApiKey = secret, userId = 0)
    }

    private fun problemOf(config: AppConfig): Problem? =
        try {
            runBlocking { repository.configure(config) }
            null
        } catch (e: KavitaConnectionException) {
            e.problem
        }

    // ---- what is checked before the server is asked

    @Test
    fun `an address that is not a usable URL is refused without asking anything`() {
        listOf("not a url", "https://user:pw@kavita.test", "https://kavita.test/?x=1", "https://kavita.test/#frag", "").forEach { url ->
            assertEquals(url, Problem.InvalidUrl, problemOf(kavita(url)))
        }
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `a private certificate authority needs https`() {
        val config = kavita("http://kavita.test").copy(caCertificate = "CA")
        assertEquals(Problem.InvalidUrl, problemOf(config))
    }

    @Test
    fun `a key that is empty or has characters a header cannot carry is refused`() {
        listOf("", "   ", "ke\ny", "ké").forEach { key ->
            assertEquals(key, Problem.RejectedKey, problemOf(kavita("https://kavita.test", key)))
        }
        assertTrue(saved.isEmpty())
    }

    // ---- a Kavita server

    @Test
    fun `a Kavita server that knows the key is saved with the account number it gave`() {
        val kavita = server { Pair(200, """{"id":42,"username":"ann","email":null}""") }
        val saved = runBlocking { repository.configure(kavita(kavita.url, "KEY")) }
        assertEquals(kavita(kavita.url, "KEY").copy(userId = 42), saved)
        assertEquals(listOf(saved), this.saved)
        assertEquals("the key is sent as the Kavita header", "KEY", kavita.seen.single().headers["x-api-key"])
        assertEquals("/api/Account", kavita.seen.single().path)
    }

    @Test
    fun `a Kavita server that refuses the key saves nothing`() {
        listOf(401, 403).forEach { status ->
            val kavita = server { Pair(status, "") }
            assertEquals(Problem.RejectedKey, problemOf(kavita(kavita.url)))
        }
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `a Kavita server that answers with something else is not taken for a working one`() {
        assertEquals(Problem.UnexpectedResponse, problemOf(kavita(server { Pair(500, "") }.url)))
        assertEquals(Problem.UnexpectedResponse, problemOf(kavita(server { Pair(200, """{"id":0}""") }.url)))
        assertEquals(Problem.UnexpectedResponse, problemOf(kavita(server { Pair(200, "not json") }.url)))
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `a Kavita server that cannot be reached is reported as unreachable`() {
        assertEquals(Problem.Unreachable, problemOf(kavita("http://127.0.0.1:1")))
        assertTrue(saved.isEmpty())
    }

    // ---- a Grimmory server

    private val login = """{"accessToken":"a.b.c","refreshToken":"refresh-1"}"""

    @Test
    fun `a Grimmory sign in with a password is saved as who is signed in and never the password`() {
        val grimmory = server { request -> if (request.path.endsWith("/auth/login")) Pair(200, login) else Pair(404, "") }
        val typed = grimmory(grimmory.url, "ann", "secret")
        val saved = runBlocking { repository.configure(typed) }

        assertEquals(grimmorySecret("ann"), saved.apiKey)
        assertEquals(grimmorySecret("ann"), saved.imageApiKey)
        assertFalse("the password was saved", saved.apiKey.contains("secret"))
        assertEquals(typed.serverUrl, saved.serverUrl)
        assertEquals("the same account number each time, so its downloads stay with it", (("ann".hashCode()) and Int.MAX_VALUE), saved.userId)
        assertEquals(listOf(saved), this.saved)
        val body = grimmory.seen.single().body
        assertTrue(body.contains("ann") && body.contains("secret"))
        assertEquals("a Grimmory server", "ann", (saved.toServer() as GrimmoryConfig).username)
    }

    @Test
    fun `a Grimmory server that refuses the password saves nothing`() {
        val grimmory = server { Pair(401, "{}") }
        assertEquals(Problem.RejectedKey, problemOf(grimmory(grimmory.url)))
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `a Grimmory server that is tired of failed sign ins is reported as that`() {
        val grimmory = server { Pair(429, "{}") }
        assertEquals(Problem.RateLimited, problemOf(grimmory(grimmory.url)))
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `a saved Grimmory sign in with no tokens left has to be signed in again`() {
        val grimmory = server { Pair(401, "{}") }
        assertEquals(Problem.RejectedKey, problemOf(grimmory(grimmory.url, password = null)))
    }

    @Test
    fun `a Grimmory server that cannot be reached is reported as unreachable`() {
        assertEquals(Problem.Unreachable, problemOf(grimmory("http://127.0.0.1:1")))
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `a Grimmory account number depends only on the name`() {
        val a = server { Pair(200, login) }
        val b = server { Pair(200, login) }
        val first = runBlocking { repository.configure(grimmory(a.url, "ann")) }
        val second = runBlocking { repository.configure(grimmory(b.url, "ann")) }
        assertEquals(first.userId, second.userId)
        assertNotNull(saved.firstOrNull())
    }
}
