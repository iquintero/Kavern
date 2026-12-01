package com.iquintero.kavern

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.iquintero.kavern.core.di.AppContainer
import com.iquintero.kavern.core.storage.AppPreferences
import com.iquintero.kavern.core.storage.KavitaProfile
import com.iquintero.kavern.core.sync.ProgressSyncWorker
import com.iquintero.kavern.data.download.DownloadPaths
import com.iquintero.kavern.data.download.DownloadRequestV2
import com.iquintero.kavern.data.download.DownloadStorageManager
import com.iquintero.kavern.data.download.DownloadWorkerV2
import com.iquintero.kavern.data.download.strategies.EpubDownloadStrategyV2
import com.iquintero.kavern.data.grimmory.GrimmoryServers
import com.iquintero.kavern.data.local.db.KavernDatabase
import com.iquintero.kavern.data.local.db.entity.DownloadJobV2Entity
import com.iquintero.kavern.data.local.db.entity.DownloadedItemV2Entity
import com.iquintero.kavern.data.local.db.entity.LocalReaderProgressEntity
import com.iquintero.kavern.data.repository.AuthRepositoryImpl
import com.iquintero.kavern.domain.model.AppConfig
import com.iquintero.kavern.domain.model.DownloadJobType
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class KavitaProfileIsolationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val preferences = AppPreferences(context)
    private val chapterId = 17342
    private val accounts = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private fun answerAccounts() =
        object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val id = accounts[request.getHeader("x-api-key")]
                // The app's own sync sends the saved place of whoever is signed in. "Try later" keeps it on the device, where the test looks
                // for it; any other answer (a 404 is one) is taken as the server not wanting it, and it is dropped.
                if (request.requestUrl
                        ?.encodedPath
                        .orEmpty()
                        .contains("progress", ignoreCase = true)
                ) {
                    return MockResponse().setResponseCode(503)
                }
                return if (request.requestUrl?.encodedPath.equals("/api/Account", ignoreCase = true) && id != null) {
                    MockResponse().setHeader("Content-Type", "application/json").setBody("""{"id":$id,"username":"reader","email":null}""")
                } else {
                    MockResponse().setResponseCode(404)
                }
            }
        }

    @Test
    fun keepsDownloadsAndProgressSeparateAcrossAccountsAndServers() =
        withServers { server, otherServer ->
            val owner = signIn(server, accountId = 1, key = "first")
            val ownerDao = database(owner).downloadV2Dao()
            val storage = DownloadStorageManager(context, owner)
            val jobId = enqueuePage(owner)
            val item = ownerDao.getItemsForJob(jobId).single()
            val relativePath = DownloadPaths.epubPageRelativePath(chapterId, null, chapterId, 0)
            val stored = storage.writeText(relativePath, "<p>First account</p>")
            try {
                ownerDao.upsertItems(listOf(item.copy(status = DownloadedItemV2Entity.STATUS_COMPLETED, localPath = stored.localPath)))
                database(owner).readerDao().upsertLocalProgress(LocalReaderProgressEntity(chapterId, page = 12))

                val otherAccount = signIn(server, accountId = 2, key = "second")
                assertIsolated(owner, otherAccount)
                val sameIdsOnAnotherServer = signIn(otherServer, accountId = 1, key = "third")
                assertIsolated(owner, sameIdsOnAnotherServer)

                preferences.clearAuth(clearServer = true)
                assertEquals(KavitaProfile.Guest, preferences.activeSessionFlow.first().profile)

                val signedBackIn = signIn(server, accountId = 1, key = "rotated")
                assertEquals(owner.profile, signedBackIn.profile)
                assertEquals(12, database(signedBackIn).readerDao().getLocalProgress(chapterId)?.page)
                assertTrue(reader(signedBackIn).isPageDownloaded(chapterId, 0))
                assertEquals("<p>First account</p>", storage.readText(stored.localPath))
                assertEquals("first", owner.configFlow.first().apiKey)
                assertEquals("rotated", signedBackIn.configFlow.first().apiKey)
            } finally {
                database(owner).readerDao().clearLocalProgress(chapterId)
                ownerDao.clearItemsForJob(jobId)
                ownerDao.deleteJob(jobId)
                storage.delete(stored.localPath)
            }
        }

    @Test
    fun backgroundWorkFromAnInactiveProfileDoesNotReachTheNewServer() =
        withServers { firstServer, secondServer ->
            val owner = signIn(firstServer, accountId = 1, key = "first")
            val ownerDao = database(owner).downloadV2Dao()
            var jobId = 0L
            try {
                signIn(secondServer, accountId = 1, key = "second")

                // The app queues work of its own whenever an account becomes the active one, so what is already on its way is let go
                // of first: what counts is whether the work of the inactive account sends anything.
                WorkManager.getInstance(context).run {
                    cancelAllWork().result.get(5, TimeUnit.SECONDS)
                    pruneWork().result.get(5, TimeUnit.SECONDS)
                }
                delay(500)
                // Only now does the first account have something waiting: while it was the active one, the app's own work would
                // have sent it, and rightly so.
                jobId = enqueuePage(owner)
                database(owner).readerDao().upsertLocalProgress(LocalReaderProgressEntity(chapterId, page = 12))
                val firstBefore = firstServer.requestCount
                val secondBefore = secondServer.requestCount
                val input = workDataOf(KavitaProfile.WORK_INPUT to owner.profile.id)
                val sync = OneTimeWorkRequestBuilder<ProgressSyncWorker>().setInputData(input).build()
                val download = OneTimeWorkRequestBuilder<DownloadWorkerV2>().setInputData(input).build()
                val workManager = WorkManager.getInstance(context)
                workManager.enqueue(listOf(sync, download)).result.get(5, TimeUnit.SECONDS)

                assertEquals(WorkInfo.State.SUCCEEDED, awaitWork(workManager, sync.id))
                assertEquals(WorkInfo.State.SUCCEEDED, awaitWork(workManager, download.id))
                assertEquals(firstBefore, firstServer.requestCount)
                assertEquals(secondBefore, secondServer.requestCount)
                assertEquals(DownloadJobV2Entity.STATUS_PENDING, ownerDao.getJob(jobId)?.status)
                assertEquals(12, database(owner).readerDao().getLocalProgress(chapterId)?.page)
            } finally {
                database(owner).readerDao().clearLocalProgress(chapterId)
                if (jobId != 0L) {
                    ownerDao.clearItemsForJob(jobId)
                    ownerDao.deleteJob(jobId)
                }
            }
        }

    private suspend fun assertIsolated(
        owner: AppPreferences,
        active: AppPreferences,
    ) {
        assertNotEquals(owner.profile, active.profile)
        assertNotEquals(DownloadPaths.baseDir(context, owner.profile), DownloadPaths.baseDir(context, active.profile))
        assertNull(database(active).readerDao().getLocalProgress(chapterId))
        assertFalse(reader(active).isPageDownloaded(chapterId, 0))
        val otherPath = File(DownloadPaths.baseDir(context, active.profile), DownloadPaths.epubPageRelativePath(chapterId, null, chapterId, 0))
        assertFalse(otherPath.exists())
    }

    private val container = AppContainer.from(context)

    private fun database(appPreferences: AppPreferences): KavernDatabase = container.database(appPreferences.profile)

    private suspend fun reader(appPreferences: AppPreferences) = container.session(appPreferences.activeSessionFlow.first()).readerRepository

    private suspend fun enqueuePage(appPreferences: AppPreferences): Long {
        val strategy =
            EpubDownloadStrategyV2(context, database(appPreferences).downloadV2Dao(), appPreferences, testApis(), testConnectivity(), GrimmoryServers(testConnectivity()))
        return strategy.enqueue(
            DownloadRequestV2(
                type = DownloadJobType.Chapter,
                format = strategy.key,
                seriesId = chapterId,
                chapterId = chapterId,
                pageCount = 1,
            ),
        )
    }

    private suspend fun signIn(
        server: MockWebServer,
        accountId: Int,
        key: String,
    ): AppPreferences {
        // Answered by key rather than queued: the app sends requests of its own once an account is active, and one of those must not
        // take the answer meant for the sign-in.
        accounts[key] = accountId
        val verified =
            AuthRepositoryImpl(
                preferences::updateKavitaConfig,
                testApis(),
                GrimmoryServers(testConnectivity()),
            ).configure(AppConfig(server.url("/").toString(), key, key, 99))
        assertEquals(accountId, verified.userId)
        val session = preferences.activeSessionFlow.first()
        assertEquals(verified, session.config)
        return AppPreferences(context, session)
    }

    private suspend fun awaitWork(
        manager: WorkManager,
        id: UUID,
    ): WorkInfo.State =
        withTimeout(20_000) {
            var state = manager.getWorkInfoById(id).get(5, TimeUnit.SECONDS).state
            while (!state.isFinished) {
                delay(50)
                state = manager.getWorkInfoById(id).get(5, TimeUnit.SECONDS).state
            }
            state
        }

    private fun withServers(block: suspend (MockWebServer, MockWebServer) -> Unit) =
        runBlocking {
            // Work that earlier tests left waiting would run against the servers made here and be counted as this test's requests.
            WorkManager.getInstance(context).run {
                cancelAllWork().result.get(5, TimeUnit.SECONDS)
                pruneWork().result.get(5, TimeUnit.SECONDS)
            }
            val original = preferences.configFlow.first()
            MockWebServer().use { first ->
                MockWebServer().use { second ->
                    first.dispatcher = answerAccounts()
                    second.dispatcher = answerAccounts()
                    first.start()
                    second.start()
                    try {
                        block(first, second)
                    } finally {
                        preferences.updateKavitaConfig(original)
                    }
                }
            }
        }
}
