package com.iquintero.kavern.data.mapper

import com.iquintero.kavern.data.api.dto.FilterStatementDto
import com.iquintero.kavern.data.api.dto.FilterV2Dto
import com.iquintero.kavern.domain.model.filter.FilterClause
import com.iquintero.kavern.domain.model.filter.KavitaCombination
import com.iquintero.kavern.domain.model.filter.KavitaComparison
import com.iquintero.kavern.domain.model.filter.KavitaField
import com.iquintero.kavern.domain.model.filter.KavitaSortField
import com.iquintero.kavern.domain.model.filter.SmartFilter

/** A saved filter as the app understands it. A statement about something the app does not know is left out. */
fun FilterV2Dto.toSmartFilter(): SmartFilter =
    SmartFilter(
        clauses = statements.orEmpty().mapNotNull { it.toFilterClause() },
        combination = KavitaCombination.values().firstOrNull { it.id == combination } ?: KavitaCombination.MatchAll,
        sortField = KavitaSortField.values().firstOrNull { it.id == sortOptions.sortField } ?: KavitaSortField.SortName,
        sortDescending = !sortOptions.isAscending,
    )

private fun FilterStatementDto.toFilterClause(): FilterClause? {
    val fieldEnum = KavitaField.values().firstOrNull { it.id == field } ?: return null
    val comparisonEnum = KavitaComparison.values().firstOrNull { it.id == comparison } ?: return null
    val valueStr = value ?: return null
    return FilterClause(fieldEnum, comparisonEnum, valueStr)
}
