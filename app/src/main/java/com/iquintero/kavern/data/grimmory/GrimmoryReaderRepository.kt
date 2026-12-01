package com.iquintero.kavern.data.grimmory

import android.content.Context
import com.iquintero.kavern.core.network.NetworkMonitor
import com.iquintero.kavern.core.network.ServerAnswer
import com.iquintero.kavern.core.network.ServerConnectivity
import com.iquintero.kavern.core.storage.AppPreferences
import com.iquintero.kavern.core.sync.ProgressSyncWorker
import com.iquintero.kavern.core.util.runCatchingCancellable
import com.iquintero.kavern.data.download.DownloadPaths
import com.iquintero.kavern.data.download.DownloadStorageManager
import com.iquintero.kavern.data.local.db.dao.DownloadV2Dao
import com.iquintero.kavern.data.local.db.dao.ReaderDao
import com.iquintero.kavern.data.local.db.entity.DownloadedItemV2Entity
import com.iquintero.kavern.data.reader.OfflineFirstReading
import com.iquintero.kavern.data.reader.PageNotDownloadedException
import com.iquintero.kavern.data.reader.ReaderDownloads
import com.iquintero.kavern.data.reader.WorkerProgressSyncScheduler
import com.iquintero.kavern.data.reader.downloadedPage
import com.iquintero.kavern.data.sessions.ReadingPoint
import com.iquintero.kavern.data.sessions.ReadingSessionRecorder
import com.iquintero.kavern.data.sessions.ReadingSessionUploader
import com.iquintero.kavern.domain.model.ReaderBookInfo
import com.iquintero.kavern.domain.model.ReaderChapterNav
import com.iquintero.kavern.domain.model.ReaderImageResult
import com.iquintero.kavern.domain.model.ReaderPageResult
import com.iquintero.kavern.domain.model.ReaderProgress
import com.iquintero.kavern.domain.model.ReaderTimeLeft
import com.iquintero.kavern.domain.model.ReaderTocItem
import com.iquintero.kavern.domain.repository.ReaderRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.ResponseBody
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/**
 * The reader's view of a Grimmory server. A book is its own unit here: the ids the reader passes around are all the
 * book's id, and a "page" is one part of the book, as it is for the download engine that keeps books for offline.
 * How the reader lives with a server that may not be there is [OfflineFirstReading]'s, the same as for every server.
 */
internal class GrimmoryReaderRepository(
    private val context: Context,
    private val appPreferences: AppPreferences,
    private val readerDao: ReaderDao,
    private val downloadDao: DownloadV2Dao,
    private val server: GrimmoryServer,
    private val connectivity: ServerConnectivity,
    network: NetworkMonitor,
) : ReaderRepository {
    private val reading: GrimmoryReading get() = server.reading
    private val storage = DownloadStorageManager(context, appPreferences)
    private val recorder = ReadingSessionRecorder(readerDao)
    private val serverCalls = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scheduler = WorkerProgressSyncScheduler(context, appPreferences, network)
    private val offlineFirst =
        OfflineFirstReading(
            server = GrimmoryReaderServer(server, serverCalls),
            downloads =
                object : ReaderDownloads {
                    override suspend fun page(
                        chapterId: Int,
                        page: Int,
                    ) = storage.downloadedPage(downloadDao.getDownloadedPageForChapter(chapterId, page))

                    override suspend fun bookInfo(chapterId: Int) = offlineInfo(chapterId)
                },
            readerDao = readerDao,
            connectivity = connectivity,
            scheduler = scheduler,
            preferOfflinePages = { appPreferences.preferOfflinePagesFlow.first() },
            isActiveSession = appPreferences::isActiveSession,
        )

    override suspend fun getPageResult(
        chapterId: Int,
        page: Int,
    ): ReaderPageResult = offlineFirst.pageResult(chapterId, page)

    override suspend fun getImageResult(
        chapterId: Int,
        page: Int,
    ): ReaderImageResult {
        val kept = downloadDao.getDownloadedPageForChapter(chapterId, page)?.localPath?.takeIf { storage.exists(it) }
        if (kept != null) return ReaderImageResult(kept, true)
        if (!offlineFirst.canUseServer()) throw PageNotDownloadedException()
        return ReaderImageResult(server.paged.pageUrl(chapterId, page), false)
    }

    override suspend fun isPageDownloaded(
        chapterId: Int,
        page: Int,
    ): Boolean {
        val item = downloadDao.getDownloadedPageForChapter(chapterId, page) ?: return keptFile(chapterId) != null
        return item.localPath?.let { storage.exists(it) } == true
    }

    /** The PDF kept on the device for [bookId], if it is there. */
    private suspend fun keptFile(bookId: Int): DownloadedItemV2Entity? = downloadDao.getDownloadedFileForChapter(bookId)?.takeIf { storage.exists(it.localPath) }

    override suspend fun getProgress(chapterId: Int): ReaderProgress? = offlineFirst.progress(chapterId)

    override suspend fun setProgress(
        progress: ReaderProgress,
        totalPages: Int?,
    ) {
        val stamped = progress.stamped()
        record(stamped, totalPages)
        offlineFirst.setProgress(stamped)
        uploadReadingSessions()
    }

    override suspend fun saveProgressLocally(progress: ReaderProgress) {
        val stamped = progress.stamped()
        record(stamped, totalPages = null)
        offlineFirst.saveProgressLocally(stamped)
    }

    override suspend fun getTimeLeft(
        seriesId: Int,
        chapterId: Int,
    ): ReaderTimeLeft? = null

    override suspend fun getPdfFile(chapterId: Int): File? {
        keptFile(chapterId)?.localPath?.let { return storage.fileForReading(it, "pdf-reader", "chapter-$chapterId.pdf") }
        val temp = DownloadPaths.pdfTempFile(context, appPreferences.profile, chapterId)
        if (temp.isFile && temp.length() > 0) return temp
        if (!offlineFirst.canUseServer()) return null
        return try {
            withContext(Dispatchers.IO) { fetchPdf(chapterId, temp) }
        } catch (_: IOException) {
            null
        }
    }

    /** Fetches the book's file beside where it will be kept, so that a download that stops half way is not taken for a PDF. */
    private fun fetchPdf(
        bookId: Int,
        target: File,
    ): File {
        target.parentFile?.mkdirs()
        val partial = File(target.parentFile, target.name + ".part")
        try {
            server.paged.file(bookId).use { response -> copyBody(response.body, partial) }
            if (!partial.renameTo(target)) throw IOException("The PDF could not be kept")
        } finally {
            partial.delete()
        }
        return target
    }

    private fun copyBody(
        body: ResponseBody?,
        to: File,
    ) {
        val source = body ?: throw IOException("The server sent no file")
        source.byteStream().use { input -> to.outputStream().use { output -> input.copyTo(output) } }
    }

    override suspend fun getNextChapter(
        seriesId: Int,
        volumeId: Int,
        currentChapterId: Int,
    ): ReaderChapterNav? = offlineFirst.neighbour(seriesId, volumeId, currentChapterId, 1)

    override suspend fun getPreviousChapter(
        seriesId: Int,
        volumeId: Int,
        currentChapterId: Int,
    ): ReaderChapterNav? = offlineFirst.neighbour(seriesId, volumeId, currentChapterId, -1)

    override suspend fun getContinuePoint(seriesId: Int): ReaderChapterNav? = offlineFirst.continuePoint(seriesId)

    override suspend fun getBookInfo(chapterId: Int): ReaderBookInfo? = offlineFirst.bookInfo(chapterId)

    override suspend fun getLocalProgress(chapterId: Int): ReaderProgress? = offlineFirst.localProgress(chapterId)

    override suspend fun getCachedBookInfo(chapterId: Int): ReaderBookInfo? = offlineInfo(chapterId)

    override suspend fun getToc(chapterId: Int): List<ReaderTocItem> = offlineFirst.contents(chapterId)

    override suspend fun markSeriesRead(seriesId: Int) = setStatus(listOf(seriesId), "READ")

    override suspend fun markSeriesUnread(seriesId: Int) = setStatus(listOf(seriesId), "UNREAD")

    override suspend fun markVolumeRead(
        seriesId: Int,
        volumeIds: List<Int>,
    ) = setStatus(volumeIds, "READ")

    override suspend fun markVolumeUnread(
        seriesId: Int,
        volumeIds: List<Int>,
    ) = setStatus(volumeIds, "UNREAD")

    override suspend fun uploadReadingSessions() {
        if (!offlineFirst.canUseServer()) return
        runCatchingCancellable { ReadingSessionUploader(readerDao).upload { session -> ask { server.sessions.record(session) } != null } }
    }

    override suspend fun syncLocalProgress(): Boolean {
        if (!offlineFirst.canUseServer()) return false
        uploadReadingSessions()
        return offlineFirst.syncLocalProgress()
    }

    override suspend fun getLatestLocalProgress(seriesId: Int): ReaderProgress? = offlineFirst.latestLocalProgress(seriesId)

    override suspend fun getLatestLocalProgressForChapters(chapterIds: Set<Int>): ReaderProgress? = offlineFirst.latestLocalProgressForChapters(chapterIds)

    private suspend fun setStatus(
        ids: List<Int>,
        status: String,
    ) {
        runCatchingCancellable { ask { reading.setStatus(ids, status) } }
    }

    private var sessionUploadScheduledAt = 0L

    /**
     * A session is only over once the reading has been quiet for a while, and the app may not be open by then, so a job is set to
     * send it just after. Reading on pushes the job back; it is asked for at most once a minute.
     */
    private fun scheduleSessionUpload() {
        val now = System.currentTimeMillis()
        if (now - sessionUploadScheduledAt < SESSION_UPLOAD_THROTTLE_MS) return
        sessionUploadScheduledAt = now
        ProgressSyncWorker.enqueueAfterSessionGap(context, appPreferences.profile)
    }

    /** Keeps what the reader did as a reading session, with the time it happened. */
    private suspend fun record(
        progress: ReaderProgress,
        totalPages: Int?,
    ) {
        scheduleSessionUpload()
        recorder.record(pointOf(progress, totalPages))
    }

    override suspend fun noteOpened(
        progress: ReaderProgress,
        totalPages: Int?,
    ) = recorder.begin(pointOf(progress.stamped(), totalPages))

    /**
     * Where the reader is in the book, in thousandths of it, so that reading a long chapter counts for more than a short one and
     * reading within a chapter counts at all. Parts are weighed by size when the book's structure has been read in this run, and
     * count the same otherwise.
     */
    private suspend fun pointOf(
        progress: ReaderProgress,
        totalPages: Int?,
    ): ReadingPoint {
        val part = progress.page
        val paged = server.catalog.heldBook(progress.chapterId)?.isPaged == true
        val share =
            if (paged) {
                // A page is the unit here: being on the last one is being at the end.
                val total = totalPages ?: server.paged.known(progress.chapterId)
                if (part != null && total != null && total > 0) ((part + 1.0) / total).coerceIn(0.0, 1.0) else null
            } else {
                part?.let {
                    val within = withContext(Dispatchers.Default) { fractionWithin(partHtml(progress.chapterId, it), progress.bookScrollId) }
                    shareOfBook(it, within, server.epubs.known(progress.chapterId)?.sizes, totalPages)
                }
            }
        return ReadingPoint(
            bookId = progress.chapterId,
            seriesId = progress.seriesId,
            page = share?.let { (it * POSITION_UNITS).roundToInt() },
            pages = POSITION_UNITS.takeIf { share != null },
            atMs = progress.lastModifiedUtcMillis,
        )
    }

    /** The text of a part as the reader has it: the page kept from the server, else the downloaded one. */
    private suspend fun partHtml(
        bookId: Int,
        part: Int,
    ): String? = readerDao.getPage(bookId, part)?.html ?: downloadDao.getDownloadedPageForChapter(bookId, part)?.localPath?.let { storage.readText(it) }

    private fun ReaderProgress.stamped() = if (lastModifiedUtcMillis == 0L) copy(lastModifiedUtcMillis = System.currentTimeMillis()) else this

    /** Book info from what was downloaded, for when the server cannot be asked. */
    private suspend fun offlineInfo(bookId: Int): ReaderBookInfo? {
        val parts =
            downloadDao
                .getItemsForChapter(bookId)
                .filter { it.status == DownloadedItemV2Entity.STATUS_COMPLETED && it.page != null }
                .filter { it.localPath?.let { path -> storage.exists(path) } == true }
        // A PDF is kept as one file, so it has no parts to count.
        if (parts.isEmpty() && keptFile(bookId) == null) return null
        // Without the server the title comes from the list already held, which asking for it would not get.
        val book = server.catalog.heldBook(bookId)
        return ReaderBookInfo(
            pages = parts.maxOfOrNull { it.page ?: 0 }?.plus(1),
            seriesId = bookId,
            volumeId = bookId,
            libraryId = book?.libraryId,
            title = book?.title,
        )
    }

    /** Asks the server, but waits only a short while for one that has not been heard from; see [ServerConnectivity.askServerBlocking]. */
    private suspend fun <T> ask(block: () -> T): ServerAnswer<T>? = connectivity.askServerBlocking(serverCalls, block)

    private companion object {
        const val SESSION_UPLOAD_THROTTLE_MS = 60_000L
    }
}
