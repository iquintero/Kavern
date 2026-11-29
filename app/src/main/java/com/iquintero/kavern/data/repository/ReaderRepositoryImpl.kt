package com.iquintero.kavern.data.repository

import android.content.Context
import com.iquintero.kavern.core.network.NetworkMonitor
import com.iquintero.kavern.core.network.ServerConnectivity
import com.iquintero.kavern.core.storage.AppPreferences
import com.iquintero.kavern.core.storage.KavitaProfile
import com.iquintero.kavern.core.sync.ProgressSyncWorker
import com.iquintero.kavern.core.util.runCatchingCancellable
import com.iquintero.kavern.data.api.KavitaApi
import com.iquintero.kavern.data.api.KavitaApis
import com.iquintero.kavern.data.api.dto.BookChapterItemDto
import com.iquintero.kavern.data.download.DownloadPaths
import com.iquintero.kavern.data.download.DownloadStorageManager
import com.iquintero.kavern.data.local.db.dao.DownloadV2Dao
import com.iquintero.kavern.data.local.db.dao.ReaderDao
import com.iquintero.kavern.data.local.db.entity.CachedPageEntity
import com.iquintero.kavern.data.local.db.entity.DownloadJobV2Entity
import com.iquintero.kavern.data.local.db.entity.DownloadedItemV2Entity
import com.iquintero.kavern.data.local.db.entity.LocalReaderProgressEntity
import com.iquintero.kavern.data.mapper.toDomain
import com.iquintero.kavern.data.mapper.toDto
import com.iquintero.kavern.data.mapper.toEntity
import com.iquintero.kavern.data.reader.KavitaReaderServer
import com.iquintero.kavern.data.reader.OfflineFirstReading
import com.iquintero.kavern.data.reader.PageNotDownloadedException
import com.iquintero.kavern.data.reader.ReaderDownloads
import com.iquintero.kavern.data.reader.WorkerProgressSyncScheduler
import com.iquintero.kavern.data.reader.downloadedPage
import com.iquintero.kavern.domain.model.Format
import com.iquintero.kavern.domain.model.ReaderBookInfo
import com.iquintero.kavern.domain.model.ReaderChapterNav
import com.iquintero.kavern.domain.model.ReaderImageResult
import com.iquintero.kavern.domain.model.ReaderPageResult
import com.iquintero.kavern.domain.model.ReaderProgress
import com.iquintero.kavern.domain.model.ReaderTimeLeft
import com.iquintero.kavern.domain.model.ReaderTocItem
import com.iquintero.kavern.domain.repository.ReaderRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.util.Locale
import java.util.zip.ZipFile

private const val HTTP_TOO_MANY_REQUESTS = 429

internal enum class ProgressUploadResult {
    Sent,
    RetryableFailure,
    Rejected,
}

/**
 * Maps a progress upload's HTTP status to what the sync queue should do with the row.
 * Authentication failures are retryable: the row is valid, the session just needs fixing.
 * Other 4xx answers will never succeed for this row, so it is dropped rather than retried forever.
 */
internal fun classifyProgressStatus(status: Int): ProgressUploadResult =
    when {
        status in 200..299 -> ProgressUploadResult.Sent
        status == HttpURLConnection.HTTP_CLIENT_TIMEOUT ||
            status == HTTP_TOO_MANY_REQUESTS ||
            status == HttpURLConnection.HTTP_UNAUTHORIZED ||
            status == HttpURLConnection.HTTP_FORBIDDEN ||
            status in 500..599 -> ProgressUploadResult.RetryableFailure
        else -> ProgressUploadResult.Rejected
    }

/** What a stored reading position needs once the server's own copy is known. */
internal enum class ProgressSyncPlan {
    /** The server is behind: this position has to be sent. */
    SendLocal,

    /** The server already has this position, so sending it again would only add an empty reading event. */
    AlreadyOnServer,

    /** The server has a different, more recent position (read elsewhere meanwhile), which is kept. */
    ServerIsNewer,
}

internal fun planProgressSync(
    local: ReaderProgress,
    remote: ReaderProgress?,
): ProgressSyncPlan =
    when {
        remote == null -> ProgressSyncPlan.SendLocal
        remote.page == local.page && (local.bookScrollId == null || remote.bookScrollId == local.bookScrollId) ->
            ProgressSyncPlan.AlreadyOnServer
        local.lastModifiedUtcMillis > remote.lastModifiedUtcMillis -> ProgressSyncPlan.SendLocal
        else -> ProgressSyncPlan.ServerIsNewer
    }

class ReaderRepositoryImpl(
    private val context: Context,
    private val appPreferences: AppPreferences,
    private val apis: KavitaApis,
    private val connectivity: ServerConnectivity,
    private val network: NetworkMonitor,
    private val readerDao: ReaderDao,
    private val downloadV2Dao: DownloadV2Dao? = null,
    /** The name of a series from what was listed before, for a title when the server cannot be asked. */
    private val cachedSeriesName: suspend (Int) -> String? = { null },
) : ReaderRepository {
    private val archiveEntryCache = mutableMapOf<String, List<String>>()
    private val downloadStorageManager = DownloadStorageManager(context, appPreferences)
    private val reading =
        OfflineFirstReading(
            server = KavitaReaderServer(::apiOrThrow),
            downloads =
                object : ReaderDownloads {
                    override suspend fun page(
                        chapterId: Int,
                        page: Int,
                    ) = downloadStorageManager.downloadedPage(downloadV2Dao?.getDownloadedPageForChapter(chapterId, page))

                    override suspend fun bookInfo(chapterId: Int) = getOfflineBookInfo(chapterId)
                },
            readerDao = readerDao,
            connectivity = connectivity,
            scheduler = WorkerProgressSyncScheduler(context, appPreferences, network),
            preferOfflinePages = { appPreferences.preferOfflinePagesFlow.first() },
            isActiveSession = appPreferences::isActiveSession,
        )

    override suspend fun getPageResult(
        chapterId: Int,
        page: Int,
    ): ReaderPageResult = reading.pageResult(chapterId, page)

    override suspend fun getImageResult(
        chapterId: Int,
        page: Int,
    ): ReaderImageResult {
        val downloadedV2 = downloadV2Dao?.getDownloadedPageForChapter(chapterId, page)
        val downloadedPath =
            downloadedV2?.localPath?.let { path ->
                if (isPathPresent(path)) path else null
            }
        if (downloadedPath != null) {
            return ReaderImageResult(downloadedPath, true)
        }
        val archiveItem = downloadV2Dao?.getDownloadedFileForChapter(chapterId)
        val archivePath =
            archiveItem?.localPath?.let { path ->
                if (isPathPresent(path)) path else null
            }
        if (archivePath != null) {
            extractImageFromArchive(archivePath, chapterId, page)?.let { path ->
                return ReaderImageResult(path, true)
            }
        }
        if (!isOnlineAllowed()) {
            throw PageNotDownloadedException()
        }
        val config = appPreferences.kavitaConfigFlow.first()
        if (!config.isConfigured) {
            throw IOException("Server or API key not configured")
        }
        return ReaderImageResult(config.comicPageUrl(chapterId, page), false)
    }

    override suspend fun getPage(
        chapterId: Int,
        page: Int,
    ): String = getPageResult(chapterId, page).html

    override suspend fun isPageDownloaded(
        chapterId: Int,
        page: Int,
    ): Boolean {
        val v2Item = downloadV2Dao?.getDownloadedPageForChapter(chapterId, page)
        if (v2Item != null) {
            val path = v2Item.localPath
            if (!path.isNullOrBlank()) {
                val present = isPathPresent(path)
                if (!present) return false
                return present
            }
        }
        val archiveItem = downloadV2Dao?.getDownloadedFileForChapter(chapterId)
        val archivePath =
            archiveItem?.localPath?.let { path ->
                if (isPathPresent(path)) path else null
            }
        if (archivePath != null) {
            val entryNames = listArchiveImageEntries(archivePath)
            return page in entryNames.indices
        }
        return false
    }

    override suspend fun getProgress(chapterId: Int): ReaderProgress? = reading.progress(chapterId)

    override suspend fun setProgress(
        progress: ReaderProgress,
        totalPages: Int?,
    ) {
        val sent = reading.setProgress(progress)
        if (sent == null) return
        val stamped = if (progress.lastModifiedUtcMillis == 0L) progress.copy(lastModifiedUtcMillis = System.currentTimeMillis()) else progress
        maybeDeleteAfterCompletion(stamped, totalPages)
        maybeDeleteAfterSlidingWindow(stamped)
    }

    override suspend fun saveProgressLocally(progress: ReaderProgress) = reading.saveProgressLocally(progress)

    /** Kavita builds reading sessions itself from the progress it is sent, so there is nothing to record or upload here. */
    override suspend fun uploadReadingSessions() = Unit

    override suspend fun getTimeLeft(
        seriesId: Int,
        chapterId: Int,
    ): ReaderTimeLeft? =
        runCatchingCancellable {
            val api = apiOrThrow()
            val resp = api.getTimeLeftForChapter(seriesId, chapterId)
            if (resp.isSuccessful) resp.body()?.toDomain() else null
        }.getOrNull()

    override suspend fun getPdfFile(chapterId: Int): File? {
        val config = appPreferences.kavitaConfigFlow.first()
        val existing =
            downloadV2Dao
                ?.getDownloadedFileForChapter(chapterId)
        if (existing != null && downloadStorageManager.exists(existing.localPath)) {
            val path = existing.localPath ?: return null
            return downloadStorageManager.fileForReading(path, "pdf-reader", "chapter-$chapterId.pdf")
        }
        val bookInfo = getBookInfo(chapterId)
        val storedPdf =
            bookInfo
                ?.seriesId
                ?.let { DownloadPaths.pdfFile(context, appPreferences.profile, it, bookInfo.volumeId, chapterId) }
        if (storedPdf?.exists() == true) {
            recordPdfDownloadIfMissing(chapterId, storedPdf)
            return storedPdf
        }
        if (appPreferences.profile == KavitaProfile.Legacy) {
            val legacyTarget = context.getExternalFilesDir("Kavern/downloads/pdfs")?.resolve("pdf-$chapterId.pdf")
            if (legacyTarget?.isFile == true) {
                recordPdfDownloadIfMissing(chapterId, legacyTarget)
                return legacyTarget
            }
        }
        val tempTarget = DownloadPaths.pdfTempFile(context, appPreferences.profile, chapterId)
        if (tempTarget.exists()) {
            return tempTarget
        }

        val api =
            try {
                apiOrThrow()
            } catch (_: IOException) {
                return null
            }
        val pdf = api.fetchPdfForReading(chapterId, config.apiKey, tempTarget)
        if (com.iquintero.kavern.core.logging.LoggingManager
                .isDebugEnabled()
        ) {
            com.iquintero.kavern.core.logging.LoggingManager.d(
                "PdfReader",
                "Saved temp PDF: ${tempTarget.absolutePath}",
            )
        }
        return pdf
    }

    private suspend fun recordPdfDownloadIfMissing(
        chapterId: Int,
        target: File,
    ) {
        val dao = downloadV2Dao ?: return
        val now = System.currentTimeMillis()
        val existingItems = dao.getItemsForChapter(chapterId)
        val fileItem =
            existingItems.firstOrNull { it.type == DownloadedItemV2Entity.TYPE_FILE }
        val bookInfo = getBookInfo(chapterId)
        val seriesId = fileItem?.seriesId ?: bookInfo?.seriesId
        val volumeId = fileItem?.volumeId ?: bookInfo?.volumeId
        val bytes = target.length()
        if (fileItem != null) {
            dao.upsertItems(
                listOf(
                    fileItem.copy(
                        seriesId = seriesId,
                        volumeId = volumeId,
                        localPath = target.absolutePath,
                        bytes = bytes,
                        status = DownloadedItemV2Entity.STATUS_COMPLETED,
                        updatedAt = now,
                        error = null,
                    ),
                ),
            )
            val jobId = fileItem.jobId
            dao.getJob(jobId)?.let { job ->
                dao.updateJob(
                    job.copy(
                        seriesId = seriesId ?: job.seriesId,
                        volumeId = volumeId ?: job.volumeId,
                        status = DownloadJobV2Entity.STATUS_COMPLETED,
                        completedItems = 1,
                        updatedAt = now,
                        error = null,
                    ),
                )
            }
            return
        }
        val job =
            DownloadJobV2Entity(
                type = DownloadJobV2Entity.TYPE_CHAPTER,
                format = com.iquintero.kavern.data.download.strategies.PdfDownloadStrategyV2.FORMAT_PDF,
                strategy = com.iquintero.kavern.data.download.strategies.PdfDownloadStrategyV2.FORMAT_PDF,
                seriesId = seriesId,
                volumeId = volumeId,
                chapterId = chapterId,
                status = DownloadJobV2Entity.STATUS_COMPLETED,
                totalItems = 1,
                completedItems = 1,
                priority = 0,
                createdAt = now,
                updatedAt = now,
                error = null,
            )
        val jobId = dao.insertJob(job)
        val item =
            DownloadedItemV2Entity(
                jobId = jobId,
                type = DownloadedItemV2Entity.TYPE_FILE,
                seriesId = seriesId,
                volumeId = volumeId,
                chapterId = chapterId,
                page = null,
                url = null,
                localPath = target.absolutePath,
                bytes = bytes,
                checksum = null,
                status = DownloadedItemV2Entity.STATUS_COMPLETED,
                createdAt = now,
                updatedAt = now,
                format = Format.Pdf,
                error = null,
            )
        dao.upsertItems(listOf(item))
    }

    override suspend fun getNextChapter(
        seriesId: Int,
        volumeId: Int,
        currentChapterId: Int,
    ): ReaderChapterNav? = reading.neighbour(seriesId, volumeId, currentChapterId, 1)

    override suspend fun getPreviousChapter(
        seriesId: Int,
        volumeId: Int,
        currentChapterId: Int,
    ): ReaderChapterNav? = reading.neighbour(seriesId, volumeId, currentChapterId, -1)

    override suspend fun getContinuePoint(seriesId: Int): ReaderChapterNav? = reading.continuePoint(seriesId)

    override suspend fun getBookInfo(chapterId: Int): ReaderBookInfo? = reading.bookInfo(chapterId)

    override suspend fun getLocalProgress(chapterId: Int): ReaderProgress? = reading.localProgress(chapterId)

    override suspend fun getCachedBookInfo(chapterId: Int): ReaderBookInfo? = getOfflineBookInfo(chapterId)

    override suspend fun getToc(chapterId: Int): List<ReaderTocItem> = reading.contents(chapterId)

    override suspend fun markSeriesRead(seriesId: Int) {
        runCatchingCancellable {
            val api = apiOrThrow()
            api.markSeriesRead(
                com.iquintero.kavern.data.api.dto
                    .MarkSeriesDto(seriesId),
            )
        }
        runCatchingCancellable { handleDeleteAfterRead(seriesId = seriesId, volumeIds = null) }
    }

    override suspend fun markSeriesUnread(seriesId: Int) {
        runCatchingCancellable {
            val api = apiOrThrow()
            api.markSeriesUnread(
                com.iquintero.kavern.data.api.dto
                    .MarkSeriesDto(seriesId),
            )
        }
        runCatchingCancellable { clearDeleteAfterHistory(seriesId) }
    }

    override suspend fun markVolumeRead(
        seriesId: Int,
        volumeIds: List<Int>,
    ) {
        runCatchingCancellable {
            val api = apiOrThrow()
            api.markMultipleRead(
                com.iquintero.kavern.data.api.dto
                    .MarkMultipleDto(seriesId, volumeIds = volumeIds),
            )
        }
        runCatchingCancellable { handleDeleteAfterRead(seriesId = seriesId, volumeIds = volumeIds) }
    }

    override suspend fun markVolumeUnread(
        seriesId: Int,
        volumeIds: List<Int>,
    ) {
        runCatchingCancellable {
            val api = apiOrThrow()
            api.markMultipleUnread(
                com.iquintero.kavern.data.api.dto
                    .MarkMultipleDto(seriesId, volumeIds = volumeIds),
            )
        }
        // no-op for delete-after; sliding window is handled via progress
    }

    override suspend fun syncLocalProgress(): Boolean = reading.syncLocalProgress()

    override suspend fun getLatestLocalProgress(seriesId: Int): ReaderProgress? = reading.latestLocalProgress(seriesId)

    override suspend fun getLatestLocalProgressForChapters(chapterIds: Set<Int>): ReaderProgress? = reading.latestLocalProgressForChapters(chapterIds)

    private suspend fun apiOrThrow(): KavitaApi {
        val config = appPreferences.kavitaConfigFlow.first()
        check(config.isConfigured) { "Not authenticated" }
        if (!isOnlineAllowed()) throw IOException("Offline")

        return apis.createAuthenticated(config)
    }

    private suspend fun isPathPresent(path: String): Boolean = downloadStorageManager.exists(path)

    private suspend fun extractImageFromArchive(
        archivePath: String,
        chapterId: Int,
        page: Int,
    ): String? {
        val entries = listArchiveImageEntries(archivePath)
        val entryName = entries.getOrNull(page) ?: return null
        val extension =
            entryName
                .substringAfterLast('.', "jpg")
                .lowercase(Locale.US)
                .ifBlank { "jpg" }
        val target =
            DownloadPaths.imagePageCacheFile(
                context = context,
                profile = appPreferences.profile,
                chapterId = chapterId,
                page = page,
                extension = extension,
            )
        if (target.exists()) {
            return target.absolutePath
        }
        target.parentFile?.mkdirs()
        val archiveFile = archiveFileForReading(archivePath, chapterId) ?: return null
        return runCatching {
            ZipFile(archiveFile).use { zip ->
                val entry = zip.getEntry(entryName) ?: return@runCatching null
                zip.getInputStream(entry).use { input ->
                    target.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                target.absolutePath
            }
        }.getOrNull()
    }

    private suspend fun listArchiveImageEntries(path: String): List<String> {
        archiveEntryCache[path]?.let { return it }
        val archiveFile = archiveFileForReading(path, path.hashCode()) ?: return emptyList()
        val entries =
            runCatching {
                ZipFile(archiveFile).use { zip ->
                    zip.comicImageEntries().map { it.name }
                }
            }.getOrDefault(emptyList())
        archiveEntryCache[path] = entries
        return entries
    }

    private suspend fun archiveFileForReading(
        path: String,
        chapterId: Int,
    ): File? = downloadStorageManager.fileForReading(path, "archive-reader", "chapter-$chapterId.cbz")

    // "Online" also means the server answered recently: on mobile data a home server just hangs until it times out.
    private fun isOnlineAllowed(): Boolean = connectivity.canUseServer()

    private suspend fun getOfflineBookInfo(chapterId: Int): ReaderBookInfo? {
        val items = downloadV2Dao?.getItemsForChapter(chapterId).orEmpty()
        if (items.isEmpty()) return null
        val completed =
            buildList {
                items
                    .filter { it.status == DownloadedItemV2Entity.STATUS_COMPLETED && it.page != null }
                    .forEach { item ->
                        val path = item.localPath
                        if (path != null && isPathPresent(path)) {
                            add(item)
                        }
                    }
            }
        val progress = readerDao.getLocalProgress(chapterId)
        if (completed.isEmpty()) {
            var fileItem: DownloadedItemV2Entity? = null
            for (item in items) {
                if (item.status == DownloadedItemV2Entity.STATUS_COMPLETED &&
                    item.type == DownloadedItemV2Entity.TYPE_FILE &&
                    item.localPath != null &&
                    isPathPresent(item.localPath)
                ) {
                    fileItem = item
                    break
                }
            }
            val archivePath = fileItem?.localPath
            if (archivePath != null) {
                val entries = listArchiveImageEntries(archivePath)
                if (entries.isNotEmpty()) {
                    val title =
                        runCatching {
                            context.getString(
                                com.iquintero.kavern.R.string.series_detail_chapter_fallback,
                                chapterId,
                            )
                        }.getOrNull()
                    return ReaderBookInfo(
                        pages = entries.size,
                        seriesId = progress?.seriesId ?: fileItem.seriesId,
                        volumeId = progress?.volumeId ?: fileItem.volumeId,
                        libraryId = progress?.libraryId,
                        title = (progress?.seriesId ?: fileItem.seriesId)?.let { cachedSeriesName(it) },
                        pageTitle = title,
                    )
                }
            }
            return null
        }
        val maxPage = completed.maxOf { it.page ?: 0 }
        val seriesId = progress?.seriesId ?: completed.firstOrNull()?.seriesId
        val volumeId = progress?.volumeId ?: completed.firstOrNull()?.volumeId
        val libraryId = progress?.libraryId
        val title =
            runCatching {
                context.getString(
                    com.iquintero.kavern.R.string.series_detail_chapter_fallback,
                    chapterId,
                )
            }.getOrNull()
        return ReaderBookInfo(
            pages = maxPage + 1,
            seriesId = seriesId,
            volumeId = volumeId,
            libraryId = libraryId,
            title = seriesId?.let { cachedSeriesName(it) },
            pageTitle = title,
        )
    }

    /**
     * Apply delete-after-read preferences: keep at most `depth` recently marked read volumes.
     * When depth is 1, delete the current read volumes immediately.
     */
    private suspend fun handleDeleteAfterRead(
        seriesId: Int?,
        volumeIds: List<Int>?,
    ) {
        val dao = downloadV2Dao ?: return
        val enabled = appPreferences.deleteAfterMarkReadFlow.first()
        if (!enabled) return
        val depth = appPreferences.deleteAfterReadDepthFlow.first().coerceIn(1, 5)

        if (volumeIds.isNullOrEmpty()) {
            if (seriesId != null) {
                deleteDownloadedSeries(seriesId)
            }
            return
        }

        if (depth == 1) {
            volumeIds.forEach { id ->
                deleteDownloadedVolume(id)
            }
            return
        }

        // For volume-level completion, just delete the completed volumes when depth is 1.
        if (depth == 1) {
            volumeIds.forEach { id -> deleteDownloadedVolume(id) }
        }
    }

    private suspend fun clearDeleteAfterHistory(seriesId: Int?) {
        if (seriesId != null) {
            deleteDownloadedSeries(seriesId)
        }
    }

    private suspend fun deleteDownloadedItems(items: List<DownloadedItemV2Entity>) {
        if (items.isEmpty()) return
        items.forEach { item ->
            runCatchingCancellable {
                val path = item.localPath ?: return@runCatchingCancellable
                downloadStorageManager.delete(path)
            }
        }
        items.forEach { item ->
            runCatchingCancellable { downloadV2Dao?.deleteItemById(item.id) }
        }
    }

    private suspend fun deleteDownloadedSeries(seriesId: Int) {
        val dao = downloadV2Dao ?: return
        deleteDownloadedItems(dao.getItemsForSeries(seriesId))
        dao.deleteItemsForSeries(seriesId)
        dao.deleteJobsForSeries(seriesId)
    }

    private suspend fun deleteDownloadedVolume(volumeId: Int) {
        val dao = downloadV2Dao ?: return
        deleteDownloadedItems(dao.getItemsForVolume(volumeId))
        dao.deleteItemsForVolume(volumeId)
        dao.deleteJobsForVolume(volumeId)
    }

    private suspend fun maybeDeleteAfterCompletion(
        progress: ReaderProgress,
        totalPages: Int?,
    ) {
        val enabled = appPreferences.deleteAfterMarkReadFlow.first()
        if (!enabled) return
        val count = totalPages ?: return
        if (count <= 0) return
        if ((progress.page ?: 0) < count - 1) return
        val volumeId = progress.volumeId ?: return
        handleDeleteAfterRead(seriesId = progress.seriesId, volumeIds = listOf(volumeId))
    }

    private suspend fun maybeDeleteAfterSlidingWindow(progress: ReaderProgress) {
        val enabled = appPreferences.deleteAfterMarkReadFlow.first()
        if (!enabled) return
        val depth = appPreferences.deleteAfterReadDepthFlow.first().coerceIn(1, 5)
        val page = progress.page ?: return
        val cutoff = page - depth + 1
        if (cutoff < 0) return
        val dao = downloadV2Dao ?: return
        val items = dao.getItemsForChapterBeforePage(progress.chapterId, cutoff)
        deleteDownloadedItems(items)
    }
}
