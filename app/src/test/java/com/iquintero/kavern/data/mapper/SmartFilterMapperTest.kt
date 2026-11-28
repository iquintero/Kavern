package com.iquintero.kavern.data.mapper

import com.iquintero.kavern.data.api.dto.FilterStatementDto
import com.iquintero.kavern.data.api.dto.FilterV2Dto
import com.iquintero.kavern.data.api.dto.SortOptionDto
import com.iquintero.kavern.domain.model.filter.FilterClause
import com.iquintero.kavern.domain.model.filter.KavitaCombination
import com.iquintero.kavern.domain.model.filter.KavitaComparison
import com.iquintero.kavern.domain.model.filter.KavitaField
import com.iquintero.kavern.domain.model.filter.KavitaSortField
import org.junit.Assert.assertEquals
import org.junit.Test

class SmartFilterMapperTest {
    private fun filter(
        statements: List<FilterStatementDto>?,
        combination: Int = KavitaCombination.MatchAll.id,
        sort: SortOptionDto = SortOptionDto(KavitaSortField.SortName.id, isAscending = true),
    ) = FilterV2Dto(statements = statements, combination = combination, sortOptions = sort)

    @Test
    fun `statements the app knows become clauses in order`() {
        val smart =
            filter(
                listOf(
                    FilterStatementDto(KavitaComparison.Contains.id, KavitaField.Genres.id, "4"),
                    FilterStatementDto(KavitaComparison.GreaterThanEqual.id, KavitaField.ReleaseYear.id, "2000"),
                ),
            ).toSmartFilter()
        assertEquals(
            listOf(
                FilterClause(KavitaField.Genres, KavitaComparison.Contains, "4"),
                FilterClause(KavitaField.ReleaseYear, KavitaComparison.GreaterThanEqual, "2000"),
            ),
            smart.clauses,
        )
    }

    @Test
    fun `a statement about something unknown, or with no value, is left out`() {
        val smart =
            filter(
                listOf(
                    FilterStatementDto(comparison = KavitaComparison.Contains.id, field = 9999, value = "x"),
                    FilterStatementDto(comparison = 9999, field = KavitaField.Genres.id, value = "x"),
                    FilterStatementDto(comparison = KavitaComparison.Contains.id, field = KavitaField.Genres.id, value = null),
                    FilterStatementDto(comparison = KavitaComparison.Contains.id, field = KavitaField.Tags.id, value = "7"),
                ),
            ).toSmartFilter()
        assertEquals(listOf(FilterClause(KavitaField.Tags, KavitaComparison.Contains, "7")), smart.clauses)
    }

    @Test
    fun `no statements is no clauses`() {
        assertEquals(emptyList<FilterClause>(), filter(null).toSmartFilter().clauses)
    }

    @Test
    fun `the combination and the order are read, and unknown ones fall back to the usual`() {
        val any = filter(emptyList(), combination = KavitaCombination.MatchAny.id, sort = SortOptionDto(KavitaSortField.LastRead.id, isAscending = false)).toSmartFilter()
        assertEquals(KavitaCombination.MatchAny, any.combination)
        assertEquals(KavitaSortField.LastRead, any.sortField)
        assertEquals(true, any.sortDescending)
        val unknown = filter(emptyList(), combination = 99, sort = SortOptionDto(99, isAscending = true)).toSmartFilter()
        assertEquals(KavitaCombination.MatchAll, unknown.combination)
        assertEquals(KavitaSortField.SortName, unknown.sortField)
        assertEquals(false, unknown.sortDescending)
    }
}
