package com.iquintero.kavern.domain.repository

import com.iquintero.kavern.domain.model.DownloadItemStatus
import com.iquintero.kavern.domain.model.DownloadJob
import com.iquintero.kavern.domain.model.DownloadJobStatus
import com.iquintero.kavern.domain.model.DownloadedItem
import kotlinx.coroutines.flow.Flow

/** What is downloaded to the device and the requests to download more, for the screens that show and manage them. */
interface DownloadsRepository {
    /** Everything that has been downloaded completely. */
    fun completedItems(): Flow<List<DownloadedItem>>

    fun itemsOfSeries(seriesId: Int): Flow<List<DownloadedItem>>

    fun itemsOfVolume(volumeId: Int): Flow<List<DownloadedItem>>

    fun itemsOfChapter(chapterId: Int): Flow<List<DownloadedItem>>

    suspend fun chapterItems(chapterId: Int): List<DownloadedItem>

    suspend fun itemsWithStatus(status: DownloadItemStatus): List<DownloadedItem>

    fun jobs(): Flow<List<DownloadJob>>

    suspend fun countJobs(): Int

    suspend fun countJobs(status: DownloadJobStatus): Int

    /**
     * Moves a job to [to], but only if it is in one of the states in [from]. With [resetRetries] its attempts start over.
     * Returns whether it moved.
     */
    suspend fun moveJob(
        jobId: Long,
        from: Set<DownloadJobStatus>,
        to: DownloadJobStatus,
        resetRetries: Boolean = false,
    ): Boolean

    /** Forgets a job and what it had downloaded; the files are not deleted. */
    suspend fun removeJob(jobId: Long)

    /** Deletes one downloaded file from the device and forgets it. False when it could not be deleted. */
    suspend fun deleteItem(itemId: Long): Boolean

    /** Forgets what is downloaded, and the requests to download, of a series, a volume or a chapter. */
    suspend fun forgetSeries(seriesId: Int)

    suspend fun forgetVolume(volumeId: Int)

    suspend fun forgetChapter(chapterId: Int)

    /** Forgets one page of a chapter. */
    suspend fun forgetChapterPage(
        chapterId: Int,
        page: Int,
    )

    suspend fun forgetEverything()

    /** Moves everything that is downloaded to another place on the device. Fails when downloads are still going on. */
    suspend fun moveDownloadsTo(rootUri: String?)
}
