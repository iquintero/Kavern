package com.iquintero.kavern.data.repository

import com.iquintero.kavern.data.local.db.dao.DownloadV2Dao
import com.iquintero.kavern.data.local.db.entity.DownloadJobV2Entity
import com.iquintero.kavern.data.local.db.entity.DownloadedItemV2Entity
import com.iquintero.kavern.domain.model.DownloadItemStatus
import com.iquintero.kavern.domain.model.DownloadItemType
import com.iquintero.kavern.domain.model.DownloadJobStatus
import com.iquintero.kavern.domain.model.DownloadJobType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/** What the screens ask of the downloads, and what that asks of the database, which here is a recorder. */
class DownloadsRepositoryImplTest {
    private val calls = mutableListOf<String>()
    private var moved = 1
    private val deleted = mutableListOf<Long>()

    private fun item(
        id: Long,
        type: String = DownloadedItemV2Entity.TYPE_PAGE,
        status: String = DownloadedItemV2Entity.STATUS_COMPLETED,
    ) = DownloadedItemV2Entity(
        id = id,
        jobId = 9,
        type = type,
        seriesId = 1,
        volumeId = 2,
        chapterId = 3,
        page = 4,
        url = null,
        localPath = "p/$id",
        bytes = 100,
        checksum = null,
        status = status,
        createdAt = 1,
        updatedAt = 2,
        format = null,
        error = null,
    )

    private fun job(
        id: Long,
        type: String = DownloadJobV2Entity.TYPE_CHAPTER,
        status: String = DownloadJobV2Entity.STATUS_RUNNING,
    ) = DownloadJobV2Entity(
        id = id,
        type = type,
        format = "epub",
        strategy = "epub",
        seriesId = 1,
        volumeId = 2,
        chapterId = 3,
        status = status,
        totalItems = 10,
        completedItems = 4,
        priority = 0,
        createdAt = 5,
        updatedAt = 6,
        error = null,
    )

    private val dao: DownloadV2Dao =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(DownloadV2Dao::class.java)) { _, method, args ->
            // The last argument of a suspend function is its continuation, and the time a move was made is not part of the question.
            val asked = args.orEmpty().toList().dropLast(if (method.parameterTypes.lastOrNull()?.name == "kotlin.coroutines.Continuation") 1 else 0)
            calls += method.name + (if (method.name == "transitionJob") asked.take(4) else asked).joinToString(",", "(", ")")
            when (method.name) {
                "observeItemsByStatus", "observeItemsForSeries", "observeItemsForVolume", "observeItemsForChapter" ->
                    flowOf(
                        listOf(item(1), item(2, DownloadedItemV2Entity.TYPE_FILE)),
                    )
                "observeJobs" -> flowOf(listOf(job(7)))
                "getItemsForChapter", "getItemsByStatus" -> listOf(item(3, status = DownloadedItemV2Entity.STATUS_FAILED))
                "countJobs", "countJobsByStatus" -> 5
                "transitionJob" -> moved
                else -> null
            }
        } as DownloadV2Dao

    private val moves = mutableListOf<String?>()
    private val repository =
        DownloadsRepositoryImpl(
            dao,
            deleteFile = {
                deleted += it
                it != 99L
            },
            moveFiles = { moves += it },
        )

    @Test
    fun `downloaded items come as the app's own model`() {
        val items = runBlocking { repository.completedItems().first() }
        assertEquals(listOf(DownloadItemType.Page, DownloadItemType.File), items.map { it.type })
        assertEquals(DownloadItemStatus.Completed, items.first().status)
        assertEquals("p/1", items.first().localPath)
        assertEquals("observeItemsByStatus(completed)", calls.single())
    }

    @Test
    fun `the items of a series, a volume and a chapter are asked for by their ids`() {
        runBlocking {
            repository.itemsOfSeries(1).first()
            repository.itemsOfVolume(2).first()
            repository.itemsOfChapter(3).first()
        }
        assertEquals(listOf("observeItemsForSeries(1)", "observeItemsForVolume(2)", "observeItemsForChapter(3)"), calls)
    }

    @Test
    fun `jobs come with their type, status and progress`() {
        val jobs = runBlocking { repository.jobs().first() }
        assertEquals(DownloadJobType.Chapter, jobs.single().type)
        assertEquals(DownloadJobStatus.Running, jobs.single().status)
        assertEquals(10, jobs.single().totalItems)
        assertEquals(4, jobs.single().completedItems)
    }

    @Test
    fun `items with a status are asked for by what the database calls it`() {
        val items = runBlocking { repository.itemsWithStatus(DownloadItemStatus.Failed) }
        assertEquals(DownloadItemStatus.Failed, items.single().status)
        assertEquals("getItemsByStatus(failed)", calls.single())
    }

    @Test
    fun `jobs are counted in total and by status`() {
        assertEquals(5, runBlocking { repository.countJobs() })
        assertEquals(5, runBlocking { repository.countJobs(DownloadJobStatus.Paused) })
        assertEquals(listOf("countJobs()", "countJobsByStatus(paused)"), calls)
    }

    @Test
    fun `a job is moved only from the states given, and the answer says whether it moved`() {
        assertTrue(runBlocking { repository.moveJob(7, setOf(DownloadJobStatus.Pending, DownloadJobStatus.Running), DownloadJobStatus.Paused) })
        moved = 0
        assertFalse(runBlocking { repository.moveJob(7, setOf(DownloadJobStatus.Paused), DownloadJobStatus.Pending, resetRetries = true) })
        assertEquals(listOf("transitionJob(7,[pending, running],paused,false)", "transitionJob(7,[paused],pending,true)"), calls)
    }

    @Test
    fun `a job is forgotten with what it had downloaded`() {
        runBlocking { repository.removeJob(7) }
        assertEquals(listOf("clearItemsForJob(7)", "deleteJob(7)"), calls)
    }

    @Test
    fun `forgetting a series, a volume or a chapter forgets its items and its jobs`() {
        runBlocking {
            repository.forgetSeries(1)
            repository.forgetVolume(2)
            repository.forgetChapter(3)
            repository.forgetChapterPage(3, 4)
            repository.forgetEverything()
        }
        assertEquals(
            listOf(
                "deleteItemsForSeries(1)",
                "deleteJobsForSeries(1)",
                "deleteItemsForVolume(2)",
                "deleteJobsForVolume(2)",
                "deleteItemsForChapter(3)",
                "deleteJobsForChapter(3)",
                "deleteItemsForChapterPage(3,4)",
                "clearAllItems()",
                "clearAllJobs()",
            ),
            calls,
        )
    }

    @Test
    fun `deleting a downloaded file is left to the storage, which can refuse`() {
        assertTrue(runBlocking { repository.deleteItem(5) })
        assertFalse(runBlocking { repository.deleteItem(99) })
        assertEquals(listOf(5L, 99L), deleted)
    }

    @Test
    fun `moving the downloads is left to the storage`() {
        runBlocking { repository.moveDownloadsTo("content://tree/1") }
        assertEquals(listOf<String?>("content://tree/1"), moves)
    }
}
