package com.iquintero.kavern.data.grimmory

import com.iquintero.kavern.data.reader.ReaderServer
import com.iquintero.kavern.data.repository.ProgressUploadResult
import com.iquintero.kavern.data.repository.classifyProgressStatus
import com.iquintero.kavern.domain.model.ReaderBookInfo
import com.iquintero.kavern.domain.model.ReaderChapterNav
import com.iquintero.kavern.domain.model.ReaderProgress
import com.iquintero.kavern.domain.model.ReaderTocItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async

/**
 * What the reader asks of a Grimmory server. A book is its own unit here: the ids the reader passes around are all the book's id.
 *
 * The calls to the server block their thread and cannot be stopped from outside, so each is run on [calls] and only waited for:
 * the reader can give up on one and carry on at once, and the call ends by its own timeout and its answer is dropped.
 */
internal class GrimmoryReaderServer(
    private val server: GrimmoryServer,
    private val calls: CoroutineScope,
) : ReaderServer {
    private val reading: GrimmoryReading get() = server.reading

    private suspend fun <T> blocking(call: () -> T): T = calls.async { call() }.await()

    override suspend fun page(
        chapterId: Int,
        page: Int,
    ): String = blocking { reading.page(chapterId, page) }

    override suspend fun progress(chapterId: Int): ReaderProgress? =
        blocking { reading.place(chapterId) }?.let {
            ReaderProgress(chapterId, it.page, it.scrollId, chapterId, chapterId, null, it.updatedAtMs)
        }

    override suspend fun send(progress: ReaderProgress): ProgressUploadResult =
        try {
            blocking { reading.save(progress.chapterId, progress.page ?: 0, progress.bookScrollId) }
            ProgressUploadResult.Sent
        } catch (e: GrimmoryHttpException) {
            classifyProgressStatus(e.code)
        }

    override suspend fun bookInfo(chapterId: Int): ReaderBookInfo? =
        blocking {
            server.catalog.book(chapterId)?.let { book ->
                ReaderBookInfo(
                    pages = reading.parts(book),
                    seriesId = book.id,
                    volumeId = book.id,
                    libraryId = book.libraryId,
                    title = book.title,
                )
            }
        }

    override suspend fun contents(chapterId: Int): List<ReaderTocItem> = blocking { reading.contents(chapterId) }

    override suspend fun neighbour(
        seriesId: Int,
        volumeId: Int,
        chapterId: Int,
        step: Int,
    ): ReaderChapterNav? = blocking { reading.neighbour(chapterId, step) }?.let { ReaderChapterNav(it, it, it) }

    /** A book is read on its own, so where to continue is the book itself. */
    override suspend fun continuePoint(seriesId: Int): ReaderChapterNav = ReaderChapterNav(seriesId, seriesId, seriesId)
}
