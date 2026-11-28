package com.iquintero.kavern.ui.common

import com.iquintero.kavern.core.storage.KavitaConfig

fun seriesCoverUrl(
    config: KavitaConfig,
    seriesId: Int,
): String? {
    if (config.serverUrl.isBlank() || config.apiKey.isBlank()) return null
    val base = if (config.serverUrl.endsWith("/")) config.serverUrl.dropLast(1) else config.serverUrl
    return "$base/api/Image/series-cover?seriesId=$seriesId&apiKey=${config.apiKey}"
}

fun collectionCoverUrl(
    config: KavitaConfig,
    collectionId: Int,
): String? {
    if (config.serverUrl.isBlank() || config.imageApiKey.isBlank()) return null
    val base = if (config.serverUrl.endsWith("/")) config.serverUrl.dropLast(1) else config.serverUrl
    return "$base/api/Image/collection-cover?collectionTagId=$collectionId&apiKey=${config.imageApiKey}"
}

fun readingListCoverUrl(
    config: KavitaConfig,
    readingListId: Int,
): String? {
    if (config.serverUrl.isBlank() || config.imageApiKey.isBlank()) return null
    val base = if (config.serverUrl.endsWith("/")) config.serverUrl.dropLast(1) else config.serverUrl
    return "$base/api/Image/readinglist-cover?readingListId=$readingListId&apiKey=${config.imageApiKey}"
}

fun personCoverUrl(
    config: KavitaConfig,
    personId: Int,
): String? {
    if (config.serverUrl.isBlank() || config.imageApiKey.isBlank()) return null
    val base = if (config.serverUrl.endsWith("/")) config.serverUrl.dropLast(1) else config.serverUrl
    return "$base/api/Image/person-cover?personId=$personId&apiKey=${config.imageApiKey}"
}

fun volumeCoverUrl(
    config: KavitaConfig,
    volumeId: Int,
): String? {
    if (config.serverUrl.isBlank() || config.imageApiKey.isBlank()) return null
    val base = if (config.serverUrl.endsWith("/")) config.serverUrl.dropLast(1) else config.serverUrl
    return "$base/api/Image/volume-cover?volumeId=$volumeId&apiKey=${config.imageApiKey}"
}

fun chapterCoverUrl(
    config: KavitaConfig,
    chapterId: Int,
): String? {
    if (config.serverUrl.isBlank() || config.imageApiKey.isBlank()) return null
    val base = if (config.serverUrl.endsWith("/")) config.serverUrl.dropLast(1) else config.serverUrl
    return "$base/api/Image/chapter-cover?chapterId=$chapterId&apiKey=${config.imageApiKey}"
}
