package com.iquintero.kavern.ui.seriesdetail

import com.iquintero.kavern.data.repository.KavernDetailV2

data class SeriesDetailUiStateV2(
    val isLoading: Boolean = true,
    val error: String? = null,
    val detail: KavernDetailV2? = null,
    val showLoadedToast: Boolean = false,
    val collections: List<com.iquintero.kavern.domain.model.Collection> = emptyList(),
    val isLoadingCollections: Boolean = false,
    val collectionError: String? = null,
    val collectionsWithSeries: Set<Int> = emptySet(),
)
