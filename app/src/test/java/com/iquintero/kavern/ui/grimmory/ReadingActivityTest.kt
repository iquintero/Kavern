package com.iquintero.kavern.ui.grimmory

import com.iquintero.kavern.core.network.grimmory.GrimmorySession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class ReadingActivityTest {
    private val today = LocalDate.of(2026, 11, 28)

    private fun on(
        day: LocalDate,
        seconds: Int = 600,
        book: Int = 1,
        from: Double? = 10.0,
        to: Double? = 12.0,
    ) = GrimmorySession(
        id = (day.toEpochDay() * 10 + book).toInt(),
        bookId = book,
        title = "Book $book",
        start = day.atTime(20, 0).toInstant(ZoneOffset.UTC),
        end = day.atTime(20, 0).plusSeconds(seconds.toLong()).toInstant(ZoneOffset.UTC),
        durationSeconds = seconds,
        startPercent = from,
        endPercent = to,
    )

    private fun activity(vararg days: LocalDate) = ReadingActivity(days.map { on(it) }, ZoneOffset.UTC, today)

    @Test
    fun `a streak running up to today counts today`() {
        val a = activity(today, today.minusDays(1), today.minusDays(2), today.minusDays(5))
        assertEquals(3, a.currentStreak)
    }

    @Test
    fun `a streak is still alive when today is not read yet`() {
        assertEquals(2, activity(today.minusDays(1), today.minusDays(2)).currentStreak)
    }

    @Test
    fun `a streak ends after a missed day`() {
        assertEquals(0, activity(today.minusDays(2), today.minusDays(3)).currentStreak)
    }

    @Test
    fun `the longest streak is found anywhere in the year`() {
        val a = activity(today, today.minusDays(10), today.minusDays(11), today.minusDays(12), today.minusDays(13), today.minusDays(30))
        assertEquals(4, a.longestStreak)
        assertEquals(6, a.daysRead)
    }

    @Test
    fun `sessions of one day are added up and books counted once`() {
        val a = ReadingActivity(listOf(on(today, 600, book = 1), on(today, 1200, book = 1), on(today, 60, book = 2)), ZoneOffset.UTC, today)
        val day = a.days.getValue(today)
        assertEquals(1860, day.seconds)
        assertEquals(3, day.sessions)
        assertEquals(2, day.books)
        assertEquals(2, a.totals(today.minusDays(1)..today).books)
    }

    @Test
    fun `days are shaded by how long was read`() {
        assertEquals(0, ReadingActivity.levelOf(0, read = false))
        assertEquals(1, ReadingActivity.levelOf(5 * 60, read = true))
        assertEquals(2, ReadingActivity.levelOf(20 * 60, read = true))
        assertEquals(3, ReadingActivity.levelOf(45 * 60, read = true))
        assertEquals(4, ReadingActivity.levelOf(2 * 3600, read = true))
    }

    @Test
    fun `pace needs a few minutes and some progress`() {
        assertEquals(12, on(today, 600, from = 10.0, to = 12.0).percentPerHour())
        assertNull(on(today, 120, from = 10.0, to = 12.0).percentPerHour())
        assertNull(on(today, 1200, from = 10.0, to = 10.0).percentPerHour())
    }

    @Test
    fun `reaching the end of the book is finishing it`() {
        assertTrue(on(today, from = 90.0, to = 100.0).finishedBook)
        assertFalse(on(today, from = 100.0, to = 100.0).finishedBook)
        assertFalse(on(today, from = 10.0, to = 20.0).finishedBook)
    }

    @Test
    fun `pages are worked out from the share of the book`() {
        val s = on(today, 1200, from = 20.0, to = 25.0).copy(pageCount = 400)
        assertEquals(80, s.startPage)
        assertEquals(100, s.endPage)
        assertEquals(20, s.pagesRead)
        assertEquals(60, s.pagesPerHour())
    }

    @Test
    fun `without a page count there are no pages`() {
        val s = on(today, 1200, from = 20.0, to = 25.0)
        assertNull(s.pagesRead)
        assertNull(s.startPage)
        assertNull(s.pagesPerHour())
    }

    @Test
    fun `totals cover only the days asked for`() {
        val a = ReadingActivity(listOf(on(today, 600), on(today.minusDays(40), 1200, book = 2), on(today.minusDays(41), 1800, book = 2)), ZoneOffset.UTC, today)
        val recent = a.totals(today.minusDays(30)..today)
        assertEquals(PeriodTotals(seconds = 600, daysRead = 1, sessions = 1, books = 1), recent)
        val older = a.totals(today.minusDays(50)..today.minusDays(35))
        assertEquals(3000, older.seconds)
        assertEquals(1500, older.secondsPerReadDay)
        assertEquals(0, a.totals(today.minusDays(20)..today.minusDays(10)).secondsPerReadDay)
    }

    @Test
    fun `sessions in a range come latest day first`() {
        val a = activity(today.minusDays(3), today, today.minusDays(1))
        assertEquals(listOf(today, today.minusDays(1), today.minusDays(3)), a.sessionsIn(today.minusDays(5)..today).keys.toList())
        assertEquals(listOf(today.minusDays(3)), a.sessionsIn(today.minusDays(5)..today.minusDays(2)).keys.toList())
        assertEquals(a.firstDay, today.minusDays(3))
    }

    @Test
    fun `a day is one entry per book with the sessions added up`() {
        val morning = on(today, 600, book = 1, from = 10.0, to = 15.0).copy(pageCount = 400)
        val evening =
            on(
                today,
                1200,
                book = 1,
                from = 15.0,
                to = 25.0,
            ).copy(pageCount = 400, start = today.atTime(22, 0).toInstant(ZoneOffset.UTC), end = today.atTime(22, 20).toInstant(ZoneOffset.UTC))
        val other = on(today, 300, book = 2, from = 0.0, to = 1.0).copy(start = today.atTime(23, 0).toInstant(ZoneOffset.UTC), end = today.atTime(23, 5).toInstant(ZoneOffset.UTC))
        val entries = listOf(evening, other, morning).byBook()
        // The book read last comes first.
        assertEquals(listOf(2, 1), entries.map { it.bookId })
        val one = entries.last()
        assertEquals(listOf(morning, evening), one.sessions)
        assertEquals(1800, one.seconds)
        assertEquals(15, one.percentRead)
        assertEquals(60, one.pagesRead)
        assertEquals(10.0, one.startPercent!!, 0.0)
        assertEquals(25.0, one.endPercent!!, 0.0)
        assertEquals(120, one.pagesPerHour())
    }

    @Test
    fun `a day with no whole page moved has no pages`() {
        val entry = listOf(on(today, 900, from = 10.0, to = 10.0).copy(pageCount = 400)).byBook().single()
        assertNull(entry.pagesRead)
        assertNull(entry.percentPerHour())
    }
}
