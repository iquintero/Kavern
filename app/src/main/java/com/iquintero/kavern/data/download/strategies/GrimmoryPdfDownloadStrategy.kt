package com.iquintero.kavern.data.download.strategies

import com.iquintero.kavern.core.logging.LoggingManager
import com.iquintero.kavern.core.network.ServerConnectivity
import com.iquintero.kavern.core.storage.AppPreferences
import com.iquintero.kavern.core.storage.GrimmoryConfig
import com.iquintero.kavern.data.download.DownloadPaths
import com.iquintero.kavern.data.download.DownloadRequestV2
import com.iquintero.kavern.data.download.DownloadStorageManager
import com.iquintero.kavern.data.download.DownloadStrategyV2
import com.iquintero.kavern.data.grimmory.GrimmoryServers
import com.iquintero.kavern.data.local.db.dao.DownloadV2Dao
import com.iquintero.kavern.data.local.db.entity.DownloadJobV2Entity
import com.iquintero.kavern.data.local.db.entity.DownloadedItemV2Entity
import com.iquintero.kavern.domain.model.Format
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.IOException

/** Keeps a PDF from a Grimmory server on the device: the book's own file, as one download. */
internal class GrimmoryPdfDownloadStrategy(
    appContext: android.content.Context,
    private val downloadDao: DownloadV2Dao,
    private val appPreferences: AppPreferences,
    private val connectivity: ServerConnectivity,
    private val grimmory: GrimmoryServers,
) : DownloadStrategyV2 {
    override val key: String = FORMAT_GRIMMORY_PDF

    private val storage = DownloadStorageManager(appContext, appPreferences)

    override suspend fun enqueue(request: DownloadRequestV2): Long {
        val bookId = request.chapterId ?: return -1L
        val kept = downloadDao.getDownloadedFileForChapter(bookId)
        if (kept != null && storage.exists(kept.localPath)) return kept.jobId
        downloadDao.findUnfinishedJobId(key, DownloadJobV2Entity.TYPE_CHAPTER, bookId, request.volumeId, request.seriesId)?.let { return it }
        val now = System.currentTimeMillis()
        val job =
            DownloadJobV2Entity(
                type = DownloadJobV2Entity.TYPE_CHAPTER,
                format = request.format,
                strategy = key,
                seriesId = request.seriesId,
                volumeId = request.volumeId,
                chapterId = bookId,
                status = DownloadJobV2Entity.STATUS_PENDING,
                totalItems = 1,
                completedItems = 0,
                priority = request.priority,
                createdAt = now,
                updatedAt = now,
                error = null,
            )
        val item =
            DownloadedItemV2Entity(
                jobId = 0,
                type = DownloadedItemV2Entity.TYPE_FILE,
                seriesId = request.seriesId,
                volumeId = request.volumeId,
                chapterId = bookId,
                page = null,
                url = null,
                localPath = null,
                bytes = null,
                checksum = null,
                status = DownloadedItemV2Entity.STATUS_PENDING,
                createdAt = now,
                updatedAt = now,
                format = Format.Pdf,
                error = null,
            )
        return downloadDao.insertJobWithItems(job, listOf(item))
    }

    override suspend fun run(jobId: Long) {
        val job = downloadDao.getJob(jobId) ?: return
        if (job.status != DownloadJobV2Entity.STATUS_RUNNING) return
        val bookId = job.chapterId ?: return
        if (appPreferences.offlineModeFlow.first() || !connectivity.deviceOnline()) return fail(job, "Offline mode")
        val config = appPreferences.serverFlow.first() as? GrimmoryConfig ?: return fail(job, "Not configured")
        val path = DownloadPaths.archiveDownloadRelativePath(job.seriesId, job.volumeId, bookId, "pdf-$bookId.pdf")
        try {
            withContext(Dispatchers.IO) {
                grimmory.serverFor(config).paged.file(bookId).use { response ->
                    val body = response.body ?: throw IOException("The server sent no file")
                    body.byteStream().use { storage.saveDownloadFile(downloadDao, job, path, it) }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LoggingManager.w("GrimmoryPdfDownload", "Download failed: ${e.message}")
            fail(job, e.message ?: "Download failed")
        }
    }

    private suspend fun fail(
        job: DownloadJobV2Entity,
        message: String,
    ) {
        downloadDao.updateRunningJob(job.copy(status = DownloadJobV2Entity.STATUS_FAILED, updatedAt = System.currentTimeMillis(), error = message))
    }

    companion object {
        const val FORMAT_GRIMMORY_PDF = "grimmory-pdf"
    }
}
