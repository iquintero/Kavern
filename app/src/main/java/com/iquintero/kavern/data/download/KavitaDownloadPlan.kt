package com.iquintero.kavern.data.download

import com.iquintero.kavern.data.api.dto.ChapterDto
import com.iquintero.kavern.data.api.dto.SeriesDetailDto
import com.iquintero.kavern.data.api.dto.VolumeDto
import com.iquintero.kavern.data.download.strategies.ChapterImageArchiveDownloadStrategyV2
import com.iquintero.kavern.data.download.strategies.DownloadApiStrategyV2
import com.iquintero.kavern.data.download.strategies.EpubDownloadStrategyV2
import com.iquintero.kavern.data.download.strategies.PdfDownloadStrategyV2
import com.iquintero.kavern.domain.model.DownloadJobType
import com.iquintero.kavern.domain.model.Format

/** What asking to download some chapters of a Kavita series comes to. */
internal sealed interface KavitaDownloadPlan {
    /** Kavern cannot keep this kind of series. */
    data object Unsupported : KavitaDownloadPlan

    /** Nothing to keep: the server does not say how many pages the chapters have. */
    data object NoPages : KavitaDownloadPlan

    data class Requests(
        val requests: List<DownloadRequestV2>,
    ) : KavitaDownloadPlan
}

/**
 * The downloads to queue for chapters of a Kavita series. A book is downloaded page by page, so a chapter without pages has
 * nothing to download; PDFs, images and archives are one file each, whatever the pages.
 */
internal object KavitaDownloads {
    /** Whether Kavern keeps this kind of series for offline reading. */
    fun supports(formatId: Int?): Boolean = Format.fromId(formatId) in SUPPORTED

    /** [chapters] are each with the volume they are kept under. */
    fun plan(
        formatId: Int?,
        seriesId: Int,
        chapters: List<Pair<ChapterDto, Int?>>,
    ): KavitaDownloadPlan {
        if (!supports(formatId)) return KavitaDownloadPlan.Unsupported
        val oneFile = Format.fromId(formatId) != Format.Epub
        val wanted = chapters.distinctBy { it.first.id }.filter { oneFile || (it.first.pages ?: 0) > 0 }
        if (wanted.isEmpty()) return KavitaDownloadPlan.NoPages
        val format = formatKey(formatId)
        return KavitaDownloadPlan.Requests(
            wanted.map { (chapter, volumeId) ->
                DownloadRequestV2(
                    type = DownloadJobType.Chapter,
                    format = format,
                    seriesId = seriesId,
                    volumeId = volumeId,
                    chapterId = chapter.id,
                    pageCount = if (oneFile) 1 else chapter.pages,
                )
            },
        )
    }

    /** The chapters of one volume, kept under it. */
    fun plan(
        formatId: Int?,
        seriesId: Int,
        volume: VolumeDto,
    ): KavitaDownloadPlan = plan(formatId, seriesId, volume.chapters.orEmpty().map { it to volume.id })

    /** Every chapter a series shows: those of its volumes, then loose chapters, specials and the storyline. */
    fun chaptersOf(detail: SeriesDetailDto?): List<Pair<ChapterDto, Int?>> =
        buildList {
            detail?.volumes?.forEach { volume -> volume.chapters?.forEach { add(it to (it.volumeId ?: volume.id)) } }
            detail?.chapters?.forEach { add(it to it.volumeId) }
            detail?.specials?.forEach { add(it to it.volumeId) }
            detail?.storylineChapters?.forEach { add(it to it.volumeId) }
        }

    /** The name the download engine knows a kind of series by. */
    fun formatKey(formatId: Int?): String =
        when (Format.fromId(formatId)) {
            Format.Pdf -> PdfDownloadStrategyV2.FORMAT_PDF
            Format.Epub -> EpubDownloadStrategyV2.FORMAT_EPUB
            Format.Image -> ChapterImageArchiveDownloadStrategyV2.FORMAT_IMAGE
            Format.Archive -> ChapterImageArchiveDownloadStrategyV2.FORMAT_ARCHIVE
            else -> DownloadApiStrategyV2.FORMAT_DOWNLOAD
        }

    private val SUPPORTED = setOf(Format.Pdf, Format.Epub, Format.Image, Format.Archive)
}
