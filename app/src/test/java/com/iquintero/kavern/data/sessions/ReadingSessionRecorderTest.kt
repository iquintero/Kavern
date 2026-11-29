package com.iquintero.kavern.data.sessions

import com.iquintero.kavern.data.reader.FakeReaderDao
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is kept of a reader's evening, as the reader reports it: where the book was opened, then each move. */
class ReadingSessionRecorderTest {
    private val dao = FakeReaderDao()
    private val recorder = ReadingSessionRecorder(dao)

    private fun at(
        ms: Long,
        thousandths: Int,
    ) = ReadingPoint(bookId = 7, seriesId = 7, page = thousandths, pages = 1000, atMs = ms)

    @Test
    fun `a session starts where the book was opened, not where the first report finds the reader`() =
        runBlocking {
            recorder.begin(at(0, 300))
            recorder.record(at(60_000, 340))
            val session = dao.sessions.single()
            assertEquals(300, session.startPage)
            assertEquals(340, session.endPage)
            assertEquals(0L, session.startMs)
            assertEquals(60_000L, session.endMs)
        }

    @Test
    fun `opening a book and leaving it is not worth keeping`() =
        runBlocking {
            recorder.begin(at(0, 300))
            assertFalse(dao.sessions.single().worthKeeping)
        }

    @Test
    fun `going back a chapter and returning to where the book was opened has read nothing`() =
        runBlocking {
            recorder.begin(at(0, 300))
            recorder.record(at(20_000, 290))
            recorder.record(at(40_000, 300))
            val session = dao.sessions.single()
            assertEquals(session.startPage, session.endPage)
        }

    @Test
    fun `a book opened soon after it was read goes on with that session`() =
        runBlocking {
            recorder.begin(at(0, 300))
            recorder.record(at(60_000, 340))
            recorder.begin(at(120_000, 340))
            assertEquals(1, dao.sessions.size)
            recorder.record(at(180_000, 380))
            assertEquals(300, dao.sessions.single().startPage)
            assertEquals(380, dao.sessions.single().endPage)
        }

    @Test
    fun `a book opened after a long time starts a session of its own`() =
        runBlocking {
            recorder.begin(at(0, 300))
            recorder.record(at(60_000, 340))
            recorder.begin(at(60_000 + SESSION_GAP_MS + 1, 340))
            assertEquals(2, dao.sessions.size)
            assertTrue(dao.sessions.last().startMs > dao.sessions.first().endMs)
        }
}
