package com.iquintero.kavern.data.repository

import com.iquintero.kavern.core.logging.LoggingManager
import com.iquintero.kavern.core.network.KavitaApis
import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.data.api.dto.AnnotationDto
import com.iquintero.kavern.data.api.dto.AppUserCollectionDto
import com.iquintero.kavern.data.api.dto.BookmarkDto
import com.iquintero.kavern.data.api.dto.ChapterDto
import com.iquintero.kavern.data.api.dto.CollectionTagBulkAddDto
import com.iquintero.kavern.data.api.dto.HourEstimateRangeDto
import com.iquintero.kavern.data.api.dto.MarkSeriesDto
import com.iquintero.kavern.data.api.dto.RatingDto
import com.iquintero.kavern.data.api.dto.ReaderProgressDto
import com.iquintero.kavern.data.api.dto.ReadingListDto
import com.iquintero.kavern.data.api.dto.RelatedSeriesDto
import com.iquintero.kavern.data.api.dto.SeriesDetailDto
import com.iquintero.kavern.data.api.dto.SeriesDetailPlusDto
import com.iquintero.kavern.data.api.dto.SeriesDto
import com.iquintero.kavern.data.api.dto.SeriesMetadataDto
import com.iquintero.kavern.data.api.dto.UpdateSeriesForTagDto
import com.iquintero.kavern.data.api.dto.WantToReadDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.supervisorScope
import retrofit2.Response

data class KavernDetailV2(
    val series: SeriesDto?,
    val metadata: SeriesMetadataDto?,
    val wantToRead: Boolean?,
    val readingLists: List<ReadingListDto>?,
    val collections: List<AppUserCollectionDto>?,
    val bookmarks: List<BookmarkDto>?,
    val annotations: List<AnnotationDto>?,
    val timeLeft: HourEstimateRangeDto?,
    val hasProgress: Boolean?,
    val continuePoint: ChapterDto?,
    val seriesDetailPlus: SeriesDetailPlusDto?,
    val related: RelatedSeriesDto?,
    val detail: SeriesDetailDto?,
    val rating: RatingDto?,
    val readerProgress: ReaderProgressDto?,
)

/** Everything the series page shows, and what could not be loaded of it (each as "part: HTTP status"). */
data class SeriesDetailLoad(
    val detail: KavernDetailV2,
    val errors: List<String>,
)

/** What a change to the server's data came to. */
sealed interface ChangeResult {
    data object Done : ChangeResult

    /** The server answered, but not with success. */
    data class Rejected(
        val code: Int,
        val message: String,
    ) : ChangeResult
}

/** What the series page reads and changes on a Kavita server: the series itself, its collections, want-to-read and read state. */
class SeriesDetailRepository internal constructor(
    private val configFlow: Flow<KavitaConfig>,
    private val apis: KavitaApis,
) {
    private suspend fun api() = apis.createAuthenticated(configFlow.first())

    /** All the parts of the page, asked for at once. A part that fails is left out and named in [SeriesDetailLoad.errors]. */
    suspend fun load(seriesId: Int): SeriesDetailLoad {
        val api = api()
        val errors = mutableListOf<String>()

        // A failing request must not cancel its parent and reach the uncaught handler (the app crashed when the
        // server was unreachable); with a supervisor scope the failure surfaces at await() and is caught by the caller.
        val detail =
            supervisorScope {
                val seriesDeferred = async { api.getSeriesById(seriesId) }
                val metadataDeferred = async { api.getSeriesMetadata(seriesId) }
                val wantDeferred = async { api.hasWantToRead(seriesId) }
                val readingListsDeferred = async { api.getReadingListsForSeries(seriesId) }
                val collectionsDeferred = async { api.getCollectionsForSeriesOwned(seriesId, ownedOnly = false) }
                val bookmarksDeferred = async { api.getSeriesBookmarks(seriesId) }
                val annotationsDeferred = async { api.getAnnotationsForSeries(seriesId) }
                val timeLeftDeferred = async { api.getSeriesTimeLeft(seriesId) }
                val hasProgressDeferred = async { api.getHasProgress(seriesId) }
                val continuePointDeferred = async { api.getContinuePoint(seriesId) }
                val seriesDetailDeferred = async { api.getSeriesDetail(seriesId) }
                val relatedDeferred = async { api.getAllRelated(seriesId) }
                val ratingDeferred = async { api.getOverallSeriesRating(seriesId) }
                val librariesDeferred = async { api.getLibrariesFilter() }

                val series = seriesDeferred.await().extract("series", errors)
                val metadata = metadataDeferred.await().extract("metadata", errors)
                val wantToRead = wantDeferred.await().extract("wantToRead", errors)
                val readingLists = readingListsDeferred.await().extractList("readingLists", errors)
                val collections = collectionsDeferred.await().extractList("collections", errors)
                val bookmarks = bookmarksDeferred.await().extractList("bookmarks", errors)
                val annotations = annotationsDeferred.await().extractList("annotations", errors)
                val timeLeft = timeLeftDeferred.await().extract("timeLeft", errors)
                val hasProgress = hasProgressDeferred.await().extract("hasProgress", errors)
                val continuePoint = continuePointDeferred.await().extract("continuePoint", errors)
                val readerProgress = continuePoint?.let { api.getReaderProgress(it.id).extract("readerProgress", errors) }
                val seriesDetail = seriesDetailDeferred.await().extract("seriesDetail", errors)
                val related = relatedDeferred.await().extract("related", errors)
                val rating = ratingDeferred.await().extract("rating", errors)

                val libraries = librariesDeferred.await().extractList("libraries", errors)
                val libraryType = series?.libraryId?.let { id -> libraries?.firstOrNull { it.id == id }?.type }
                val seriesDetailPlus =
                    libraryType?.let {
                        // Kavita+ extras only: a response this app cannot read must not take the page down.
                        try {
                            api.getSeriesDetailPlus(seriesId, it).extract("seriesDetailPlus", errors)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            LoggingManager.w("SeriesDetailV2", "Skipping series-detail-plus for series=$seriesId", e)
                            null
                        }
                    }

                KavernDetailV2(
                    series = series,
                    metadata = metadata,
                    wantToRead = wantToRead,
                    readingLists = readingLists,
                    collections = collections,
                    bookmarks = bookmarks,
                    annotations = annotations,
                    timeLeft = timeLeft,
                    hasProgress = hasProgress,
                    continuePoint = continuePoint,
                    seriesDetailPlus = seriesDetailPlus,
                    related = related,
                    detail = seriesDetail,
                    rating = rating,
                    readerProgress = readerProgress,
                )
            }
        return SeriesDetailLoad(detail, errors)
    }

    /** The ids of the collections that hold the series, or null when the server would not say. */
    suspend fun collectionIdsOf(seriesId: Int): Set<Int>? {
        val response = api().getCollectionsForSeries(seriesId)
        return if (response.isSuccessful) {
            response
                .body()
                .orEmpty()
                .map { it.id }
                .toSet()
        } else {
            null
        }
    }

    suspend fun addToCollection(
        seriesId: Int,
        collectionId: Int,
        title: String,
    ): ChangeResult = api().addSeriesToCollection(CollectionTagBulkAddDto(collectionTagId = collectionId, collectionTagTitle = title, seriesIds = listOf(seriesId))).result()

    /** A new collection with the series in it. */
    suspend fun createCollection(
        seriesId: Int,
        title: String,
    ): ChangeResult = addToCollection(seriesId, collectionId = 0, title = title)

    suspend fun removeFromCollection(
        seriesId: Int,
        collectionId: Int,
        title: String,
    ): ChangeResult =
        api()
            .updateSeriesForCollection(
                UpdateSeriesForTagDto(
                    tag = AppUserCollectionDto(id = collectionId, title = title, promoted = false, coverImageLocked = false),
                    seriesIdsToRemove = listOf(seriesId),
                ),
            ).result()

    suspend fun setWantToRead(
        seriesId: Int,
        want: Boolean,
    ): ChangeResult {
        val api = api()
        val body = WantToReadDto(listOf(seriesId))
        return (if (want) api.addWantToRead(body) else api.removeWantToRead(body)).result()
    }

    suspend fun markSeriesRead(
        seriesId: Int,
        read: Boolean,
    ): ChangeResult {
        val api = api()
        val body = MarkSeriesDto(seriesId)
        return (if (read) api.markSeriesRead(body) else api.markSeriesUnread(body)).result()
    }

    private fun <T> Response<T>.result(): ChangeResult = if (isSuccessful) ChangeResult.Done else ChangeResult.Rejected(code(), message())

    private fun <T> Response<T>.extract(
        label: String,
        errors: MutableList<String>,
    ): T? {
        if (!isSuccessful) {
            errors.add("$label: HTTP ${code()} ${message()}")
            return null
        }
        return body()
    }

    private fun <T> Response<List<T>>.extractList(
        label: String,
        errors: MutableList<String>,
    ): List<T>? {
        if (!isSuccessful) {
            errors.add("$label: HTTP ${code()} ${message()}")
            return null
        }
        return body() ?: emptyList()
    }
}
