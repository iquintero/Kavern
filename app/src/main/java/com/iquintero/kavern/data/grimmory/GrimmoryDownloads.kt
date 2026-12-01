package com.iquintero.kavern.data.grimmory

import com.iquintero.kavern.core.storage.AppPreferences
import com.iquintero.kavern.core.util.runCatchingCancellable
import com.iquintero.kavern.data.download.DownloadManagerV2
import com.iquintero.kavern.data.download.DownloadRequestV2
import com.iquintero.kavern.data.download.DownloadStorageManager
import com.iquintero.kavern.data.download.strategies.EpubDownloadStrategyV2
import com.iquintero.kavern.data.download.strategies.GrimmoryComicDownloadStrategy
import com.iquintero.kavern.data.download.strategies.GrimmoryPdfDownloadStrategy
import com.iquintero.kavern.data.local.db.KavernDatabase
import com.iquintero.kavern.data.local.db.entity.DownloadJobV2Entity
import com.iquintero.kavern.data.local.db.entity.DownloadedItemV2Entity
import com.iquintero.kavern.domain.model.DownloadJobType
import com.iquintero.kavern.domain.model.DownloadState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** What is known of one book's download. */
internal data class DownloadEntry(
    val bookId: Int,
    val state: DownloadState,
    val bytes: Long,
    /** How much of the download is done, in the engine's own parts. */
    val done: Int,
    val total: Int,
    val failed: Boolean,
    val updatedAt: Long,
)

/**
 * Downloading books to read without the server. A book is downloaded as a whole: the download engine keeps it page by
 * page, but nothing here or in the screens counts them.
 */
internal class GrimmoryDownloads(
    private val appPreferences: AppPreferences,
    database: KavernDatabase,
    private val manager: DownloadManagerV2,
) {
    private val db = database
    private val dao = database.downloadV2Dao()
    private val storage = DownloadStorageManager(appPreferences.appContext, appPreferences)

    /** Every book that is downloaded or being downloaded, the most recently touched first. */
    val entries: Flow<List<DownloadEntry>> =
        combine(dao.observeJobs(), dao.observeItemsByStatus(DownloadedItemV2Entity.STATUS_COMPLETED)) { jobs, done ->
            val jobsByBook = jobs.filter { it.chapterId != null }.groupBy { it.chapterId!! }
            val doneByBook = done.filter { it.chapterId != null }.groupBy { it.chapterId!! }
            (jobsByBook.keys + doneByBook.keys)
                .map { id ->
                    val mine = jobsByBook[id].orEmpty()
                    val parts = doneByBook[id].orEmpty()
                    val finished = (mine.isNotEmpty() && mine.all { it.status == DownloadJobV2Entity.STATUS_COMPLETED }) || (mine.isEmpty() && parts.isNotEmpty())
                    DownloadEntry(
                        bookId = id,
                        state = if (finished) DownloadState.Complete else DownloadState.Partial,
                        bytes = parts.sumOf { it.bytes ?: 0L },
                        done = mine.sumOf { it.completedItems ?: 0 },
                        total = mine.sumOf { it.totalItems ?: 0 },
                        failed = mine.any { it.status == DownloadJobV2Entity.STATUS_FAILED },
                        updatedAt = maxOf(mine.maxOfOrNull { it.updatedAt } ?: 0L, parts.maxOfOrNull { it.updatedAt } ?: 0L),
                    )
                }.sortedByDescending { it.updatedAt }
        }

    /** The download state of each book that has one, by book id. */
    val states: Flow<Map<Int, DownloadState>> = entries.map { list -> list.associate { it.bookId to it.state } }

    /**
     * How many parts of [book] are on the device, counted as far as the last one, or null when none is. A PDF is kept as one file, so
     * it has no parts to count: the pages the library knows it to have stand in.
     */
    suspend fun downloadedParts(book: GrimmoryBook): Int? {
        val items = dao.getItemsForChapter(book.id).filter { it.status == DownloadedItemV2Entity.STATUS_COMPLETED }
        val pages = items.mapNotNull { it.page }.maxOrNull()?.plus(1)
        val kept = book.format == GrimmoryBook.FORMAT_PDF && items.any { it.type == DownloadedItemV2Entity.TYPE_FILE }
        return pages ?: if (kept) book.pageCount ?: 1 else null
    }

    /** Queues [book] for download; [pages] is the number of parts it is fetched in (a PDF is one file, whatever its pages). */
    suspend fun download(
        book: GrimmoryBook,
        pages: Int,
    ) {
        val bookId = book.id
        manager.enqueue(
            DownloadRequestV2(
                type = DownloadJobType.Chapter,
                format =
                    when (book.format) {
                        GrimmoryBook.FORMAT_PDF -> GrimmoryPdfDownloadStrategy.FORMAT_GRIMMORY_PDF
                        GrimmoryBook.FORMAT_ARCHIVE -> GrimmoryComicDownloadStrategy.FORMAT_GRIMMORY_COMIC
                        else -> EpubDownloadStrategyV2.FORMAT_EPUB
                    },
                seriesId = bookId,
                volumeId = bookId,
                chapterId = bookId,
                pageCount = pages,
            ),
        )
    }

    /**
     * Queues every book of [books] that is not yet on the device. [partsOf] says how many parts a book is fetched in, and is null
     * for one the server cannot read; that one is skipped and the others still go on.
     */
    suspend fun downloadAll(
        books: List<GrimmoryBook>,
        partsOf: suspend (GrimmoryBook) -> Int?,
    ): SeriesQueued {
        val held = entries.first()
        val wanted = SeriesDownload.toQueue(books, held.associate { it.bookId to it.state }, held.filter { it.failed }.map { it.bookId }.toSet())
        var queued = 0
        wanted.forEach { book ->
            val parts = runCatchingCancellable { partsOf(book) }.getOrNull()
            if (parts != null) {
                download(book, parts)
                queued++
            }
        }
        return SeriesQueued(queued, skipped = wanted.size - queued)
    }

    /** Deletes what was downloaded of [bookId], and stops any download of it. */
    suspend fun remove(bookId: Int) {
        dao.deleteJobsForChapter(bookId)
        dao.getItemsForChapter(bookId).forEach { storage.deleteDownload(db, it.id) }
        dao.deleteItemsForChapter(bookId)
        storage.deleteAssets(bookId, bookId, bookId)
    }
}
