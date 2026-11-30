package com.iquintero.kavern.ui.seriesdetail

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Downloading
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.iquintero.kavern.core.storage.AppPreferences
import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.core.util.formatBytes
import com.iquintero.kavern.data.cache.CacheManager
import com.iquintero.kavern.data.download.DownloadPaths
import com.iquintero.kavern.data.download.DownloadRequestV2
import com.iquintero.kavern.data.download.KavitaDownloadPlan
import com.iquintero.kavern.data.download.KavitaDownloads
import com.iquintero.kavern.data.mapper.flattenToc
import com.iquintero.kavern.data.repository.ChangeResult
import com.iquintero.kavern.domain.model.DownloadItemStatus
import com.iquintero.kavern.domain.model.DownloadItemType
import com.iquintero.kavern.domain.model.DownloadJobType
import com.iquintero.kavern.domain.model.DownloadState
import com.iquintero.kavern.domain.model.Format
import com.iquintero.kavern.ui.browse.utils.PublicationState
import com.iquintero.kavern.ui.common.DownloadStateResolver
import com.iquintero.kavern.ui.common.LoadingIndicator
import com.iquintero.kavern.ui.common.LocalSession
import com.iquintero.kavern.ui.common.PagedBox
import com.iquintero.kavern.ui.common.chapterCoverUrl
import com.iquintero.kavern.ui.common.collectionCoverUrl
import com.iquintero.kavern.ui.common.seriesCoverUrl
import com.iquintero.kavern.ui.common.volumeCoverUrl
import com.iquintero.kavern.ui.reader.model.ReaderReturn
import com.iquintero.kavern.ui.seriesdetail.utils.cleanHtml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@Composable
internal fun RelatedCollectionsSection(
    related: com.iquintero.kavern.data.api.dto.RelatedSeriesDto?,
    collections: List<com.iquintero.kavern.data.api.dto.AppUserCollectionDto>,
    config: KavitaConfig,
    onOpenSeries: (Int) -> Unit,
    onOpenCollection: ((Int, String) -> Unit)? = null,
) {
    val relatedGroups = relatedSeriesGroups(related)
    if (relatedGroups.isNotEmpty()) {
        Text(
            text = stringResource(id = com.iquintero.kavern.R.string.general_related),
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            relatedGroups.forEach { group ->
                group.items.forEach { item ->
                    val coverUrl = seriesCoverUrl(config, item.id)
                    Column(
                        modifier =
                            Modifier
                                .width(140.dp)
                                .clickable { onOpenSeries(item.id) },
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CoverImage(
                            coverUrl = coverUrl,
                            context = LocalContext.current,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(2f / 3f),
                        )
                        Text(
                            text =
                                item.name?.ifBlank { null }
                                    ?: stringResource(id = com.iquintero.kavern.R.string.series_detail_series_fallback, item.id),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(id = group.titleRes),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }

    if (collections.isNotEmpty()) {
        Text(
            text = stringResource(id = com.iquintero.kavern.R.string.general_collections),
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            collections.forEach { collection ->
                val coverUrl = collectionCoverUrl(config, collection.id)
                Column(
                    modifier =
                        Modifier
                            .width(140.dp)
                            .clickable { onOpenCollection?.invoke(collection.id, collection.title ?: "") },
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CoverImage(
                        coverUrl = coverUrl,
                        context = LocalContext.current,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(2f / 3f),
                    )
                    Text(
                        text =
                            collection.title?.ifBlank { null }
                                ?: stringResource(
                                    id = com.iquintero.kavern.R.string.series_detail_collection_fallback,
                                    collection.id,
                                ),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun VolumeGridRow(
    volumes: List<com.iquintero.kavern.data.api.dto.VolumeDto>,
    config: KavitaConfig,
    seriesCoverUrl: String?,
    downloadStates: Map<Int, DownloadState>,
    onOpenVolume: (com.iquintero.kavern.data.api.dto.VolumeDto) -> Unit,
    onLongPressVolume: (com.iquintero.kavern.data.api.dto.VolumeDto) -> Unit,
) {
    if (volumes.isEmpty()) return
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        volumes.forEachIndexed { index, volume ->
            val coverUrl = volumeCoverUrl(config, volume.id) ?: seriesCoverUrl
            val title =
                volume.name?.takeIf { it.isNotBlank() }
                    ?: stringResource(id = com.iquintero.kavern.R.string.series_detail_volume_fallback, index + 1)
            Column(
                modifier =
                    Modifier
                        .width(140.dp)
                        .combinedClickable(
                            onClick = { onOpenVolume(volume) },
                            onLongClick = { onLongPressVolume(volume) },
                        ),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box {
                    CoverImage(
                        coverUrl = coverUrl,
                        context = LocalContext.current,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(2f / 3f),
                    )
                    val downloadState = downloadStates[volume.id]
                    if (downloadState == DownloadState.Complete || downloadState == DownloadState.Partial) {
                        Box(
                            modifier =
                                Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(end = 6.dp, bottom = 10.dp)
                                    .background(
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f),
                                        shape = MaterialTheme.shapes.small,
                                    ).padding(4.dp),
                        ) {
                            Icon(
                                imageVector =
                                    if (downloadState == DownloadState.Complete) {
                                        Icons.Filled.DownloadDone
                                    } else {
                                        Icons.Filled.Downloading
                                    },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    if ((volume.pagesRead ?: 0) == 0) {
                        Canvas(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(2f / 3f),
                        ) {
                            val sizePx = 26.dp.toPx()
                            val path =
                                Path().apply {
                                    moveTo(size.width - sizePx, 0f)
                                    lineTo(size.width, 0f)
                                    lineTo(size.width, sizePx)
                                    close()
                                }
                            drawPath(
                                path = path,
                                color = Color(0xFFE91E63),
                            )
                        }
                    }
                    val pagesRead = volume.pagesRead ?: 0
                    val pagesTotal = volume.pages ?: 0
                    if (pagesTotal > 0 && pagesRead in 1 until pagesTotal) {
                        val progress =
                            (pagesRead.toFloat() / pagesTotal.toFloat()).coerceIn(0f, 1f)
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .align(Alignment.BottomStart)
                                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)),
                        )
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth(progress)
                                    .height(6.dp)
                                    .align(Alignment.BottomStart)
                                    .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text =
                        stringResource(
                            id = com.iquintero.kavern.R.string.series_detail_vol_short,
                            (index + 1).toString(),
                        ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun SpecialsGridRow(
    specials: List<com.iquintero.kavern.data.api.dto.ChapterDto>,
    config: KavitaConfig,
    seriesCoverUrl: String?,
    downloadStates: Map<Int, DownloadState>,
    onSelectSpecial: (com.iquintero.kavern.data.api.dto.ChapterDto, Int) -> Unit,
    onLongPressSpecial: (com.iquintero.kavern.data.api.dto.ChapterDto) -> Unit,
) {
    if (specials.isEmpty()) return
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        specials.forEachIndexed { index, chapter ->
            val coverUrl = chapterCoverUrl(config, chapter.id) ?: seriesCoverUrl
            val title =
                chapter.titleName?.takeIf { it.isNotBlank() }
                    ?: chapter.title?.takeIf { it.isNotBlank() }
                    ?: chapter.range?.takeIf { it.isNotBlank() }
                    ?: stringResource(id = com.iquintero.kavern.R.string.series_detail_chapter_fallback, index + 1)
            Column(
                modifier =
                    Modifier
                        .width(140.dp)
                        .combinedClickable(
                            onClick = { onSelectSpecial(chapter, index) },
                            onLongClick = { onLongPressSpecial(chapter) },
                        ),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box {
                    CoverImage(
                        coverUrl = coverUrl,
                        context = LocalContext.current,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(2f / 3f),
                    )
                    val downloadState = downloadStates[chapter.id]
                    if (downloadState == DownloadState.Complete || downloadState == DownloadState.Partial) {
                        Box(
                            modifier =
                                Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(end = 6.dp, bottom = 10.dp)
                                    .background(
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f),
                                        shape = MaterialTheme.shapes.small,
                                    ).padding(4.dp),
                        ) {
                            Icon(
                                imageVector =
                                    if (downloadState == DownloadState.Complete) {
                                        Icons.Filled.DownloadDone
                                    } else {
                                        Icons.Filled.Downloading
                                    },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    val pagesRead = chapter.pagesRead ?: 0
                    if (pagesRead == 0) {
                        Canvas(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(2f / 3f),
                        ) {
                            val sizePx = 26.dp.toPx()
                            val path =
                                Path().apply {
                                    moveTo(size.width - sizePx, 0f)
                                    lineTo(size.width, 0f)
                                    lineTo(size.width, sizePx)
                                    close()
                                }
                            drawPath(
                                path = path,
                                color = Color(0xFFE91E63),
                            )
                        }
                    }
                    val pagesTotal = chapter.pages ?: 0
                    if (pagesTotal > 0 && pagesRead in 1 until pagesTotal) {
                        val progress =
                            (pagesRead.toFloat() / pagesTotal.toFloat()).coerceIn(0f, 1f)
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .align(Alignment.BottomStart)
                                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)),
                        )
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth(progress)
                                    .height(6.dp)
                                    .align(Alignment.BottomStart)
                                    .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text =
                        stringResource(
                            id = com.iquintero.kavern.R.string.series_detail_chapter_fallback,
                            index + 1,
                        ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

internal fun relatedSeriesCount(related: com.iquintero.kavern.data.api.dto.RelatedSeriesDto): Int = relatedSeriesGroups(related).sumOf { it.items.size }

private data class RelatedGroupUi(
    val titleRes: Int,
    val items: List<com.iquintero.kavern.data.api.dto.SeriesDto>,
)

private fun relatedSeriesGroups(related: com.iquintero.kavern.data.api.dto.RelatedSeriesDto?): List<RelatedGroupUi> {
    if (related == null) return emptyList()
    val groups =
        listOf(
            RelatedGroupUi(com.iquintero.kavern.R.string.series_detail_related_sequels, related.sequels.orEmpty()),
            RelatedGroupUi(com.iquintero.kavern.R.string.series_detail_related_prequels, related.prequels.orEmpty()),
            RelatedGroupUi(com.iquintero.kavern.R.string.series_detail_related_spin_offs, related.spinOffs.orEmpty()),
            RelatedGroupUi(com.iquintero.kavern.R.string.series_detail_related_adaptations, related.adaptations.orEmpty()),
            RelatedGroupUi(com.iquintero.kavern.R.string.series_detail_related_side_stories, related.sideStories.orEmpty()),
            RelatedGroupUi(com.iquintero.kavern.R.string.series_detail_related_characters, related.characters.orEmpty()),
            RelatedGroupUi(com.iquintero.kavern.R.string.series_detail_related_contains, related.contains.orEmpty()),
            RelatedGroupUi(com.iquintero.kavern.R.string.series_detail_related_others, related.others.orEmpty()),
            RelatedGroupUi(com.iquintero.kavern.R.string.series_detail_related_alternative_settings, related.alternativeSettings.orEmpty()),
            RelatedGroupUi(com.iquintero.kavern.R.string.series_detail_related_alternative_versions, related.alternativeVersions.orEmpty()),
            RelatedGroupUi(com.iquintero.kavern.R.string.series_detail_related_doujinshis, related.doujinshis.orEmpty()),
            RelatedGroupUi(com.iquintero.kavern.R.string.series_detail_related_parent, related.parent.orEmpty()),
            RelatedGroupUi(com.iquintero.kavern.R.string.series_detail_related_editions, related.editions.orEmpty()),
            RelatedGroupUi(com.iquintero.kavern.R.string.series_detail_related_annuals, related.annuals.orEmpty()),
        )
    return groups.filter { it.items.isNotEmpty() }
}
