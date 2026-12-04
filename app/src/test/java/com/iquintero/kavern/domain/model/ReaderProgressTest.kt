package com.iquintero.kavern.domain.model

import com.iquintero.kavern.data.mapper.toDto
import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderProgressTest {
    @Test
    fun `a position loses how far down its element the reader was, and nothing else`() {
        assertEquals("idx:12", "idx:12~0.4231".withoutOffsetWithinElement())
        assertEquals("id(\"note~0.5\")", "id(\"note~0.5\")~0.9900".withoutOffsetWithinElement())
        assertEquals("id(\"a~b\")", "id(\"a~b\")".withoutOffsetWithinElement())
        assertEquals("idx:12", "idx:12".withoutOffsetWithinElement())
    }

    @Test
    fun `a Kavita server is sent the position without it`() {
        assertEquals("idx:7", ReaderProgress(chapterId = 1, page = 2, bookScrollId = "idx:7~0.5000").toDto().bookScrollId)
        assertEquals(null, ReaderProgress(chapterId = 1, page = 2).toDto().bookScrollId)
    }
}
