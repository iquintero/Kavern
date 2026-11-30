package com.iquintero.kavern.ui.seriesdetail

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.core.storage.KavitaProfile
import com.iquintero.kavern.data.api.dto.ChapterDto
import com.iquintero.kavern.data.api.dto.VolumeDto
import com.iquintero.kavern.data.download.DownloadManagerV2
import com.iquintero.kavern.data.download.DownloadRequestV2
import com.iquintero.kavern.data.download.KavitaDownloadPlan
import com.iquintero.kavern.data.download.KavitaDownloads
import com.iquintero.kavern.data.repository.ChangeResult
import com.iquintero.kavern.data.repository.KavernDetailV2
import com.iquintero.kavern.data.repository.VolumeRepository
import com.iquintero.kavern.domain.model.DownloadItemStatus
import com.iquintero.kavern.domain.model.DownloadItemType
import com.iquintero.kavern.domain.model.DownloadJobType
import com.iquintero.kavern.domain.model.DownloadState
import com.iquintero.kavern.domain.model.DownloadedItem
import com.iquintero.kavern.domain.model.Format
import com.iquintero.kavern.domain.repository.DownloadsRepository
import com.iquintero.kavern.ui.common.DownloadStateResolver
import com.iquintero.kavern.ui.common.seriesCoverUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What the tabs of a series use to act on it: the stores they change and the scope their work runs in. */
internal class SeriesTabServices(
    val downloads: DownloadsRepository,
    val downloadManager: DownloadManagerV2,
    val volumes: VolumeRepository,
    val scope: CoroutineScope,
)

/** What the tabs of a series have in common: the series as loaded, and what they need to act on it. */
internal class SeriesTabContext(
    val seriesId: Int,
    val detail: KavernDetailV2?,
    val config: KavitaConfig,
    val offlineMode: Boolean,
    val downloadedItems: List<DownloadedItem>,
    val services: SeriesTabServices,
    val canUseServer: () -> Boolean,
    val onReload: () -> Unit,
    val onOpenReader: (chapterId: Int, page: Int, seriesId: Int, volumeId: Int, formatId: Int?) -> Unit,
)

/** The volumes of a series, as a row of covers. */
@Composable
internal fun SeriesBooksTab(
    env: SeriesTabContext,
    profile: KavitaProfile,
    volumeDownloadStates: SnapshotStateMap<Int, DownloadState>,
    onOpenVolume: (Int) -> Unit,
    onLongPressVolume: (VolumeDto, DownloadState) -> Unit,
) {
    val seriesId = env.seriesId
    val detail = env.detail
    val series = detail?.series
    val config = env.config
    val offlineMode = env.offlineMode
    val downloadedItems = env.downloadedItems
    val downloads = env.services.downloads
    val downloadManagerV2 = env.services.downloadManager
    val scope = env.services.scope
    val onOpenReader = env.onOpenReader
    val context = LocalContext.current
    val volumes = detail?.detail?.volumes.orEmpty()
    LaunchedEffect(volumes, downloadedItems) {
        val format = Format.fromId(detail?.series?.format)
        val items = downloadedItems
        val grouped =
            items
                .filter { it.volumeId != null }
                .groupBy { it.volumeId!! }
        volumes.forEach { volume ->
            val list = grouped[volume.id].orEmpty()
            val state =
                DownloadStateResolver.resolveVolumeState(
                    format = format,
                    volume = volume,
                    items = list,
                )
            volumeDownloadStates[volume.id] = state
        }
    }
    VolumeGridRow(
        volumes = volumes,
        config = config,
        seriesCoverUrl = series?.id?.let { seriesCoverUrl(config, it) },
        downloadStates = volumeDownloadStates,
        onOpenVolume = { volume ->
            VolumeDetailCache.put(
                profile,
                VolumeDetailPayload(
                    seriesId = seriesId,
                    libraryId = detail?.series?.libraryId,
                    volume = volume,
                    formatId = detail?.series?.format,
                ),
            )
            onOpenVolume(volume.id)
        },
        onLongPressVolume = { volume ->
            onLongPressVolume(
                volume,
                DownloadStateResolver.resolveVolumeState(
                    format = Format.fromId(detail?.series?.format),
                    volume = volume,
                    items = downloadedItems.filter { it.volumeId == volume.id },
                ),
            )
        },
    )
}

/** The loose chapters of a series, as a list. */
@Composable
internal fun SeriesChaptersTab(env: SeriesTabContext) {
    val seriesId = env.seriesId
    val detail = env.detail
    val series = detail?.series
    val config = env.config
    val offlineMode = env.offlineMode
    val downloadedItems = env.downloadedItems
    val downloads = env.services.downloads
    val downloadManagerV2 = env.services.downloadManager
    val volumes = env.services.volumes
    val scope = env.services.scope
    val onOpenReader = env.onOpenReader
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val chapters = detail?.detail?.chapters.orEmpty()
    val chapterDownloadStates = remember { mutableStateMapOf<Int, DownloadState>() }
    LaunchedEffect(chapters, downloadedItems) {
        val format = Format.fromId(detail?.series?.format)
        val items = downloadedItems
        val grouped = items.groupBy { it.chapterId }
        chapters.forEach { chapter ->
            val list = grouped[chapter.id].orEmpty()
            val state =
                DownloadStateResolver.resolveChapterState(
                    format = format,
                    chapter = chapter,
                    items = list,
                )
            chapterDownloadStates[chapter.id] = state
        }
    }
    ChapterCompactList(
        chapters = chapters,
        downloadStates = chapterDownloadStates,
        onChapterClick = onChapterClick@{ chapter, _ ->
            val isSingleFile =
                DownloadStateResolver.isSingleFileFormat(
                    Format.fromId(detail?.series?.format),
                )
            val pdfDownloaded =
                if (isSingleFile) {
                    downloadedItems.any { item ->
                        item.chapterId == chapter.id &&
                            item.type ==
                            DownloadItemType.File &&
                            item.status ==
                            DownloadItemStatus.Completed &&
                            isItemPathPresent(item.localPath)
                    }
                } else {
                    false
                }
            val pagesDownloaded =
                downloadedItems.any { item ->
                    item.chapterId == chapter.id &&
                        item.status ==
                        DownloadItemStatus.Completed &&
                        isItemPathPresent(item.localPath)
                }
            if ((offlineMode || !env.canUseServer()) && !(isSingleFile && pdfDownloaded) && !pagesDownloaded) {
                Toast
                    .makeText(
                        context,
                        context.getString(com.iquintero.kavern.R.string.reader_page_not_downloaded),
                        Toast.LENGTH_SHORT,
                    ).show()
                return@onChapterClick
            }
            val page = chapter.pagesRead ?: 0
            onOpenReader(
                chapter.id,
                page,
                seriesId,
                chapter.volumeId ?: 0,
                detail?.series?.format,
            )
        },
        onToggleDownload = onToggleDownload@{ chapter, isDownloaded ->
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            if (offlineMode) {
                Toast
                    .makeText(
                        context,
                        context.getString(com.iquintero.kavern.R.string.general_offline_mode),
                        Toast.LENGTH_SHORT,
                    ).show()
                return@onToggleDownload
            }
            if (!KavitaDownloads.supports(detail?.series?.format)) {
                context.showToast(com.iquintero.kavern.R.string.general_not_implemented)
                return@onToggleDownload
            }
            if (isDownloaded) {
                scope.launch {
                    downloads.forgetChapter(chapter.id)
                    context.showToast(com.iquintero.kavern.R.string.settings_downloads_clear_downloaded_toast)
                }
                return@onToggleDownload
            }
            when (val plan = KavitaDownloads.plan(detail?.series?.format, seriesId, listOf(chapter to chapter.volumeId))) {
                KavitaDownloadPlan.Unsupported -> context.showToast(com.iquintero.kavern.R.string.general_not_implemented)
                KavitaDownloadPlan.NoPages -> context.showToast(com.iquintero.kavern.R.string.series_detail_pages_unavailable)
                is KavitaDownloadPlan.Requests ->
                    scope.launch {
                        plan.requests.forEach { downloadManagerV2.enqueue(it) }
                        context.showToast(com.iquintero.kavern.R.string.download_queued)
                    }
            }
        },
        onUpdateProgress = onUpdateProgress@{ chapter, pageNum ->
            if (offlineMode) {
                Toast
                    .makeText(
                        context,
                        context.getString(com.iquintero.kavern.R.string.general_offline_mode),
                        Toast.LENGTH_SHORT,
                    ).show()
                return@onUpdateProgress
            }
            if (!config.isConfigured) {
                Toast
                    .makeText(
                        context,
                        context.getString(com.iquintero.kavern.R.string.general_no_server_logged_in),
                        Toast.LENGTH_SHORT,
                    ).show()
                return@onUpdateProgress
            }
            val pages = chapter.pages ?: 0
            if (pages <= 0) {
                Toast
                    .makeText(
                        context,
                        context.getString(com.iquintero.kavern.R.string.series_detail_pages_unavailable),
                        Toast.LENGTH_SHORT,
                    ).show()
                return@onUpdateProgress
            }
            val libraryId = detail?.series?.libraryId
            if (libraryId == null || chapter.volumeId == null) {
                Toast
                    .makeText(
                        context,
                        context.getString(com.iquintero.kavern.R.string.general_error),
                        Toast.LENGTH_SHORT,
                    ).show()
                return@onUpdateProgress
            }
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            scope.launch {
                val targetPage = if (pageNum <= 0) 0 else pages
                val resp =
                    volumes.setProgress(
                        com.iquintero.kavern.data.api.dto.ReaderProgressDto(
                            libraryId = libraryId,
                            seriesId = seriesId,
                            volumeId = chapter.volumeId,
                            chapterId = chapter.id,
                            pageNum = targetPage,
                            bookScrollId = null,
                        ),
                    )
                if (resp is ChangeResult.Done) {
                    Toast
                        .makeText(
                            context,
                            context.getString(
                                if (targetPage > 0) {
                                    com.iquintero.kavern.R.string.general_mark_read
                                } else {
                                    com.iquintero.kavern.R.string.general_mark_unread
                                },
                            ),
                            Toast.LENGTH_SHORT,
                        ).show()
                    env.onReload()
                } else {
                    Toast
                        .makeText(
                            context,
                            context.getString(com.iquintero.kavern.R.string.general_error),
                            Toast.LENGTH_SHORT,
                        ).show()
                }
            }
        },
    )
}

/** The specials of a series: a row of covers, or the pages of the one that was opened. */
@Composable
internal fun SeriesSpecialsTab(
    env: SeriesTabContext,
    selectedChapter: ChapterDto?,
    selectedIndex: Int?,
    onSelect: (ChapterDto?, Int?) -> Unit,
    pageTitles: Map<Int, Map<Int, String>>,
) {
    val seriesId = env.seriesId
    val detail = env.detail
    val series = detail?.series
    val config = env.config
    val offlineMode = env.offlineMode
    val downloadedItems = env.downloadedItems
    val downloads = env.services.downloads
    val downloadManagerV2 = env.services.downloadManager
    val volumes = env.services.volumes
    val scope = env.services.scope
    val onOpenReader = env.onOpenReader
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val specials = detail?.detail?.specials.orEmpty()
    val specialDownloadStates = remember { mutableStateMapOf<Int, DownloadState>() }
    var selectedSpecial by remember { mutableStateOf<com.iquintero.kavern.data.api.dto.ChapterDto?>(null) }
    var specialDownloadState by remember { mutableStateOf(DownloadState.None) }
    LaunchedEffect(specials, downloadedItems) {
        val format = Format.fromId(detail?.series?.format)
        val items = downloadedItems
        val grouped = items.groupBy { it.chapterId }
        specials.forEach { chapter ->
            val list = grouped[chapter.id].orEmpty()
            val state =
                DownloadStateResolver.resolveChapterState(
                    format = format,
                    chapter = chapter,
                    items = list,
                )
            specialDownloadStates[chapter.id] = state
        }
    }
    if (selectedChapter != null) {
        val chapter = selectedChapter
        val downloadedPages =
            downloadedItems
                .filter { it.chapterId == chapter?.id }
                .filter { item ->
                    item.status ==
                        DownloadItemStatus.Completed &&
                        isItemPathPresent(item.localPath)
                }.mapNotNull { it.page }
                .toSet()
        ChapterPagesSection(
            chapter = chapter,
            chapterIndex = selectedIndex ?: 0,
            downloadedPages = downloadedPages,
            pageTitles = chapter?.id?.let { pageTitles[it] },
            onTogglePageDownload = { target, page, isDownloaded ->
                if (offlineMode) {
                    Toast
                        .makeText(
                            context,
                            context.getString(com.iquintero.kavern.R.string.general_offline_mode),
                            Toast.LENGTH_SHORT,
                        ).show()
                    return@ChapterPagesSection
                }
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                if (isDownloaded) {
                    scope.launch {
                        downloads.forgetChapterPage(target.id, page)
                    }
                } else {
                    val format = Format.fromId(detail?.series?.format)
                    if (format != Format.Epub) {
                        Toast
                            .makeText(
                                context,
                                context.getString(com.iquintero.kavern.R.string.general_not_implemented),
                                Toast.LENGTH_SHORT,
                            ).show()
                        return@ChapterPagesSection
                    }
                    scope.launch {
                        val request =
                            DownloadRequestV2(
                                type = DownloadJobType.Chapter,
                                format = KavitaDownloads.formatKey(detail?.series?.format),
                                seriesId = seriesId,
                                volumeId = target.volumeId,
                                chapterId = target.id,
                                pageIndex = page,
                            )
                        downloadManagerV2.enqueue(request)
                    }
                }
            },
            onUpdateProgress = { target, pageNum ->
                if (offlineMode) {
                    Toast
                        .makeText(
                            context,
                            context.getString(com.iquintero.kavern.R.string.general_offline_mode),
                            Toast.LENGTH_SHORT,
                        ).show()
                    return@ChapterPagesSection
                }
                if (!config.isConfigured) {
                    Toast
                        .makeText(
                            context,
                            context.getString(com.iquintero.kavern.R.string.general_no_server_logged_in),
                            Toast.LENGTH_SHORT,
                        ).show()
                    return@ChapterPagesSection
                }
                val libraryId = detail?.series?.libraryId
                if (libraryId == null) {
                    Toast
                        .makeText(
                            context,
                            context.getString(com.iquintero.kavern.R.string.general_error),
                            Toast.LENGTH_SHORT,
                        ).show()
                    return@ChapterPagesSection
                }
                val markRead = pageNum > (target.pagesRead ?: 0)
                scope.launch {
                    val resp =
                        volumes.setProgress(
                            com.iquintero.kavern.data.api.dto.ReaderProgressDto(
                                libraryId = libraryId,
                                seriesId = seriesId,
                                volumeId = target.volumeId,
                                chapterId = target.id,
                                pageNum = pageNum,
                                bookScrollId = null,
                            ),
                        )
                    if (resp is ChangeResult.Done) {
                        onSelect(target.copy(pagesRead = pageNum), selectedIndex)
                        Toast
                            .makeText(
                                context,
                                context.getString(
                                    if (markRead) {
                                        com.iquintero.kavern.R.string.general_mark_read
                                    } else {
                                        com.iquintero.kavern.R.string.general_mark_unread
                                    },
                                ),
                                Toast.LENGTH_SHORT,
                            ).show()
                        env.onReload()
                    } else {
                        Toast
                            .makeText(
                                context,
                                context.getString(com.iquintero.kavern.R.string.general_error),
                                Toast.LENGTH_SHORT,
                            ).show()
                    }
                }
            },
            onOpenPage = { target, page ->
                val isSingleFile =
                    DownloadStateResolver.isSingleFileFormat(
                        Format.fromId(detail?.series?.format),
                    )
                val pdfDownloaded =
                    if (isSingleFile) {
                        downloadedItems.any { item ->
                            item.chapterId == target.id &&
                                item.type ==
                                DownloadItemType.File &&
                                item.status ==
                                DownloadItemStatus.Completed &&
                                isItemPathPresent(item.localPath)
                        }
                    } else {
                        false
                    }
                if ((offlineMode || !env.canUseServer()) && !(isSingleFile && pdfDownloaded) && !downloadedPages.contains(page)) {
                    Toast
                        .makeText(
                            context,
                            context.getString(com.iquintero.kavern.R.string.reader_page_not_downloaded),
                            Toast.LENGTH_SHORT,
                        ).show()
                    return@ChapterPagesSection
                }
                onOpenReader(
                    target.id,
                    page,
                    seriesId,
                    target.volumeId ?: 0,
                    detail?.series?.format,
                )
            },
            onBack = {
                onSelect(null, null)
            },
        )
    } else {
        SpecialsGridRow(
            specials = specials,
            config = config,
            seriesCoverUrl = series?.id?.let { seriesCoverUrl(config, it) },
            downloadStates = specialDownloadStates,
            onSelectSpecial = { chapter, index ->
                onSelect(chapter, index)
            },
            onLongPressSpecial = { chapter ->
                scope.launch {
                    val format = Format.fromId(detail?.series?.format)
                    val list =
                        downloadedItems.filter { it.chapterId == chapter.id }
                    specialDownloadState =
                        DownloadStateResolver.resolveChapterState(
                            format = format,
                            chapter = chapter,
                            items = list,
                        )
                    selectedSpecial = chapter
                }
            },
        )
    }
    selectedSpecial?.let { chapter ->
        ChapterDownloadDialog(
            state = specialDownloadState,
            label =
                chapter.titleName?.takeIf { it.isNotBlank() }
                    ?: chapter.title?.takeIf { it.isNotBlank() }
                    ?: chapter.range?.takeIf { it.isNotBlank() }
                    ?: context.getString(
                        com.iquintero.kavern.R.string.series_detail_chapter_fallback,
                        specials.indexOf(chapter).coerceAtLeast(0) + 1,
                    ),
            onDownload = {
                if (offlineMode) {
                    context.showToast(com.iquintero.kavern.R.string.general_offline_mode)
                } else {
                    when (val plan = KavitaDownloads.plan(detail?.series?.format, seriesId, listOf(chapter to chapter.volumeId))) {
                        KavitaDownloadPlan.Unsupported -> context.showToast(com.iquintero.kavern.R.string.general_not_implemented)
                        KavitaDownloadPlan.NoPages -> context.showToast(com.iquintero.kavern.R.string.series_detail_pages_unavailable)
                        is KavitaDownloadPlan.Requests ->
                            scope.launch {
                                plan.requests.forEach { downloadManagerV2.enqueue(it) }
                                context.showToast(com.iquintero.kavern.R.string.download_queued)
                            }
                    }
                }
            },
            onRemove = { scope.launch { downloads.forgetChapter(chapter.id) } },
            onDismiss = { selectedSpecial = null },
        )
    }
}
