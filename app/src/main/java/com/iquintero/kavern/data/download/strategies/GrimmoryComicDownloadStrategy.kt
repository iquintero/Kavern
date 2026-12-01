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

/**
 * Keeps a comic from a Grimmory server on the device, page by page as images. The server turns whatever archive the comic is
 * (CBZ, CBR, CB7) into pages, so none of them has to be opened here.
 */
internal class GrimmoryComicDownloadStrategy(
    appContext: android.content.Context,
    private val downloadDao: DownloadV2Dao,
    private val appPreferences: AppPreferences,
    private val connectivity: ServerConnectivity,
    private val grimmory: GrimmoryServers,
) : DownloadStrategyV2 {
    override val key: String = FORMAT_GRIMMORY_COMIC

    private val storage = DownloadStorageManager(appContext, appPreferences)

    override suspend fun enqueue(request: DownloadRequestV2): Long {
        val bookId = request.chapterId ?: return -1L
        val count = request.pageCount ?: return -1L
        val have =
            downloadDao
                .getItemsForChapter(bookId)
                .filter { it.status == DownloadedItemV2Entity.STATUS_COMPLETED && storage.exists(it.localPath) }
                .mapNotNull { it.page }
                .toSet()
        downloadDao.deleteItemsForChapterNotStatus(bookId)
        val missing = (0 until count).filter { it !in have }
        if (missing.isEmpty()) return -1L
        val now = System.currentTimeMillis()
        val job =
            DownloadJobV2Entity(
                type = request.storedType,
                format = request.format,
                strategy = key,
                seriesId = request.seriesId,
                volumeId = request.volumeId,
                chapterId = bookId,
                status = DownloadJobV2Entity.STATUS_PENDING,
                totalItems = missing.size,
                completedItems = 0,
                retryCount = 0,
                priority = request.priority,
                createdAt = now,
                updatedAt = now,
                error = null,
            )
        val items =
            missing.map { page ->
                DownloadedItemV2Entity(
                    jobId = 0,
                    type = DownloadedItemV2Entity.TYPE_PAGE,
                    seriesId = request.seriesId,
                    volumeId = request.volumeId,
                    chapterId = bookId,
                    page = page,
                    url = null,
                    localPath = null,
                    bytes = null,
                    checksum = null,
                    status = DownloadedItemV2Entity.STATUS_PENDING,
                    createdAt = now,
                    updatedAt = now,
                    format = Format.Image,
                    error = null,
                )
            }
        return downloadDao.insertJobWithItems(job, items)
    }

    override suspend fun run(jobId: Long) {
        val job = downloadDao.getJob(jobId) ?: return
        if (job.status != DownloadJobV2Entity.STATUS_RUNNING) return
        val bookId = job.chapterId ?: return
        if (appPreferences.offlineModeFlow.first() || !connectivity.deviceOnline()) return finish(job, 0, DownloadJobV2Entity.STATUS_FAILED, "Offline mode")
        val config = appPreferences.serverFlow.first() as? GrimmoryConfig ?: return finish(job, 0, DownloadJobV2Entity.STATUS_FAILED, "Not configured")
        val paged = grimmory.serverFor(config).paged
        val (done, pending) = downloadDao.getItemsForJob(jobId).partition { it.status == DownloadedItemV2Entity.STATUS_COMPLETED }
        var completed = done.size
        var current: DownloadedItemV2Entity? = null
        try {
            for (item in pending) {
                if (downloadDao.getJob(jobId)?.status != DownloadJobV2Entity.STATUS_RUNNING) return
                current = item
                if (!keepPage(job, item, completed, paged)) return
                completed++
                current = null
            }
            finish(job, completed, DownloadJobV2Entity.STATUS_COMPLETED, null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LoggingManager.w("GrimmoryComicDownload", "Download failed: ${e.message}")
            downloadDao.updateRunningJob(
                job.copy(completedItems = completed, status = DownloadJobV2Entity.STATUS_FAILED, updatedAt = System.currentTimeMillis(), error = e.message),
                current?.copy(status = DownloadedItemV2Entity.STATUS_FAILED, updatedAt = System.currentTimeMillis(), error = e.message),
            )
        }
    }

    /** Fetches one page and records it, or returns false when the download was stopped meanwhile. */
    private suspend fun keepPage(
        job: DownloadJobV2Entity,
        item: DownloadedItemV2Entity,
        completed: Int,
        paged: com.iquintero.kavern.data.grimmory.GrimmoryPaged,
    ): Boolean {
        val page = requireNotNull(item.page)
        val bookId = requireNotNull(job.chapterId)
        return withContext(Dispatchers.IO) {
            paged.page(bookId, page).use { response ->
                val body = response.body ?: throw IOException("The server sent no page")
                val path = "${DownloadPaths.chapterRelativeDir(job.seriesId ?: bookId, job.volumeId, bookId)}/page-$page.${extensionOf(response.header("Content-Type"))}"
                storage.saveDownload {
                    if (downloadDao.getJob(job.id)?.status != DownloadJobV2Entity.STATUS_RUNNING) return@saveDownload false
                    val stored = body.byteStream().use { write(path, it) }
                    commit {
                        downloadDao.updateRunningJob(
                            job.copy(completedItems = completed + 1, updatedAt = System.currentTimeMillis()),
                            item.copy(
                                status = DownloadedItemV2Entity.STATUS_COMPLETED,
                                localPath = stored.localPath,
                                bytes = stored.bytes,
                                updatedAt = System.currentTimeMillis(),
                                error = null,
                            ),
                        )
                    }
                }
            }
        }
    }

    private suspend fun finish(
        job: DownloadJobV2Entity,
        completed: Int,
        status: String,
        error: String?,
    ) {
        downloadDao.updateRunningJob(job.copy(completedItems = completed, status = status, updatedAt = System.currentTimeMillis(), error = error))
    }

    companion object {
        const val FORMAT_GRIMMORY_COMIC = "grimmory-comic"

        /** The file extension for a page image the server sent, by its content type; the pages are shown by what they are, not by the name. */
        internal fun extensionOf(contentType: String?): String =
            when (contentType?.substringBefore(';')?.trim()?.lowercase()) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/gif" -> "gif"
                "image/avif" -> "avif"
                else -> "jpg"
            }
    }
}
