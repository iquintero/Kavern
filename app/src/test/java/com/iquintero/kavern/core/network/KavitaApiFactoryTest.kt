package com.iquintero.kavern.core.network

import com.iquintero.kavern.core.storage.KavitaConfig
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class KavitaApiFactoryTest {
    private fun config(
        apiKey: String = "key",
        url: String = "https://kavita.test",
    ) = KavitaConfig(serverUrl = url, apiKey = apiKey, imageApiKey = apiKey, userId = 1)

    @Test
    fun `the same settings get the same client, so connections are reused`() {
        assertSame(KavitaApiFactory.createAuthenticated(config()), KavitaApiFactory.createAuthenticated(config()))
    }

    @Test
    fun `a changed key or server gets its own client`() {
        val base = KavitaApiFactory.createAuthenticated(config())
        assertNotSame(base, KavitaApiFactory.createAuthenticated(config(apiKey = "other")))
        assertNotSame(base, KavitaApiFactory.createAuthenticated(config(url = "https://elsewhere.test")))
    }

    @Test
    fun `a client that follows redirects is not one that does not`() {
        val config = config()
        assertNotSame(
            KavitaApiFactory.createAuthenticated(config, followRedirects = true),
            KavitaApiFactory.createAuthenticated(config, followRedirects = false),
        )
        assertSame(
            KavitaApiFactory.createAuthenticated(config, followRedirects = false),
            KavitaApiFactory.createAuthenticated(config, followRedirects = false),
        )
    }

    @Test
    fun `only a few clients are kept, the one used longest ago goes first`() {
        val first = KavitaApiFactory.createAuthenticated(config(apiKey = "k0"))
        repeat(10) { KavitaApiFactory.createAuthenticated(config(apiKey = "k${it + 1}")) }
        assertNotSame("the oldest was kept for ever", first, KavitaApiFactory.createAuthenticated(config(apiKey = "k0")))
    }

    @Test
    fun `a client in use is kept while others come and go`() {
        val busy = config(apiKey = "busy")
        val kept = KavitaApiFactory.createAuthenticated(busy)
        repeat(10) {
            KavitaApiFactory.createAuthenticated(config(apiKey = "x$it"))
            KavitaApiFactory.createAuthenticated(busy)
        }
        assertSame(kept, KavitaApiFactory.createAuthenticated(busy))
    }
}
