package com.iquintero.kavern

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import com.iquintero.kavern.core.di.AppContainer
import com.iquintero.kavern.core.storage.AppPreferences
import com.iquintero.kavern.core.storage.GrimmoryConfig
import com.iquintero.kavern.core.storage.grimmoryPasswordSecret
import com.iquintero.kavern.data.download.DownloadStorageManager
import com.iquintero.kavern.data.grimmory.GrimmoryBooks
import com.iquintero.kavern.data.grimmory.GrimmoryDownloads
import com.iquintero.kavern.domain.model.AppConfig
import com.iquintero.kavern.ui.grimmory.GrimmorySeriesScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

/** The Grimmory series screen against a server of its own: the whole series is kept on the device, and taken off again. */
@RunWith(AndroidJUnit4::class)
class GrimmorySeriesTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun label(id: Int) = context.getString(id)

    private fun waitForText(text: String) = compose.waitUntil(timeoutMillis = 30_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun theWholeSeriesIsDownloadedByItsRealFileNamesAndRemovedAgain() =
        withGrimmory(
            FakeBook(1, "First", "Saga", 1),
            FakeBook(2, "Betrayer's Bane", "Saga", 2, parts = listOf("Betrayer%27s%20Bane_split_000.htm", "part2.xhtml")),
            FakeBook(3, "Scanned", "Saga", 3, fileType = "AZW3"),
        ) { grimmory, session ->
            val books = session.grimmoryBooks(session.server as GrimmoryConfig)
            val downloads = session.grimmoryDownloads()
            compose.setContent {
                TestTheme(darkTheme = false) {
                    GrimmorySeriesScreen(name = "Saga", books = books, downloads = downloads, onOpenBook = {}, onBack = {})
                }
            }
            waitForText(label(R.string.grimmory_series_download_all))
            compose.onNodeWithText(label(R.string.grimmory_series_download_all)).performClick()
            waitForText(label(R.string.grimmory_series_remove_downloads))

            // Both books that can be read are on the device, every part of them, and the one that cannot be read is said so.
            assertEquals(2, grimmory.fileRequests(1).size)
            assertTrue("the file with a space and a quote in its name was found", grimmory.fileRequests(2).any { it.endsWith("Betrayer's%20Bane_split_000.htm") })
            assertEquals(2, runBlocking { downloads.downloadedParts(books.book(1)!!) })
            assertEquals(2, runBlocking { downloads.downloadedParts(books.book(2)!!) })
            assertEquals(null, runBlocking { downloads.downloadedParts(books.book(3)!!) })
            waitForText(context.resources.getQuantityString(R.plurals.grimmory_series_skipped, 1, 1))

            compose.onNodeWithText(label(R.string.grimmory_series_remove_downloads)).performClick()
            compose.onNodeWithText(label(R.string.grimmory_series_remove_confirm)).performClick()
            waitForText(label(R.string.grimmory_series_download_all))
            assertEquals(null, runBlocking { downloads.downloadedParts(books.book(1)!!) })
            assertEquals(null, runBlocking { downloads.downloadedParts(books.book(2)!!) })
        }
}
