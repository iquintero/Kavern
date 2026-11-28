package com.iquintero.kavern.data.repository

import com.iquintero.kavern.data.download.DownloadStorageManager
import com.iquintero.kavern.data.local.db.KavernDatabase
import com.iquintero.kavern.data.local.db.dao.DownloadV2Dao
import com.iquintero.kavern.data.mapper.toDomain
import com.iquintero.kavern.data.mapper.toStored
import com.iquintero.kavern.domain.model.DownloadItemStatus
import com.iquintero.kavern.domain.model.DownloadJob
import com.iquintero.kavern.domain.model.DownloadJobStatus
import com.iquintero.kavern.domain.model.DownloadedItem
import com.iquintero.kavern.domain.repository.DownloadsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** The downloads as the database keeps them, and the files on the device they stand for. */
class DownloadsRepositoryImpl internal constructor(
    private val dao: DownloadV2Dao,
    private val deleteFile: suspend (itemId: Long) -> Boolean,
    private val moveFiles: suspend (rootUri: String?) -> Unit = {},
) : DownloadsRepository {
    constructor(database: KavernDatabase, storage: DownloadStorageManager) :
        this(
            database.downloadV2Dao(),
            { itemId -> storage.deleteDownload(database, itemId) },
            { rootUri -> storage.migrateDownloadLocation(database, rootUri) },
        )

    override fun completedItems(): Flow<List<DownloadedItem>> = items(dao.observeItemsByStatus(DownloadItemStatus.Completed.toStored()))

    override fun itemsOfSeries(seriesId: Int): Flow<List<DownloadedItem>> = items(dao.observeItemsForSeries(seriesId))

    override fun itemsOfVolume(volumeId: Int): Flow<List<DownloadedItem>> = items(dao.observeItemsForVolume(volumeId))

    override fun itemsOfChapter(chapterId: Int): Flow<List<DownloadedItem>> = items(dao.observeItemsForChapter(chapterId))

    override suspend fun chapterItems(chapterId: Int): List<DownloadedItem> = dao.getItemsForChapter(chapterId).map { it.toDomain() }

    override suspend fun itemsWithStatus(status: DownloadItemStatus): List<DownloadedItem> = dao.getItemsByStatus(status.toStored()).map { it.toDomain() }

    override fun jobs(): Flow<List<DownloadJob>> = dao.observeJobs().map { list -> list.map { it.toDomain() } }

    override suspend fun countJobs(): Int = dao.countJobs()

    override suspend fun countJobs(status: DownloadJobStatus): Int = dao.countJobsByStatus(status.toStored())

    override suspend fun moveJob(
        jobId: Long,
        from: Set<DownloadJobStatus>,
        to: DownloadJobStatus,
        resetRetries: Boolean,
    ): Boolean = dao.transitionJob(jobId, from.map { it.toStored() }, to.toStored(), resetRetries) != 0

    override suspend fun removeJob(jobId: Long) {
        dao.clearItemsForJob(jobId)
        dao.deleteJob(jobId)
    }

    override suspend fun deleteItem(itemId: Long): Boolean = deleteFile(itemId)

    override suspend fun forgetSeries(seriesId: Int) {
        dao.deleteItemsForSeries(seriesId)
        dao.deleteJobsForSeries(seriesId)
    }

    override suspend fun forgetVolume(volumeId: Int) {
        dao.deleteItemsForVolume(volumeId)
        dao.deleteJobsForVolume(volumeId)
    }

    override suspend fun forgetChapter(chapterId: Int) {
        dao.deleteItemsForChapter(chapterId)
        dao.deleteJobsForChapter(chapterId)
    }

    override suspend fun forgetChapterPage(
        chapterId: Int,
        page: Int,
    ) = dao.deleteItemsForChapterPage(chapterId, page)

    override suspend fun moveDownloadsTo(rootUri: String?) = moveFiles(rootUri)

    override suspend fun forgetEverything() {
        dao.clearAllItems()
        dao.clearAllJobs()
    }

    private fun items(flow: Flow<List<com.iquintero.kavern.data.local.db.entity.DownloadedItemV2Entity>>): Flow<List<DownloadedItem>> =
        flow.map { list -> list.map { it.toDomain() } }
}
