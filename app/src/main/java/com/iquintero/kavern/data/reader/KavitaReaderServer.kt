package com.iquintero.kavern.data.reader

import com.iquintero.kavern.core.util.runCatchingCancellable
import com.iquintero.kavern.data.api.KavitaApi
import com.iquintero.kavern.data.api.dto.BookChapterItemDto
import com.iquintero.kavern.data.api.dto.ChapterDto
import com.iquintero.kavern.data.mapper.toDomain
import com.iquintero.kavern.data.mapper.toDto
import com.iquintero.kavern.data.repository.ProgressUploadResult
import com.iquintero.kavern.data.repository.classifyProgressStatus
import com.iquintero.kavern.domain.model.ReaderBookInfo
import com.iquintero.kavern.domain.model.ReaderChapterNav
import com.iquintero.kavern.domain.model.ReaderProgress
import com.iquintero.kavern.domain.model.ReaderTocItem

/** What the reader asks of a Kavita server. [api] fails when there is no server to ask. */
internal class KavitaReaderServer(
    private val api: suspend () -> KavitaApi,
) : ReaderServer {
    override suspend fun page(
        chapterId: Int,
        page: Int,
    ): String {
        val resp = api().getBookPage(chapterId, page)
        if (!resp.isSuccessful) throw Exception("Error loading page: HTTP ${resp.code()} ${resp.message()}")
        return resp.body() ?: throw Exception("Empty page body")
    }

    override suspend fun progress(chapterId: Int): ReaderProgress? {
        val resp = api().getReaderProgress(chapterId)
        return if (resp.isSuccessful) resp.body()?.toDomain() else null
    }

    override suspend fun send(progress: ReaderProgress): ProgressUploadResult {
        val response = api().setReaderProgress(progress.toDto())
        response.errorBody()?.close()
        return classifyProgressStatus(response.code())
    }

    override suspend fun bookInfo(chapterId: Int): ReaderBookInfo? {
        val api = api()
        val resp = api.getBookInfo(chapterId)
        if (!resp.isSuccessful) return null
        val info = resp.body()?.toDomain() ?: return null
        return if (!info.pageTitle.isNullOrBlank()) info else info.copy(chapterNumber = chapterNumber(api, info, chapterId))
    }

    override suspend fun contents(chapterId: Int): List<ReaderTocItem> {
        val resp = api().getBookChapters(chapterId)
        return if (resp.isSuccessful) resp.body().orEmpty().flatMap { flattenTocItem(it, 0) } else emptyList()
    }

    override suspend fun neighbour(
        seriesId: Int,
        volumeId: Int,
        chapterId: Int,
        step: Int,
    ): ReaderChapterNav? {
        val api = api()
        val resp = if (step >= 0) api.getNextChapter(seriesId, volumeId, chapterId) else api.getPreviousChapter(seriesId, volumeId, chapterId)
        if (!resp.isSuccessful) return null
        val id = resp.body() ?: return null
        return ReaderChapterNav(seriesId = seriesId, volumeId = volumeId, chapterId = id)
    }

    override suspend fun continuePoint(seriesId: Int): ReaderChapterNav? {
        val resp = api().getContinuePoint(seriesId)
        if (!resp.isSuccessful) return null
        val chapter = resp.body() ?: return null
        return ReaderChapterNav(seriesId = seriesId, volumeId = chapter.volumeId, chapterId = chapter.id, pagesRead = chapter.pagesRead)
    }

    private fun flattenTocItem(
        item: BookChapterItemDto,
        depth: Int,
    ): List<ReaderTocItem> {
        val title = item.title?.trim().orEmpty()
        val self =
            if (title.isEmpty()) {
                emptyList()
            } else {
                listOf(
                    ReaderTocItem(
                        title = title,
                        page = item.page ?: 0,
                        anchor =
                            item.part
                                ?.trim()
                                ?.removePrefix("#")
                                ?.takeIf { it.isNotEmpty() },
                        depth = depth,
                    ),
                )
            }
        return self + item.children.orEmpty().flatMap { flattenTocItem(it, if (self.isEmpty()) depth else depth + 1) }
    }

    private suspend fun chapterNumber(
        api: KavitaApi,
        info: ReaderBookInfo,
        chapterId: Int,
    ): String? {
        val volume =
            info.volumeId?.let { volumeId ->
                runCatchingCancellable { api.getVolumeById(volumeId) }
                    .getOrNull()
                    ?.takeIf { it.isSuccessful }
                    ?.body()
            }
        chapterPosition(volume?.chapters, chapterId)?.let { return it }

        val detail =
            info.seriesId?.let { seriesId ->
                runCatchingCancellable { api.getSeriesDetail(seriesId) }
                    .getOrNull()
                    ?.takeIf { it.isSuccessful }
                    ?.body()
            }
        chapterPosition(detail?.chapters, chapterId)?.let { return it }
        val matchingChapter =
            buildList {
                addAll(detail?.chapters.orEmpty())
                addAll(detail?.storylineChapters.orEmpty())
                addAll(detail?.specials.orEmpty())
                detail?.volumes.orEmpty().forEach { addAll(it.chapters.orEmpty()) }
            }.firstOrNull { it.id == chapterId }
        return matchingChapter?.number?.takeIf { it.isNotBlank() }
            ?: matchingChapter?.range?.takeIf { it.isNotBlank() }
    }

    private fun chapterPosition(
        chapters: List<ChapterDto>?,
        chapterId: Int,
    ): String? {
        val index = chapters?.indexOfFirst { it.id == chapterId } ?: -1
        return index.takeIf { it >= 0 }?.let { (it + 1).toString() }
    }
}
