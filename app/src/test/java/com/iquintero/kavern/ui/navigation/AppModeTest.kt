package com.iquintero.kavern.ui.navigation

import com.iquintero.kavern.core.network.grimmory.grimmorySecret
import com.iquintero.kavern.core.storage.AppConfig
import com.iquintero.kavern.core.storage.GrimmoryConfig
import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.core.storage.toServer
import org.junit.Assert.assertEquals
import org.junit.Test

class AppModeTest {
    @Test
    fun `a Kavita server gets the Kavita screens`() {
        assertEquals(AppMode.Kavita, AppMode.of(KavitaConfig("https://kavita.test", "KEY", "KEY", 1)))
    }

    @Test
    fun `a Grimmory server gets the Grimmory screens`() {
        assertEquals(AppMode.Grimmory, AppMode.of(GrimmoryConfig("https://books.test", "ann", 1)))
    }

    @Test
    fun `before any server is set up the app starts in Kavita mode, where the setup is`() {
        assertEquals(AppMode.Kavita, AppMode.of(AppConfig(serverUrl = "", apiKey = "", imageApiKey = "", userId = 0).toServer()))
    }

    @Test
    fun `the mode follows what is saved`() {
        assertEquals(AppMode.Grimmory, AppMode.of(AppConfig("https://books.test", grimmorySecret("ann"), grimmorySecret("ann"), 5).toServer()))
        assertEquals(AppMode.Kavita, AppMode.of(AppConfig("https://kavita.test", "KEY", "KEY", 5).toServer()))
    }
}
