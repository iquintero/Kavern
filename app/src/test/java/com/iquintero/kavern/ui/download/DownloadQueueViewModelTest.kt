package com.iquintero.kavern.ui.download

import com.iquintero.kavern.core.logging.LoggingManager
import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.data.cache.CacheManager
import com.iquintero.kavern.domain.model.DownloadJobStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadQueueViewModelTest {
    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        // Android's Log is not available in unit tests, so keep the view model's warnings from reaching it.
        LoggingManager.setErrorsEnabled(false)
    }

    @After
    fun tearDown() {
        LoggingManager.setErrorsEnabled(true)
        Dispatchers.resetMain()
    }

    private val cache: CacheManager =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(CacheManager::class.java)) { _, _, _ -> null } as CacheManager

    private val config = KavitaConfig(serverUrl = "http://server", apiKey = "key", imageApiKey = "image", userId = 1)

    private val downloads = FakeDownloadsRepository()
    private var workerRequests = 0

    private fun viewModel(deleteDownload: (Long) -> Boolean = { true }) =
        DownloadQueueViewModel(
            downloads = downloads.also { it.deleteItemResult = deleteDownload },
            cacheManager = cache,
            enqueueWorker = { workerRequests++ },
            configFlow = flowOf(config),
        )

    @Test
    fun removingABookDeletesEveryItemOfIt() =
        runTest {
            val deleted = mutableListOf<Long>()
            viewModel { id ->
                deleted += id
                true
            }.deleteDownloads(listOf(4L, 5L, 6L))
            assertEquals(listOf(4L, 5L, 6L), deleted)
        }

    @Test
    fun oneItemThatCannotBeDeletedDoesNotStopTheRest() =
        runTest {
            val attempted = mutableListOf<Long>()
            viewModel { id ->
                attempted += id
                when (id) {
                    2L -> error("disk error")
                    3L -> false
                    else -> true
                }
            }.deleteDownloads(listOf(1L, 2L, 3L, 4L))
            assertEquals(listOf(1L, 2L, 3L, 4L), attempted)
        }

    @Test
    fun exposesTheServerConfigForCoverImages() =
        runTest {
            assertEquals(config, viewModel { true }.config.first { it.serverUrl.isNotBlank() })
        }

    // ---- the buttons on a download

    @Test
    fun cancelingAJobIsAllowedFromEveryStateButADoneOne() =
        runTest {
            viewModel().cancelTask(7)
            val move = downloads.moves.single()
            assertEquals(7L, move.jobId)
            assertEquals(setOf(DownloadJobStatus.Pending, DownloadJobStatus.Running, DownloadJobStatus.Paused, DownloadJobStatus.Failed), move.from)
            assertEquals(DownloadJobStatus.Canceled, move.to)
        }

    @Test
    fun pausingAJobIsOnlyForOneThatIsWaitingOrRunning() =
        runTest {
            viewModel().pauseTask(7)
            val move = downloads.moves.single()
            assertEquals(setOf(DownloadJobStatus.Pending, DownloadJobStatus.Running), move.from)
            assertEquals(DownloadJobStatus.Paused, move.to)
        }

    @Test
    fun resumingAPausedJobQueuesItAgainAndWakesTheWorker() =
        runTest {
            viewModel().resumeTask(7)
            val move = downloads.moves.single()
            assertEquals(setOf(DownloadJobStatus.Paused), move.from)
            assertEquals(DownloadJobStatus.Pending, move.to)
            assertEquals("attempts are not reset for a paused job", false, move.resetRetries)
            assertEquals(1, workerRequests)
        }

    @Test
    fun retryingAFailedJobStartsItsAttemptsOver() =
        runTest {
            viewModel().retryTask(7)
            val move = downloads.moves.single()
            assertEquals(setOf(DownloadJobStatus.Failed), move.from)
            assertEquals(true, move.resetRetries)
            assertEquals(1, workerRequests)
        }

    @Test
    fun theWorkerIsNotWokenWhenTheJobDidNotMove() =
        runTest {
            downloads.movesSucceed = false
            viewModel().resumeTask(7)
            assertEquals(0, workerRequests)
        }

    @Test
    fun removingAJobForgetsIt() =
        runTest {
            viewModel().deleteTask(7)
            assertEquals(listOf(7L), downloads.removedJobs)
        }
}
