package com.iquintero.kavern.data.reader

import com.iquintero.kavern.data.local.db.dao.ReaderDao
import com.iquintero.kavern.data.local.db.entity.CachedPageEntity
import com.iquintero.kavern.data.local.db.entity.LocalReaderProgressEntity
import com.iquintero.kavern.data.local.db.entity.ReadingSessionEntity

/** The reader's tables held in memory. */
internal class FakeReaderDao : ReaderDao {
    val pages = mutableMapOf<Pair<Int, Int>, CachedPageEntity>()
    val progress = mutableMapOf<Int, LocalReaderProgressEntity>()

    override suspend fun upsertPage(page: CachedPageEntity) {
        pages[page.chapterId to page.page] = page
    }

    override suspend fun getPage(
        chapterId: Int,
        page: Int,
    ) = pages[chapterId to page]

    override suspend fun clearChapter(chapterId: Int) {
        pages.keys.removeAll { it.first == chapterId }
    }

    override suspend fun upsertLocalProgress(progress: LocalReaderProgressEntity) {
        this.progress[progress.chapterId] = progress
    }

    override suspend fun getLocalProgress(chapterId: Int) = progress[chapterId]

    override suspend fun getAllLocalProgress() = progress.values.toList()

    override suspend fun clearLocalProgress(chapterId: Int) {
        progress.remove(chapterId)
    }

    override suspend fun insertReadingSession(session: ReadingSessionEntity): Long = 0

    override suspend fun updateReadingSession(session: ReadingSessionEntity) = Unit

    override suspend fun latestOpenReadingSession(bookId: Int): ReadingSessionEntity? = null

    override suspend fun finishedReadingSessions(endedBefore: Long): List<ReadingSessionEntity> = emptyList()

    override suspend fun markReadingSessionUploaded(id: Long) = Unit

    override suspend fun deleteReadingSession(id: Long) = Unit
}
