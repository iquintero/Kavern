package com.iquintero.kavern.domain.usecase

import com.iquintero.kavern.domain.model.Format
import com.iquintero.kavern.domain.model.filter.FilterClause
import com.iquintero.kavern.domain.model.filter.KavitaCombination
import com.iquintero.kavern.domain.model.filter.KavitaComparison
import com.iquintero.kavern.domain.model.filter.KavitaField
import com.iquintero.kavern.domain.model.filter.KavitaSortField
import com.iquintero.kavern.domain.model.filter.SmartFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowseFilterBuilderTest {
    private fun formatIds(filter: AppliedFilter): Set<String> =
        buildQueries(filter, search = "", page = 1, pageSize = 25)
            .map { query -> query.clauses.single { it.field == KavitaField.Formats }.value }
            .toSet()

    @Test
    fun browseCoversBooksPdfsAndComics() {
        val expected = setOf(Format.Epub, Format.Pdf, Format.Archive, Format.Image).map { it.id.toString() }.toSet()
        assertEquals(expected, formatIds(AppliedFilter()))
    }

    @Test
    fun comicsAreIncludedUnderEveryKindOfFilter() {
        val comicFormats = setOf(Format.Archive.id.toString(), Format.Image.id.toString())
        assertTrue(formatIds(AppliedFilter(libraries = mapOf(2 to com.iquintero.kavern.domain.model.filter.TriState.Include))).containsAll(comicFormats))
        assertTrue(formatIds(AppliedFilter(special = SpecialFilter.WantToRead)).containsAll(comicFormats))
    }

    @Test
    fun oneQueryPerFormat() {
        assertEquals(BROWSE_FORMATS.size, buildQueries(AppliedFilter(), "", 1, 25).size)
    }

    @Test
    fun `a saved filter asks its own questions in its own order, once for each format`() {
        val smart =
            SmartFilter(
                clauses = listOf(FilterClause(KavitaField.Genres, KavitaComparison.Contains, "4")),
                combination = KavitaCombination.MatchAny,
                sortField = KavitaSortField.LastRead,
                sortDescending = true,
            )
        val queries = buildQueries(AppliedFilter(smartFilterId = 3, decodedSmartFilter = smart), search = "red", page = 2, pageSize = 10)
        assertEquals(BROWSE_FORMATS.size, queries.size)
        queries.forEach { query ->
            assertEquals(KavitaCombination.MatchAny, query.combination)
            assertEquals(KavitaSortField.LastRead, query.sortField)
            assertTrue(query.sortDescending)
            assertEquals(2, query.page)
            assertTrue(FilterClause(KavitaField.Genres, KavitaComparison.Contains, "4") in query.clauses)
            assertTrue("the search goes with it", FilterClause(KavitaField.SeriesName, KavitaComparison.BeginsWith, "red") in query.clauses)
        }
    }

    @Test
    fun `a saved filter that has not been decoded yet is not used`() {
        val queries = buildQueries(AppliedFilter(smartFilterId = 3, decodedSmartFilter = null), search = "", page = 1, pageSize = 25)
        assertTrue(queries.all { q -> q.clauses.none { it.field == KavitaField.Genres } })
    }
}
