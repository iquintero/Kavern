package com.iquintero.kavern.data.reader

import com.iquintero.kavern.core.network.ServerAnswer
import com.iquintero.kavern.core.network.ServerConnectivity
import com.iquintero.kavern.core.util.runCatchingCancellable
import com.iquintero.kavern.data.local.db.dao.ReaderDao
import com.iquintero.kavern.data.local.db.entity.CachedPageEntity
import com.iquintero.kavern.data.local.db.entity.LocalReaderProgressEntity
import com.iquintero.kavern.data.mapper.toDomain
import com.iquintero.kavern.data.mapper.toEntity
import com.iquintero.kavern.data.repository.ProgressSyncPlan
import com.iquintero.kavern.data.repository.ProgressUploadResult
import com.iquintero.kavern.data.repository.planProgressSync
import com.iquintero.kavern.domain.model.ReaderBookInfo
import com.iquintero.kavern.domain.model.ReaderChapterNav
import com.iquintero.kavern.domain.model.ReaderPageResult
import com.iquintero.kavern.domain.model.ReaderProgress
import com.iquintero.kavern.domain.model.ReaderTocItem
import kotlinx.coroutines.CancellationException
import java.io.IOException

/** What the reader needs from a kind of server. It only talks to the server: when to do so is [OfflineFirstReading]'s business. */
internal interface ReaderServer {
    /** The text of a page; fails when it cannot be had. */
    suspend fun page(
        chapterId: Int,
        page: Int,
    ): String

    /** The position the server has for the book, or null when it has none. Fails when the server cannot be reached. */
    suspend fun progress(chapterId: Int): ReaderProgress?

    /** Sends a position and says what the server made of it. */
    suspend fun send(progress: ReaderProgress): ProgressUploadResult

    suspend fun bookInfo(chapterId: Int): ReaderBookInfo?

    suspend fun contents(chapterId: Int): List<ReaderTocItem>

    /** The book after ([step] 1) or before ([step] -1) this one. */
    suspend fun neighbour(
        seriesId: Int,
        volumeId: Int,
        chapterId: Int,
        step: Int,
    ): ReaderChapterNav?

    suspend fun continuePoint(seriesId: Int): ReaderChapterNav?
}

/** What is kept on the device for a book, which differs between the kinds of server only in how it is laid out. */
internal interface ReaderDownloads {
    /** The page as it was downloaded, or null when it was not (or its file is gone). */
    suspend fun page(
        chapterId: Int,
        page: Int,
    ): ReaderPageResult?

    /** What the book is, worked out from its downloaded files. */
    suspend fun bookInfo(chapterId: Int): ReaderBookInfo?
}

/** How the app asks for the device's reading positions to be sent once the server can be reached. */
internal interface ProgressSyncScheduler {
    fun soon()

    /** After a failed send, when the worker that is running may already have read its batch. */
    fun afterFailure()
}

/** A page that was not downloaded, asked for without a server to get it from. */
class PageNotDownloadedException : IOException("Page not downloaded for offline reading")

/**
 * The reader's rules for living with a server that may not be there, the same for every kind of server: what is on the device
 * is used whenever the server cannot be counted on, the server is never waited for long, and what the reader did is kept on the
 * device until the server has it. A kind of server only supplies [ReaderServer] and [ReaderDownloads].
 */
internal class OfflineFirstReading(
    private val server: ReaderServer,
    private val downloads: ReaderDownloads,
    private val readerDao: ReaderDao,
    private val connectivity: ServerConnectivity,
    private val scheduler: ProgressSyncScheduler,
    private val preferOfflinePages: suspend () -> Boolean,
    private val isActiveSession: suspend () -> Boolean,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val tocCache = mutableMapOf<Int, List<ReaderTocItem>>()

    /** Whether to ask the server at all. */
    fun canUseServer(): Boolean = connectivity.canUseServer()

    /** The server's answer, or null when it did not come in time (see [ServerConnectivity.askServer]). */
    private suspend fun <T> ask(call: suspend () -> T): ServerAnswer<T>? = connectivity.askServer { ServerAnswer(call()) }

    suspend fun pageResult(
        chapterId: Int,
        page: Int,
    ): ReaderPageResult {
        val preferOffline = preferOfflinePages()
        val cached = readerDao.getPage(chapterId, page)?.html
        if (!canUseServer()) {
            // Without the server: a downloaded copy, else the text of a page that was read before (images need the server).
            return downloads.page(chapterId, page) ?: cached?.let { ReaderPageResult(it, false) } ?: throw PageNotDownloadedException()
        }
        // A copy on the device is used at once while the server has not been heard from, instead of waiting to find out.
        if (preferOffline || !connectivity.isConfirmed()) downloads.page(chapterId, page)?.let { return it }
        val fetched = runCatchingCancellable { fetchPage(chapterId, page) }
        fetched.getOrNull()?.let { return it }
        val failure = fetched.exceptionOrNull() ?: IOException("The server did not answer")
        if (!preferOffline) downloads.page(chapterId, page)?.let { return it }
        cached?.let { return ReaderPageResult(it, false) }
        throw if (failure is IOException && !canUseServer()) PageNotDownloadedException() else failure
    }

    private suspend fun fetchPage(
        chapterId: Int,
        page: Int,
    ): ReaderPageResult {
        val html = ask { server.page(chapterId, page) }?.value ?: throw IOException("The server did not answer")
        readerDao.upsertPage(CachedPageEntity(chapterId = chapterId, page = page, html = html, updatedAt = now()))
        return ReaderPageResult(html, false)
    }

    /**
     * Where the reader was: the newer of the device's position and the server's. A position that is only on the device is
     * sent on, and the server's is kept on the device so that the book can be opened without it later.
     */
    suspend fun progress(chapterId: Int): ReaderProgress? {
        val local = readerDao.getLocalProgress(chapterId)?.toDomain()
        if (!canUseServer()) return local
        val answer = runCatchingCancellable { ask { server.progress(chapterId) } }.getOrNull()
        // No answer in time: what is on the device is used, and the sync sends it when the server is back.
        if (answer == null) return local
        val remote = answer.value
        val latest =
            when {
                remote == null -> local
                local == null -> remote
                local.lastModifiedUtcMillis > remote.lastModifiedUtcMillis -> local
                else -> remote
            }
        if (local != null && latest === local) send(local)
        latest?.let { readerDao.upsertLocalProgress(it.toEntity()) }
        return latest
    }

    /**
     * Keeps a position, and sends it when the server can be used. Says what the server made of it, or null when it was not
     * tried because the server cannot be used.
     */
    suspend fun setProgress(progress: ReaderProgress): ProgressUploadResult? {
        val stamped = stamped(progress)
        if (!canUseServer()) {
            readerDao.upsertLocalProgress(stamped.toEntity())
            scheduler.soon()
            return null
        }
        val result = send(stamped)
        if (result == ProgressUploadResult.Sent) {
            // The server has it, so no copy is kept waiting; a newer one stored meanwhile stays.
            readerDao.getLocalProgress(stamped.chapterId)?.let {
                if (it.lastModifiedUtc <= stamped.lastModifiedUtcMillis) readerDao.clearLocalProgress(it.chapterId)
            }
        } else {
            readerDao.upsertLocalProgress(stamped.toEntity())
        }
        if (result == ProgressUploadResult.RetryableFailure) scheduler.afterFailure()
        return result
    }

    suspend fun saveProgressLocally(progress: ReaderProgress) {
        readerDao.upsertLocalProgress(stamped(progress).toEntity())
        scheduler.soon()
    }

    /** Sends what is waiting on the device. True when nothing is left to try again. */
    suspend fun syncLocalProgress(): Boolean {
        if (!canUseServer()) return false
        val locals = readerDao.getAllLocalProgress()
        var needsRetry = false
        for (entity in locals) {
            if (!isActiveSession()) return true
            // Once the server is found unreachable (e.g. a home server on mobile data) every further row would only
            // wait for the same timeout, so stop and leave them for the next attempt.
            if (!canUseServer()) return false
            if (!syncStored(entity)) needsRetry = true
        }
        return !needsRetry
    }

    /** Brings the server up to date with one stored position. False means it must be tried again later. */
    private suspend fun syncStored(entity: LocalReaderProgressEntity): Boolean {
        val local = entity.toDomain()
        // Without the server's copy there is no telling whether sending would overwrite newer reading.
        val remote =
            try {
                ask { server.progress(local.chapterId) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                null
            } ?: return false
        if (planProgressSync(local, remote.value) != ProgressSyncPlan.SendLocal) {
            readerDao.finishProgressSync(entity, replacement = null)
            return true
        }
        return when (send(local)) {
            ProgressUploadResult.Sent -> {
                readerDao.finishProgressSync(entity, replacement = null)
                true
            }
            ProgressUploadResult.RetryableFailure -> false
            // Progress the server will never take is dropped rather than retried for ever.
            ProgressUploadResult.Rejected -> {
                readerDao.finishProgressSync(entity, replacement = null)
                true
            }
        }
    }

    suspend fun bookInfo(chapterId: Int): ReaderBookInfo? =
        runCatchingCancellable {
            if (!canUseServer()) return@runCatchingCancellable downloads.bookInfo(chapterId)
            // What is on the device is as good as what the server would say, so it is used while the server is not confirmed.
            if (!connectivity.isConfirmed()) downloads.bookInfo(chapterId)?.let { return@runCatchingCancellable it }
            ask { server.bookInfo(chapterId) }?.value
        }.getOrNull() ?: downloads.bookInfo(chapterId)

    suspend fun contents(chapterId: Int): List<ReaderTocItem> {
        synchronized(tocCache) { tocCache[chapterId] }?.let { return it }
        if (!canUseServer()) return emptyList()
        val toc = runCatchingCancellable { ask { server.contents(chapterId) }?.value }.getOrNull().orEmpty()
        if (toc.isNotEmpty()) synchronized(tocCache) { tocCache[chapterId] = toc }
        return toc
    }

    suspend fun neighbour(
        seriesId: Int,
        volumeId: Int,
        chapterId: Int,
        step: Int,
    ): ReaderChapterNav? = runCatchingCancellable { ask { server.neighbour(seriesId, volumeId, chapterId, step) } }.getOrNull()?.value

    suspend fun continuePoint(seriesId: Int): ReaderChapterNav? = runCatchingCancellable { ask { server.continuePoint(seriesId) } }.getOrNull()?.value

    suspend fun latestLocalProgress(seriesId: Int): ReaderProgress? =
        runCatchingCancellable { readerDao.getAllLocalProgress() }
            .getOrDefault(emptyList())
            .filter { it.seriesId == seriesId }
            .maxByOrNull { it.lastModifiedUtc }
            ?.toDomain()

    suspend fun latestLocalProgressForChapters(chapterIds: Set<Int>): ReaderProgress? {
        if (chapterIds.isEmpty()) return null
        return runCatchingCancellable { readerDao.getAllLocalProgress() }
            .getOrDefault(emptyList())
            .filter { it.chapterId in chapterIds }
            .maxByOrNull { it.lastModifiedUtc }
            ?.toDomain()
    }

    suspend fun localProgress(chapterId: Int): ReaderProgress? = readerDao.getLocalProgress(chapterId)?.toDomain()

    /** Sends a position. Not hearing back in time is kept to be sent later, like any other failure to reach the server. */
    private suspend fun send(progress: ReaderProgress): ProgressUploadResult =
        try {
            ask { server.send(progress) }?.value ?: ProgressUploadResult.RetryableFailure
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            ProgressUploadResult.RetryableFailure
        } catch (_: Exception) {
            ProgressUploadResult.Rejected
        }

    private fun stamped(progress: ReaderProgress) = if (progress.lastModifiedUtcMillis == 0L) progress.copy(lastModifiedUtcMillis = now()) else progress
}
