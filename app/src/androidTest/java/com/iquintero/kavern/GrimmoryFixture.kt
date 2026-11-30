package com.iquintero.kavern

import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import com.iquintero.kavern.core.di.AppContainer
import com.iquintero.kavern.core.di.SessionContainer
import com.iquintero.kavern.core.storage.AppPreferences
import com.iquintero.kavern.core.storage.grimmoryPasswordSecret
import com.iquintero.kavern.domain.model.AppConfig
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.util.concurrent.TimeUnit

/**
 * Runs [block] with the app signed in to a [FakeGrimmory] that has [books], and puts everything back as it was: the saved
 * server, the downloads of the books and the background work. The app is shared by the tests of a run, so what an earlier test
 * left waiting is let go of first.
 */
internal fun withGrimmory(
    vararg books: FakeBook,
    block: suspend (FakeGrimmory, SessionContainer) -> Unit,
) = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    FakeGrimmory(books.toList()).use { grimmory ->
        val preferences = AppPreferences(context)
        val original = preferences.configFlow.first()
        val secret = grimmoryPasswordSecret("reader", "secret")
        val workManager = WorkManager.getInstance(context)
        workManager.cancelAllWork().result.get(5, TimeUnit.SECONDS)
        workManager.pruneWork().result.get(5, TimeUnit.SECONDS)
        val container = AppContainer.from(context)
        container.reachability.reset()
        try {
            preferences.updateKavitaConfig(AppConfig(grimmory.url, secret, secret, 7))
            val session = container.activeSession()
            try {
                block(grimmory, session)
            } finally {
                books.forEach { session.downloadsRepository.forgetChapter(it.id) }
            }
        } finally {
            workManager.cancelAllWork().result.get(5, TimeUnit.SECONDS)
            preferences.updateKavitaConfig(original)
        }
    }
}
