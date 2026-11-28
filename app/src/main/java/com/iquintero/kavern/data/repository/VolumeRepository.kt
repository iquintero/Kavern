package com.iquintero.kavern.data.repository

import com.iquintero.kavern.core.network.KavitaApis
import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.data.api.dto.BookChapterItemDto
import com.iquintero.kavern.data.api.dto.MarkVolumeReadDto
import com.iquintero.kavern.data.api.dto.ReaderProgressDto
import com.iquintero.kavern.data.api.dto.VolumeDto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import retrofit2.Response

/** What the volume and chapter pages read and change on a Kavita server. */
class VolumeRepository internal constructor(
    private val configFlow: Flow<KavitaConfig>,
    private val apis: KavitaApis,
) {
    private suspend fun api() = apis.createAuthenticated(configFlow.first())

    /** The volume as the server has it now, or null when the server would not give it. */
    suspend fun volume(volumeId: Int): VolumeDto? = api().getVolumeById(volumeId).takeIf { it.isSuccessful }?.body()

    /** The table of contents of a book chapter, or null when the server would not give it. */
    suspend fun bookContents(chapterId: Int): List<BookChapterItemDto>? {
        val response = api().getBookChapters(chapterId)
        return if (response.isSuccessful) response.body().orEmpty() else null
    }

    /** Records how far a chapter has been read. */
    suspend fun setProgress(progress: ReaderProgressDto): ChangeResult = api().setReaderProgress(progress).result()

    suspend fun markVolumeRead(
        seriesId: Int,
        volumeId: Int,
        read: Boolean,
    ): ChangeResult {
        val api = api()
        val body = MarkVolumeReadDto(seriesId = seriesId, volumeId = volumeId)
        return (if (read) api.markVolumeRead(body) else api.markVolumeUnread(body)).result()
    }

    private fun <T> Response<T>.result(): ChangeResult = if (isSuccessful) ChangeResult.Done else ChangeResult.Rejected(code(), message())
}
