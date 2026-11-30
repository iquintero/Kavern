package com.iquintero.kavern

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.iquintero.kavern.core.storage.AppPreferences
import com.iquintero.kavern.domain.model.AppConfig
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The app as a person starts it, for each kind of server: it opens on Home, the tabs lead somewhere, and a stray link does no harm. */
@RunWith(AndroidJUnit4::class)
class AppStartTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun label(id: Int) = context.getString(id)

    private fun waitForText(text: String) = compose.waitUntil(timeoutMillis = 30_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun launch(intent: Intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)): ActivityScenario<MainActivity> =
        ActivityScenario.launch(intent)

    @Test
    fun grimmoryOpensOnHomeWithItsBooksAndTheTabsLeadSomewhere() =
        withGrimmory(FakeBook(1, "Dune Messiah", "Dune", 2), FakeBook(2, "Dune", "Dune", 1)) { _, _ ->
            launch().use {
                waitForText("Dune Messiah")
                tabsWork()
            }
        }

    @Test
    fun kavitaOpensOnHomeAndTheTabsLeadSomewhere() =
        runBlocking {
            MockWebServer().use { server ->
                server.dispatcher =
                    object : Dispatcher() {
                        override fun dispatch(request: RecordedRequest) = MockResponse().setHeader("Content-Type", "application/json").setBody("[]")
                    }
                server.start()
                val preferences = AppPreferences(context)
                val original = preferences.configFlow.first()
                try {
                    preferences.updateKavitaConfig(AppConfig(server.url("/").toString(), "test-key", "test-key", 1))
                    launch().use {
                        waitForText(label(R.string.home_empty))
                        tabsWork()
                    }
                } finally {
                    preferences.updateKavitaConfig(original)
                }
            }
        }

    @Test
    fun aSignInLinkThatNobodyAskedForDoesNothing() =
        withGrimmory(FakeBook(1, "Dune Messiah", "Dune", 2)) { _, _ ->
            val link = Intent(Intent.ACTION_VIEW, Uri.parse("grimmory://oauth2-callback?code=stray&state=none"))
            launch().use { scenario ->
                waitForText("Dune Messiah")
                // The browser sends the user back while the app is open.
                scenario.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, link) }
                compose.waitForIdle()
                waitForText("Dune Messiah")
                assertEquals(0, compose.onAllNodesWithText("Exception", substring = true).fetchSemanticsNodes().size)
            }
        }

    private fun tabsWork() {
        compose.onNodeWithText(label(R.string.nav_library)).performClick()
        waitForText(label(R.string.nav_library))
        compose.onNodeWithText(label(R.string.nav_downloads)).performClick()
        waitForText(label(R.string.nav_downloads))
        compose.onNodeWithText(label(R.string.nav_home)).performClick()
        waitForText(label(R.string.nav_home))
    }
}
