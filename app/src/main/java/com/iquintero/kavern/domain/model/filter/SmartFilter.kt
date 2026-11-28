package com.iquintero.kavern.domain.model.filter

/** A filter the user saved on the server ("smart filter"), as the questions it stands for. */
data class SmartFilter(
    val clauses: List<FilterClause>,
    val combination: KavitaCombination,
    val sortField: KavitaSortField,
    val sortDescending: Boolean,
)
