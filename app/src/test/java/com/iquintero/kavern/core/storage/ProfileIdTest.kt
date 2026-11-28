package com.iquintero.kavern.core.storage

import com.iquintero.kavern.core.network.grimmory.grimmoryPasswordSecret
import com.iquintero.kavern.core.network.grimmory.grimmorySecret
import com.iquintero.kavern.domain.model.AppConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The profile id names the database and the downloads of an account on a server. If it changed, people would find their
 * downloads and cached lists gone, so these values are fixed: they were worked out apart from the code.
 */
class ProfileIdTest {
    private fun kavita(
        url: String = "https://kavita.test",
        key: String = "KEY123",
        user: Int = 7,
    ) = AppConfig(serverUrl = url, apiKey = key, imageApiKey = key, userId = user)

    @Test
    fun `a signed in account is named by its server and its number`() {
        assertEquals("5f2a8b761f5872fe71ec4b6ff56e74c47035667f939c9f1c74f1ccab24ac865e", kavita().profileId())
    }

    @Test
    fun `an account whose number is not known yet is named by its key`() {
        assertEquals("7ea01713747264cc7177922c546071c1a2df752a38e541e45013933e155b2a36", kavita(user = 0).profileId())
    }

    @Test
    fun `a trailing slash does not make another server`() {
        assertEquals(kavita(url = "https://kavita.test").profileId(), kavita(url = "https://kavita.test/").profileId())
    }

    @Test
    fun `a server under a path is not the server at its root`() {
        assertEquals("496f4fa8d4074cf974a56a1f42ad00b706ee3f421a7ff5fcd4dc792525711dbd", kavita(url = "https://kavita.test/kavita").profileId())
        assertNotEquals(kavita().profileId(), kavita(url = "https://kavita.test/kavita").profileId())
    }

    @Test
    fun `changing the key of a known account keeps its profile`() {
        assertEquals(kavita(key = "OLD").profileId(), kavita(key = "NEW").profileId())
    }

    @Test
    fun `the name can be asked for by key even when the number is known`() {
        assertNotEquals(kavita().profileId(), kavita().profileId(useAccountId = false))
    }

    @Test
    fun `a Grimmory account is named by its server and its stand in number`() {
        val saved = AppConfig("https://books.test", grimmorySecret("ann"), grimmorySecret("ann"), userId = 424242)
        assertEquals("428d1f428dde5ad10fac97e82c01dbe87b390130906ca498ad7bab9f58cdbf83", saved.profileId())
    }

    @Test
    fun `dropping an old save's password does not move a Grimmory account to another profile`() {
        val withPassword = AppConfig("https://books.test", grimmoryPasswordSecret("ann", "pw"), grimmorySecret("ann"), userId = 424242)
        val without = withPassword.copy(apiKey = grimmorySecret("ann"))
        assertEquals(withPassword.profileId(), without.profileId())
    }
}
