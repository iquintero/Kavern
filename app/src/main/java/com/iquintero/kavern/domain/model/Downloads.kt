package com.iquintero.kavern.domain.model

/** What a downloaded file is: a page of a book, the whole file of a book or a volume, or something a page needs (an image, a style). */
enum class DownloadItemType { Page, File, Asset, Unknown }

enum class DownloadItemStatus { Pending, Running, Completed, Failed, Canceled, Unknown }

/** How much a download job covers. */
enum class DownloadJobType { Series, Volume, Chapter, Unknown }

enum class DownloadJobStatus { Pending, Running, Paused, Completed, Failed, Canceled, Unknown }

/** One file of what has been, or is being, downloaded to the device. */
data class DownloadedItem(
    val id: Long,
    val jobId: Long,
    val type: DownloadItemType,
    val status: DownloadItemStatus,
    val seriesId: Int?,
    val volumeId: Int?,
    val chapterId: Int?,
    val page: Int?,
    /** Where it is on the device. */
    val localPath: String?,
    val bytes: Long?,
    val updatedAt: Long,
    val format: Format?,
)

/** A request to download a series, a volume or a chapter, and how far it has got. */
data class DownloadJob(
    val id: Long,
    val type: DownloadJobType,
    val status: DownloadJobStatus,
    val format: String?,
    val seriesId: Int?,
    val volumeId: Int?,
    val chapterId: Int?,
    val totalItems: Int?,
    val completedItems: Int?,
    val createdAt: Long,
    val error: String?,
)
