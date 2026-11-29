package com.iquintero.kavern.domain.reader

import com.iquintero.kavern.domain.model.Format
import com.iquintero.kavern.domain.model.ReaderBookInfo
import com.iquintero.kavern.domain.model.ReaderChapterNav
import com.iquintero.kavern.domain.model.ReaderProgress
import com.iquintero.kavern.domain.model.ReaderTimeLeft
import com.iquintero.kavern.domain.model.ReaderTocItem
import com.iquintero.kavern.domain.repository.ReaderRepository

class EpubReader(
    private val readerRepository: ReaderRepository,
) : BaseReader {
    override val format: Format = Format.Epub

    override suspend fun loadInitial(
        chapterId: Int,
        initialPage: Int,
    ): ReaderLoadResult = loadPage(chapterId, initialPage)

    override suspend fun loadPage(
        chapterId: Int,
        pageIndex: Int,
    ): ReaderLoadResult {
        val result = readerRepository.getPageResult(chapterId, pageIndex)
        return ReaderLoadResult(
            content = result.html,
            fromOffline = result.fromOffline,
            offlineAssetPaths = result.offlineAssetPaths,
        )
    }

    override suspend fun getBookInfo(chapterId: Int): ReaderBookInfo? = readerRepository.getBookInfo(chapterId)

    override suspend fun getToc(chapterId: Int): List<ReaderTocItem> = readerRepository.getToc(chapterId)

    override suspend fun getLocalProgress(chapterId: Int): ReaderProgress? = readerRepository.getLocalProgress(chapterId)

    override suspend fun getCachedBookInfo(chapterId: Int): ReaderBookInfo? = readerRepository.getCachedBookInfo(chapterId)

    override suspend fun getProgress(chapterId: Int): ReaderProgress? = readerRepository.getProgress(chapterId)

    override suspend fun setProgress(
        progress: ReaderProgress,
        totalPages: Int?,
    ) {
        readerRepository.setProgress(progress, totalPages)
    }

    override suspend fun saveProgressLocally(progress: ReaderProgress) {
        readerRepository.saveProgressLocally(progress)
    }

    override suspend fun noteOpened(
        progress: ReaderProgress,
        totalPages: Int?,
    ) = readerRepository.noteOpened(progress, totalPages)

    override suspend fun getTimeLeft(
        seriesId: Int,
        chapterId: Int,
    ): ReaderTimeLeft? = readerRepository.getTimeLeft(seriesId, chapterId)

    override suspend fun isPageDownloaded(
        chapterId: Int,
        pageIndex: Int,
    ): Boolean = readerRepository.isPageDownloaded(chapterId, pageIndex)

    override suspend fun getNextChapter(
        seriesId: Int,
        volumeId: Int,
        currentChapterId: Int,
    ): ReaderChapterNav? = readerRepository.getNextChapter(seriesId, volumeId, currentChapterId)

    override suspend fun getPreviousChapter(
        seriesId: Int,
        volumeId: Int,
        currentChapterId: Int,
    ): ReaderChapterNav? = readerRepository.getPreviousChapter(seriesId, volumeId, currentChapterId)
}
