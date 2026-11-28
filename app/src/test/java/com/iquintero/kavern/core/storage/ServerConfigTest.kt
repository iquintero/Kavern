package com.iquintero.kavern.core.storage

import com.iquintero.kavern.core.network.grimmory.grimmoryPasswordSecret
import com.iquintero.kavern.core.network.grimmory.grimmorySecret
import com.iquintero.kavern.domain.model.AppConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerConfigTest {
    private val kavitaSaved = AppConfig("https://kavita.test", "KEY", "IMG", userId = 7, caCertificate = "CA")
    private val grimmorySaved = AppConfig("https://books.test", grimmorySecret("ann"), grimmorySecret("ann"), userId = 424242)

    @Test
    fun `nothing saved is no server`() {
        assertNull(AppConfig(serverUrl = "", apiKey = "", imageApiKey = "", userId = 0).toServer())
        assertNull(AppConfig("https://kavita.test", apiKey = "", imageApiKey = "", userId = 0).toServer())
        assertNull(AppConfig(serverUrl = "", apiKey = "KEY", imageApiKey = "", userId = 0).toServer())
    }

    @Test
    fun `a saved Kavita server is read with all its settings`() {
        assertEquals(KavitaConfig("https://kavita.test", "KEY", "IMG", 7, "CA"), kavitaSaved.toServer())
    }

    @Test
    fun `a saved Kavita server is saved back unchanged`() {
        assertEquals(kavitaSaved, (kavitaSaved.toServer() as KavitaConfig).toStored())
    }

    @Test
    fun `a saved Grimmory sign in is read as who is signed in`() {
        assertEquals(GrimmoryConfig("https://books.test", "ann", accountId = 424242), grimmorySaved.toServer())
    }

    @Test
    fun `a saved Grimmory sign in is saved back unchanged`() {
        assertEquals(grimmorySaved, (grimmorySaved.toServer() as GrimmoryConfig).toStored())
    }

    @Test
    fun `names with odd characters survive the round trip`() {
        val odd = grimmorySaved.copy(apiKey = grimmorySecret("a:b c/é"), imageApiKey = grimmorySecret("a:b c/é"))
        val server = odd.toServer() as GrimmoryConfig
        assertEquals("a:b c/é", server.username)
        assertEquals(odd, server.toStored())
    }

    @Test
    fun `an older save that still has a password keeps it until it is dropped`() {
        val older = grimmorySaved.copy(apiKey = grimmoryPasswordSecret("ann", "pw:1"))
        val server = older.toServer() as GrimmoryConfig
        assertEquals("pw:1", server.password)
        assertEquals(older.apiKey, server.toStored().apiKey)
        assertNull((server.copy(password = null).toStored().toServer() as GrimmoryConfig).password)
    }

    @Test
    fun `a Grimmory sign in is not a Kavita server and the other way round`() {
        assertEquals(KavitaConfig.None, grimmorySaved.toKavita())
        assertNull(kavitaSaved.toGrimmory())
        assertEquals("ann", grimmorySaved.toGrimmory()?.username)
        assertEquals("KEY", kavitaSaved.toKavita().apiKey)
    }

    @Test
    fun `no server set up is the empty Kavita server`() {
        val none = AppConfig(serverUrl = "", apiKey = "", imageApiKey = "", userId = 0).toKavita()
        assertEquals(KavitaConfig.None, none)
        assertTrue(!none.isConfigured)
    }

    @Test
    fun `a Kavita key that only looks like a Grimmory sign in is not mistaken for one`() {
        assertEquals(KavitaConfig::class, AppConfig("https://kavita.test", "grimmory", "grimmory", 1).toServer()!!::class)
        assertEquals(KavitaConfig::class, AppConfig("https://kavita.test", "grimmory:", "x", 1).toServer()!!::class)
    }
}
