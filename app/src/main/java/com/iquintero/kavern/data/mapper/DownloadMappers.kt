package com.iquintero.kavern.data.mapper

import com.iquintero.kavern.data.local.db.entity.DownloadJobV2Entity
import com.iquintero.kavern.data.local.db.entity.DownloadedItemV2Entity
import com.iquintero.kavern.domain.model.DownloadItemStatus
import com.iquintero.kavern.domain.model.DownloadItemType
import com.iquintero.kavern.domain.model.DownloadJob
import com.iquintero.kavern.domain.model.DownloadJobStatus
import com.iquintero.kavern.domain.model.DownloadJobType
import com.iquintero.kavern.domain.model.DownloadedItem

fun DownloadedItemV2Entity.toDomain() =
    DownloadedItem(
        id = id,
        jobId = jobId,
        type = type.toItemType(),
        status = status.toItemStatus(),
        seriesId = seriesId,
        volumeId = volumeId,
        chapterId = chapterId,
        page = page,
        localPath = localPath,
        bytes = bytes,
        updatedAt = updatedAt,
        format = format,
    )

fun DownloadJobV2Entity.toDomain() =
    DownloadJob(
        id = id,
        type = type.toJobType(),
        status = status.toJobStatus(),
        format = format,
        seriesId = seriesId,
        volumeId = volumeId,
        chapterId = chapterId,
        totalItems = totalItems,
        completedItems = completedItems,
        createdAt = createdAt,
        error = error,
    )

private fun String.toItemType() =
    when (this) {
        DownloadedItemV2Entity.TYPE_PAGE -> DownloadItemType.Page
        DownloadedItemV2Entity.TYPE_FILE -> DownloadItemType.File
        DownloadedItemV2Entity.TYPE_ASSET -> DownloadItemType.Asset
        else -> DownloadItemType.Unknown
    }

private fun String.toItemStatus() =
    when (this) {
        DownloadedItemV2Entity.STATUS_PENDING -> DownloadItemStatus.Pending
        DownloadedItemV2Entity.STATUS_RUNNING -> DownloadItemStatus.Running
        DownloadedItemV2Entity.STATUS_COMPLETED -> DownloadItemStatus.Completed
        DownloadedItemV2Entity.STATUS_FAILED -> DownloadItemStatus.Failed
        DownloadedItemV2Entity.STATUS_CANCELED -> DownloadItemStatus.Canceled
        else -> DownloadItemStatus.Unknown
    }

/** The kind of job a stored word stands for. */
fun String.toJobType() =
    when (this) {
        DownloadJobV2Entity.TYPE_SERIES -> DownloadJobType.Series
        DownloadJobV2Entity.TYPE_VOLUME -> DownloadJobType.Volume
        DownloadJobV2Entity.TYPE_CHAPTER -> DownloadJobType.Chapter
        else -> DownloadJobType.Unknown
    }

private fun String.toJobStatus() =
    when (this) {
        DownloadJobV2Entity.STATUS_PENDING -> DownloadJobStatus.Pending
        DownloadJobV2Entity.STATUS_RUNNING -> DownloadJobStatus.Running
        DownloadJobV2Entity.STATUS_PAUSED -> DownloadJobStatus.Paused
        DownloadJobV2Entity.STATUS_COMPLETED -> DownloadJobStatus.Completed
        DownloadJobV2Entity.STATUS_FAILED -> DownloadJobStatus.Failed
        DownloadJobV2Entity.STATUS_CANCELED -> DownloadJobStatus.Canceled
        else -> DownloadJobStatus.Unknown
    }

/** What is stored for a kind of job. */
fun DownloadJobType.toStored(): String =
    when (this) {
        DownloadJobType.Series -> DownloadJobV2Entity.TYPE_SERIES
        DownloadJobType.Volume -> DownloadJobV2Entity.TYPE_VOLUME
        DownloadJobType.Chapter -> DownloadJobV2Entity.TYPE_CHAPTER
        DownloadJobType.Unknown -> error("There is no stored form of an unknown kind of job")
    }

/** What is stored for a status, which is what the queries and the download engine go by. */
fun DownloadJobStatus.toStored(): String =
    when (this) {
        DownloadJobStatus.Pending -> DownloadJobV2Entity.STATUS_PENDING
        DownloadJobStatus.Running -> DownloadJobV2Entity.STATUS_RUNNING
        DownloadJobStatus.Paused -> DownloadJobV2Entity.STATUS_PAUSED
        DownloadJobStatus.Completed -> DownloadJobV2Entity.STATUS_COMPLETED
        DownloadJobStatus.Failed -> DownloadJobV2Entity.STATUS_FAILED
        DownloadJobStatus.Canceled -> DownloadJobV2Entity.STATUS_CANCELED
        DownloadJobStatus.Unknown -> error("There is no stored form of an unknown status")
    }

fun DownloadItemStatus.toStored(): String =
    when (this) {
        DownloadItemStatus.Pending -> DownloadedItemV2Entity.STATUS_PENDING
        DownloadItemStatus.Running -> DownloadedItemV2Entity.STATUS_RUNNING
        DownloadItemStatus.Completed -> DownloadedItemV2Entity.STATUS_COMPLETED
        DownloadItemStatus.Failed -> DownloadedItemV2Entity.STATUS_FAILED
        DownloadItemStatus.Canceled -> DownloadedItemV2Entity.STATUS_CANCELED
        DownloadItemStatus.Unknown -> error("There is no stored form of an unknown status")
    }
