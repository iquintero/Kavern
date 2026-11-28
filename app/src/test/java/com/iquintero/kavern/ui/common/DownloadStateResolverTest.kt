package com.iquintero.kavern.ui.common

import com.iquintero.kavern.data.api.dto.ChapterDto
import com.iquintero.kavern.data.api.dto.SeriesDetailDto
import com.iquintero.kavern.data.api.dto.VolumeDto
import com.iquintero.kavern.domain.model.DownloadItemStatus
import com.iquintero.kavern.domain.model.DownloadItemType
import com.iquintero.kavern.domain.model.DownloadState
import com.iquintero.kavern.domain.model.DownloadedItem
import com.iquintero.kavern.domain.model.Format
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** How much of a series, a volume or a chapter is on the device, from the files that are actually there. */
class DownloadStateResolverTest {
    private val made = mutableListOf<File>()

    @After
    fun cleanUp() = made.forEach { it.delete() }

    private fun present(): String = File.createTempFile("page", ".html").also { made += it }.absolutePath

    private fun item(
        type: DownloadItemType,
        path: String?,
    ) = DownloadedItem(
        id = 1,
        jobId = 1,
        type = type,
        status = DownloadItemStatus.Completed,
        seriesId = 1,
        volumeId = 1,
        chapterId = 1,
        page = null,
        localPath = path,
        bytes = 1,
        updatedAt = 1,
        format = null,
    )

    private fun pages(
        count: Int,
        path: () -> String? = ::present,
    ) = List(count) { item(DownloadItemType.Page, path()) }

    private fun chapter(
        pages: Int,
        id: Int = 1,
    ) = ChapterDto(id = id, pages = pages)

    @Test
    fun `a book is complete when every page is on the device`() {
        assertEquals(DownloadState.Complete, DownloadStateResolver.resolveChapterState(Format.Epub, chapter(10), pages(10)))
    }

    @Test
    fun `a book with some pages is partial and with none is not downloaded`() {
        assertEquals(DownloadState.Partial, DownloadStateResolver.resolveChapterState(Format.Epub, chapter(10), pages(4)))
        assertEquals(DownloadState.None, DownloadStateResolver.resolveChapterState(Format.Epub, chapter(10), emptyList()))
    }

    @Test
    fun `a page whose file is gone does not count`() {
        val gone = pages(10) { File("/does/not/exist/${System.nanoTime()}").path }
        assertEquals(DownloadState.None, DownloadStateResolver.resolveChapterState(Format.Epub, chapter(10), gone))
        val half = pages(5) + pages(5) { null }
        assertEquals(DownloadState.Partial, DownloadStateResolver.resolveChapterState(Format.Epub, chapter(10), half))
    }

    @Test
    fun `a file in a folder the user chose counts without being looked for`() {
        val items = pages(3) { "content://tree/${System.nanoTime()}" }
        assertEquals(DownloadState.Complete, DownloadStateResolver.resolveChapterState(Format.Epub, chapter(3), items))
    }

    @Test
    fun `a pdf or a comic is one file, so one file is all of it`() {
        listOf(Format.Pdf, Format.Image, Format.Archive).forEach { format ->
            assertEquals(format.name, DownloadState.Complete, DownloadStateResolver.resolveChapterState(format, chapter(200), listOf(item(DownloadItemType.File, present()))))
            assertEquals(format.name, DownloadState.None, DownloadStateResolver.resolveChapterState(format, chapter(200), emptyList()))
        }
    }

    @Test
    fun `pages that are not there do not make a pdf partial`() {
        assertEquals(DownloadState.None, DownloadStateResolver.resolveChapterState(Format.Pdf, chapter(200), pages(5)))
    }

    @Test
    fun `a book with no page count cannot be complete, only partial or not downloaded`() {
        assertEquals(DownloadState.Partial, DownloadStateResolver.resolveChapterState(Format.Epub, chapter(0), pages(3)))
        assertEquals(DownloadState.None, DownloadStateResolver.resolveChapterState(Format.Epub, chapter(0), emptyList()))
    }

    private fun volume(
        pages: Int?,
        chapters: List<ChapterDto>,
    ) = VolumeDto(id = 1, name = "1", pages = pages, chapters = chapters)

    @Test
    fun `a volume counts the pages of the volume, or else of its chapters`() {
        assertEquals(DownloadState.Complete, DownloadStateResolver.resolveVolumeState(Format.Epub, volume(8, emptyList()), pages(8)))
        assertEquals(DownloadState.Complete, DownloadStateResolver.resolveVolumeState(Format.Epub, volume(null, listOf(chapter(3), chapter(5, id = 2))), pages(8)))
        assertEquals(DownloadState.Partial, DownloadStateResolver.resolveVolumeState(Format.Epub, volume(null, listOf(chapter(3), chapter(5, id = 2))), pages(7)))
    }

    @Test
    fun `a single file volume expects a file for each chapter`() {
        val two = volume(null, listOf(chapter(1), chapter(1, id = 2)))
        val file = { item(DownloadItemType.File, present()) }
        assertEquals(DownloadState.Partial, DownloadStateResolver.resolveVolumeState(Format.Pdf, two, listOf(file())))
        assertEquals(DownloadState.Complete, DownloadStateResolver.resolveVolumeState(Format.Pdf, two, listOf(file(), file())))
    }

    @Test
    fun `a series uses the page count it was told, or else adds up its chapters`() {
        val detail =
            SeriesDetailDto(
                volumes = listOf(volume(null, listOf(chapter(4), chapter(6, id = 2)))),
                unreadCount = null,
                totalCount = null,
                chapters = null,
                specials = null,
                storylineChapters = null,
            )
        assertEquals(DownloadState.Complete, DownloadStateResolver.resolveSeriesState(Format.Epub, pagesHint = 10, detail = null, items = pages(10)))
        assertEquals(DownloadState.Complete, DownloadStateResolver.resolveSeriesState(Format.Epub, pagesHint = null, detail = detail, items = pages(10)))
        assertEquals(DownloadState.Partial, DownloadStateResolver.resolveSeriesState(Format.Epub, pagesHint = null, detail = detail, items = pages(9)))
    }

    @Test
    fun `a chapter that appears twice in a series is counted once`() {
        val shared = chapter(5)
        val detail =
            SeriesDetailDto(
                volumes = listOf(volume(null, listOf(shared))),
                unreadCount = null,
                totalCount = null,
                chapters = listOf(shared),
                specials = null,
                storylineChapters = null,
            )
        assertEquals(DownloadState.Complete, DownloadStateResolver.resolveSeriesState(Format.Epub, pagesHint = null, detail = detail, items = pages(5)))
    }

    @Test
    fun `how complete is decided`() {
        assertEquals(DownloadState.Complete, DownloadStateResolver.resolveCompletion(expected = 3, completed = 3))
        assertEquals(DownloadState.Complete, DownloadStateResolver.resolveCompletion(expected = 3, completed = 5))
        assertEquals(DownloadState.Partial, DownloadStateResolver.resolveCompletion(expected = 3, completed = 1))
        assertEquals(DownloadState.Partial, DownloadStateResolver.resolveCompletion(expected = 0, completed = 1))
        assertEquals(DownloadState.None, DownloadStateResolver.resolveCompletion(expected = 3, completed = 0))
    }
}
