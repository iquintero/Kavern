package com.iquintero.kavern.ui.download

import com.iquintero.kavern.domain.model.DownloadItemStatus
import com.iquintero.kavern.domain.model.DownloadJob
import com.iquintero.kavern.domain.model.DownloadJobStatus
import com.iquintero.kavern.domain.model.DownloadedItem
import com.iquintero.kavern.domain.repository.DownloadsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** Downloads that live in a list, and a record of what was asked of them, for tests of what shows and manages them. */
class FakeDownloadsRepository(
    jobs: List<DownloadJob> = emptyList(),
    items: List<DownloadedItem> = emptyList(),
) : DownloadsRepository {
    val jobList = MutableStateFlow(jobs)
    val itemList = MutableStateFlow(items)
    val moves = mutableListOf<Move>()
    val removedJobs = mutableListOf<Long>()
    val deleteAttempts = mutableListOf<Long>()
    var movesSucceed = true
    var deleteItemResult: (Long) -> Boolean = { true }

    data class Move(
        val jobId: Long,
        val from: Set<DownloadJobStatus>,
        val to: DownloadJobStatus,
        val resetRetries: Boolean,
    )

    override fun completedItems(): Flow<List<DownloadedItem>> = itemList

    override fun itemsOfSeries(seriesId: Int): Flow<List<DownloadedItem>> = itemList

    override fun itemsOfVolume(volumeId: Int): Flow<List<DownloadedItem>> = itemList

    override fun itemsOfChapter(chapterId: Int): Flow<List<DownloadedItem>> = itemList

    override suspend fun chapterItems(chapterId: Int): List<DownloadedItem> = itemList.value.filter { it.chapterId == chapterId }

    override suspend fun itemsWithStatus(status: DownloadItemStatus): List<DownloadedItem> = itemList.value.filter { it.status == status }

    override fun jobs(): Flow<List<DownloadJob>> = jobList

    override suspend fun countJobs(): Int = jobList.value.size

    override suspend fun countJobs(status: DownloadJobStatus): Int = jobList.value.count { it.status == status }

    override suspend fun moveJob(
        jobId: Long,
        from: Set<DownloadJobStatus>,
        to: DownloadJobStatus,
        resetRetries: Boolean,
    ): Boolean {
        moves += Move(jobId, from, to, resetRetries)
        return movesSucceed
    }

    override suspend fun removeJob(jobId: Long) {
        removedJobs += jobId
    }

    override suspend fun deleteItem(itemId: Long): Boolean {
        deleteAttempts += itemId
        return deleteItemResult(itemId)
    }

    override suspend fun forgetSeries(seriesId: Int) = Unit

    override suspend fun forgetVolume(volumeId: Int) = Unit

    override suspend fun forgetChapter(chapterId: Int) = Unit

    override suspend fun forgetChapterPage(
        chapterId: Int,
        page: Int,
    ) = Unit

    override suspend fun forgetEverything() = Unit

    override suspend fun moveDownloadsTo(rootUri: String?) = Unit
}
