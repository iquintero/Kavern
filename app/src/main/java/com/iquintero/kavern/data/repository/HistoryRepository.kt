package com.iquintero.kavern.data.repository

import com.iquintero.kavern.core.network.KavitaApis
import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.core.util.runCatchingCancellable
import com.iquintero.kavern.data.api.dto.ReadHistoryEventDto
import com.iquintero.kavern.data.api.dto.ReadingHistorySessionDto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.time.ZoneId

/** What a request for reading history came back with. */
sealed interface HistoryPage {
    /** Sessions, newest first; [hasMore] says another page is worth asking for. */
    data class Sessions(
        val sessions: List<ReadingHistorySessionDto>,
        val hasMore: Boolean,
    ) : HistoryPage

    /** What servers before Kavita 0.8.9 keep: one event per chapter read, all in one list. */
    data class Legacy(
        val events: List<ReadHistoryEventDto>,
    ) : HistoryPage

    /** The server could not be asked ([httpStatus] null) or answered with an error. */
    data class Failed(
        val httpStatus: Int?,
        val message: String?,
    ) : HistoryPage
}

/** The reading history of the signed-in Kavita account. */
class HistoryRepository internal constructor(
    private val configFlow: Flow<KavitaConfig>,
    private val apis: KavitaApis,
) {
    /**
     * One page of sessions. Kavita 0.8.9 replaced the history route, so a server that answers 404 is asked for the older
     * one instead, which has no pages.
     */
    suspend fun page(page: Int): HistoryPage {
        val api = apis.createAuthenticated(configFlow.first())
        val libraryIds =
            runCatchingCancellable {
                api
                    .getLibrariesFilter()
                    .body()
                    .orEmpty()
                    .map { it.id }
            }.getOrDefault(emptyList())
        val response =
            runCatchingCancellable {
                api.getReadingHistorySessions(
                    pageNumber = page,
                    pageSize = PAGE_SIZE,
                    timeZoneId = ZoneId.systemDefault().id,
                    libraries = libraryIds,
                )
            }
        val body = response.getOrNull()
        return when {
            body?.isSuccessful == true -> {
                val sessions = body.body().orEmpty()
                HistoryPage.Sessions(sessions, hasMore = sessions.size >= PAGE_SIZE)
            }
            body == null -> HistoryPage.Failed(null, response.exceptionOrNull()?.message)
            body.code() != HTTP_NOT_FOUND -> HistoryPage.Failed(body.code(), null)
            else -> legacy()
        }
    }

    private suspend fun legacy(): HistoryPage {
        val config = configFlow.first()
        val api = apis.createAuthenticated(config)
        val userId =
            if (config.userId > 0) {
                config.userId
            } else {
                runCatchingCancellable { api.getAccount() }.getOrNull()?.body()?.id ?: 0
            }
        val result = runCatchingCancellable { api.getReadingHistory(userId = userId) }
        val response = result.getOrNull()
        return when {
            response?.isSuccessful == true -> HistoryPage.Legacy(response.body().orEmpty())
            response != null -> HistoryPage.Failed(response.code(), null)
            else -> HistoryPage.Failed(null, result.exceptionOrNull()?.message)
        }
    }

    companion object {
        const val PAGE_SIZE = 100
        private const val HTTP_NOT_FOUND = 404
    }
}
