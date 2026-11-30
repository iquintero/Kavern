package com.iquintero.kavern.data.download

import com.iquintero.kavern.data.api.dto.ChapterDto
import com.iquintero.kavern.data.api.dto.SeriesDetailDto
import com.iquintero.kavern.data.api.dto.VolumeDto
import com.iquintero.kavern.data.download.strategies.EpubDownloadStrategyV2
import com.iquintero.kavern.data.download.strategies.PdfDownloadStrategyV2
import com.iquintero.kavern.domain.model.DownloadJobType
import com.iquintero.kavern.domain.model.Format
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KavitaDownloadPlanTest {
    private val epub = Format.Epub.id
    private val pdf = Format.Pdf.id

    private fun requests(plan: KavitaDownloadPlan) = (plan as KavitaDownloadPlan.Requests).requests

    @Test
    fun `a book is downloaded by its pages and a chapter without pages is left out`() {
        val plan = KavitaDownloads.plan(epub, 5, listOf(ChapterDto(id = 1, pages = 12) to 10, ChapterDto(id = 2, pages = 0) to 10, ChapterDto(id = 3) to 10))

        assertEquals(
            listOf(DownloadRequestV2(DownloadJobType.Chapter, EpubDownloadStrategyV2.FORMAT_EPUB, seriesId = 5, volumeId = 10, chapterId = 1, pageCount = 12)),
            requests(plan),
        )
    }

    @Test
    fun `a book whose chapters have no pages has nothing to download`() {
        assertEquals(KavitaDownloadPlan.NoPages, KavitaDownloads.plan(epub, 5, listOf(ChapterDto(id = 1, pages = 0) to 10)))
        assertEquals(KavitaDownloadPlan.NoPages, KavitaDownloads.plan(epub, 5, emptyList()))
    }

    @Test
    fun `a pdf is one file per chapter whatever its pages`() {
        val plan = KavitaDownloads.plan(pdf, 5, listOf(ChapterDto(id = 1, pages = 300) to 10, ChapterDto(id = 2) to null))

        assertEquals(listOf(1, 1), requests(plan).map { it.pageCount })
        assertTrue(requests(plan).all { it.format == PdfDownloadStrategyV2.FORMAT_PDF })
        assertEquals(listOf<Int?>(10, null), requests(plan).map { it.volumeId })
    }

    @Test
    fun `a kind of series that is not kept is not planned`() {
        assertEquals(KavitaDownloadPlan.Unsupported, KavitaDownloads.plan(Format.Unknown.id, 5, listOf(ChapterDto(id = 1, pages = 3) to 1)))
        assertEquals(KavitaDownloadPlan.Unsupported, KavitaDownloads.plan(null, 5, listOf(ChapterDto(id = 1, pages = 3) to 1)))
        assertFalse(KavitaDownloads.supports(Format.Unknown.id))
        assertTrue(KavitaDownloads.supports(Format.Archive.id))
    }

    @Test
    fun `a chapter listed twice is downloaded once`() {
        val chapter = ChapterDto(id = 1, pages = 4)

        assertEquals(1, requests(KavitaDownloads.plan(epub, 5, listOf(chapter to 1, chapter to 2))).size)
    }

    @Test
    fun `a volume keeps its chapters under it`() {
        val volume = VolumeDto(id = 7, name = "1", chapters = listOf(ChapterDto(id = 1, pages = 2, volumeId = 99), ChapterDto(id = 2, pages = 3)))

        assertEquals(listOf<Int?>(7, 7), requests(KavitaDownloads.plan(epub, 5, volume)).map { it.volumeId })
    }

    @Test
    fun `a series gathers volumes, loose chapters, specials and the storyline`() {
        val detail =
            SeriesDetailDto(
                volumes = listOf(VolumeDto(id = 10, name = "1", chapters = listOf(ChapterDto(id = 1), ChapterDto(id = 2, volumeId = 11)))),
                unreadCount = null,
                totalCount = null,
                chapters = listOf(ChapterDto(id = 3, volumeId = 12)),
                specials = listOf(ChapterDto(id = 4, volumeId = 13)),
                storylineChapters = listOf(ChapterDto(id = 5)),
            )

        val chapters = KavitaDownloads.chaptersOf(detail)

        assertEquals(listOf(1, 2, 3, 4, 5), chapters.map { it.first.id })
        assertEquals(listOf<Int?>(10, 11, 12, 13, null), chapters.map { it.second })
        assertTrue(KavitaDownloads.chaptersOf(null).isEmpty())
    }
}
