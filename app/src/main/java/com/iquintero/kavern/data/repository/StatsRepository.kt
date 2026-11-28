package com.iquintero.kavern.data.repository

import com.iquintero.kavern.core.network.KavitaApis
import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.data.api.dto.DateTimePagesReadOnADayCountDto
import com.iquintero.kavern.data.api.dto.Int32StatCountDto
import com.iquintero.kavern.data.api.dto.UserReadStatisticsDto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/** What Kavita keeps of the reading of one account. A part the server did not give is empty. */
data class ReadingStats(
    val user: UserReadStatisticsDto?,
    val pagesByDay: List<DateTimePagesReadOnADayCountDto>,
    val pagesPerYear: List<Int32StatCountDto>,
    val wordsPerYear: List<Int32StatCountDto>,
)

/** The reading statistics of the signed-in Kavita account. */
class StatsRepository internal constructor(
    private val configFlow: Flow<KavitaConfig>,
    private val apis: KavitaApis,
) {
    /** All of it, for the last [days] days where it is by day. Fails when the server cannot be asked. */
    suspend fun load(days: Int = DAYS): ReadingStats {
        val config = configFlow.first()
        val api = apis.createAuthenticated(config)
        val userId = if (config.userId > 0) config.userId else api.getAccount().body()?.id ?: 0
        return ReadingStats(
            user = api.getUserReadStats(userId = userId).body(),
            pagesByDay = api.getReadingCountByDay(userId = userId, days = days).body().orEmpty(),
            pagesPerYear = api.getPagesPerYear(userId = userId).body().orEmpty(),
            wordsPerYear = api.getWordsPerYear(userId = userId).body().orEmpty(),
        )
    }

    private companion object {
        const val DAYS = 30
    }
}
