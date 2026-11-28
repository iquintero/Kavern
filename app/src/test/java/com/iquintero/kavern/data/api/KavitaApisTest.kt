package com.iquintero.kavern.data.api

import com.iquintero.kavern.core.network.ServerReachability
import com.iquintero.kavern.core.storage.KavitaConfig
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class KavitaApisTest {
    private val apis = KavitaApis(ServerReachability())

    private fun config(
        apiKey: String = "key",
        url: String = "https://kavita.test",
    ) = KavitaConfig(serverUrl = url, apiKey = apiKey, imageApiKey = apiKey, userId = 1)

    @Test
    fun `the same settings get the same client, so connections are reused`() {
        assertSame(apis.createAuthenticated(config()), apis.createAuthenticated(config()))
    }

    @Test
    fun `a changed key or server gets its own client`() {
        val base = apis.createAuthenticated(config())
        assertNotSame(base, apis.createAuthenticated(config(apiKey = "other")))
        assertNotSame(base, apis.createAuthenticated(config(url = "https://elsewhere.test")))
    }

    @Test
    fun `a client that follows redirects is not one that does not`() {
        val config = config()
        assertNotSame(
            apis.createAuthenticated(config, followRedirects = true),
            apis.createAuthenticated(config, followRedirects = false),
        )
        assertSame(
            apis.createAuthenticated(config, followRedirects = false),
            apis.createAuthenticated(config, followRedirects = false),
        )
    }

    @Test
    fun `only a few clients are kept, the one used longest ago goes first`() {
        val first = apis.createAuthenticated(config(apiKey = "k0"))
        repeat(10) { apis.createAuthenticated(config(apiKey = "k${it + 1}")) }
        assertNotSame("the oldest was kept for ever", first, apis.createAuthenticated(config(apiKey = "k0")))
    }

    @Test
    fun `a client in use is kept while others come and go`() {
        val busy = config(apiKey = "busy")
        val kept = apis.createAuthenticated(busy)
        repeat(10) {
            apis.createAuthenticated(config(apiKey = "x$it"))
            apis.createAuthenticated(busy)
        }
        assertSame(kept, apis.createAuthenticated(busy))
    }
}
