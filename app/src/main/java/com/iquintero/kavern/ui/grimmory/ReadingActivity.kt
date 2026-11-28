package com.iquintero.kavern.ui.grimmory

import com.iquintero.kavern.core.network.grimmory.GrimmorySession
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What was read on one day. */
internal data class ReadingDay(
    val date: LocalDate,
    val seconds: Int,
    val sessions: Int,
    val books: Int,
)

/** What was read within a stretch of days. */
internal data class PeriodTotals(
    val seconds: Int,
    val daysRead: Int,
    val sessions: Int,
    val books: Int,
) {
    /** The time on a day that was read, on average. */
    val secondsPerReadDay: Int get() = if (daysRead == 0) 0 else seconds / daysRead
}

/**
 * The sessions seen as days read, for the activity grid and the totals above the list.
 * A day counts as read when it has at least one session.
 */
internal class ReadingActivity(
    sessions: List<GrimmorySession>,
    zone: ZoneId,
    private val today: LocalDate,
) {
    private val byDay: Map<LocalDate, List<GrimmorySession>> = sessions.groupBy { it.start.atZone(zone).toLocalDate() }

    val days: Map<LocalDate, ReadingDay> =
        byDay
            .mapValues { (date, ofDay) ->
                ReadingDay(date, ofDay.sumOf { it.durationSeconds }, ofDay.size, ofDay.map { it.bookId }.toSet().size)
            }

    val daysRead: Int = days.size

    /** The first day anything was read, if any. */
    val firstDay: LocalDate? = days.keys.minOrNull()

    /** The sessions that began within [range], by day, the latest day first. */
    fun sessionsIn(range: ClosedRange<LocalDate>): Map<LocalDate, List<GrimmorySession>> = byDay.filterKeys { it in range }.toSortedMap(compareByDescending { it })

    fun totals(range: ClosedRange<LocalDate>): PeriodTotals {
        val inRange = sessionsIn(range)
        val ofDays = inRange.keys.mapNotNull { days[it] }
        return PeriodTotals(
            seconds = ofDays.sumOf { it.seconds },
            daysRead = ofDays.size,
            sessions = ofDays.sumOf { it.sessions },
            books =
                inRange.values
                    .flatten()
                    .map { it.bookId }
                    .toSet()
                    .size,
        )
    }

    /** Days in a row up to today; a day not yet read today does not end the streak, it is still open. */
    val currentStreak: Int
        get() {
            var day = if (today in days) today else today.minusDays(1)
            var count = 0
            while (day in days) {
                count++
                day = day.minusDays(1)
            }
            return count
        }

    val longestStreak: Int
        get() {
            var best = 0
            var run = 0
            var previous: LocalDate? = null
            for (day in days.keys.sorted()) {
                run = if (previous != null && previous.plusDays(1) == day) run + 1 else 1
                best = maxOf(best, run)
                previous = day
            }
            return best
        }

    /** How dark a day is drawn: 0 for nothing read, up to 4 for an hour or more. */
    fun level(date: LocalDate): Int = levelOf(days[date]?.seconds ?: 0, read = date in days)

    companion object {
        private const val MINUTE = 60
        private const val LIGHT_MINUTES = 10
        private const val MEDIUM_MINUTES = 30
        private const val HEAVY_MINUTES = 60

        internal fun levelOf(
            seconds: Int,
            read: Boolean,
        ): Int =
            when {
                !read -> 0
                seconds < LIGHT_MINUTES * MINUTE -> 1
                seconds < MEDIUM_MINUTES * MINUTE -> 2
                seconds < HEAVY_MINUTES * MINUTE -> 3
                else -> 4
            }
    }
}

/** How fast a session went, as a share of the book per hour, when it moved the place and ran long enough to mean something. */
internal fun GrimmorySession.percentPerHour(): Int? {
    if (percentRead <= 0 || durationSeconds < MIN_PACE_SECONDS) return null
    return Math.round(percentRead * SECONDS_PER_HOUR.toDouble() / durationSeconds).toInt()
}

/** The same pace in pages, when the book's page count is known. */
internal fun GrimmorySession.pagesPerHour(): Int? {
    val pages = pagesRead?.takeIf { it > 0 } ?: return null
    if (durationSeconds < MIN_PACE_SECONDS) return null
    return Math.round(pages * SECONDS_PER_HOUR.toDouble() / durationSeconds).toInt()
}

/** Whether the session reached the end of the book. */
internal val GrimmorySession.finishedBook: Boolean
    get() = (endPercent ?: 0.0) >= FINISHED_PERCENT && (startPercent ?: 0.0) < FINISHED_PERCENT

private const val MIN_PACE_SECONDS = 300
private const val SECONDS_PER_HOUR = 3600
private const val FINISHED_PERCENT = 99.5

/** What was read of one book on one day, however many times the book was opened. */
internal data class BookDay(
    val bookId: Int,
    val title: String,
    /** Oldest first. */
    val sessions: List<GrimmorySession>,
) {
    val key: String get() = "$bookId-${sessions.first().id}"
    val seconds: Int get() = sessions.sumOf { it.durationSeconds }
    val percentRead: Int get() = sessions.sumOf { it.percentRead }
    val pageCount: Int? get() = sessions.firstNotNullOfOrNull { it.pageCount }

    /** The pages read, as an estimate; null when the book has no page count or nothing moved a whole page. */
    val pagesRead: Int? get() = sessions.mapNotNull { it.pagesRead }.sum().takeIf { it > 0 }

    /** Where in the book the day began and ended. */
    val startPercent: Double? get() = sessions.mapNotNull { it.startPercent }.minOrNull()
    val endPercent: Double? get() = sessions.mapNotNull { it.endPercent }.maxOrNull()
    val finishedBook: Boolean get() = sessions.any { it.finishedBook }
    val first: Instant get() = sessions.first().start
    val last: Instant get() = sessions.maxOf { it.end ?: it.start }

    /** The pace over the whole day, in pages when they are known and in percent otherwise. */
    fun pagesPerHour(): Int? = pagesRead?.let { perHour(it) }

    fun percentPerHour(): Int? = percentRead.takeIf { it > 0 }?.let { perHour(it) }

    private fun perHour(amount: Int): Int? = if (seconds < MIN_PACE_SECONDS) null else Math.round(amount * SECONDS_PER_HOUR.toDouble() / seconds).toInt()
}

/** The sessions of one day as one entry per book, the one read last first. */
internal fun List<GrimmorySession>.byBook(): List<BookDay> =
    groupBy { it.bookId }
        .map { (bookId, ofBook) -> BookDay(bookId, ofBook.first().title, ofBook.sortedBy { it.start }) }
        .sortedByDescending { it.last }
