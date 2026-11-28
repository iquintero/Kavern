package com.iquintero.kavern.data.mapper

import com.iquintero.kavern.data.local.db.entity.DownloadJobV2Entity
import com.iquintero.kavern.data.local.db.entity.DownloadedItemV2Entity
import com.iquintero.kavern.domain.model.DownloadItemStatus
import com.iquintero.kavern.domain.model.DownloadItemType
import com.iquintero.kavern.domain.model.DownloadJobStatus
import com.iquintero.kavern.domain.model.DownloadJobType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DownloadMappersTest {
    private fun item(
        type: String,
        status: String,
    ) = DownloadedItemV2Entity(1, 2, type, 3, 4, 5, 6, "u", "path", 7, "c", status, 8, 9, null, null)

    private fun job(
        type: String,
        status: String,
    ) = DownloadJobV2Entity(1, type, "epub", "epub", 2, 3, 4, status, 10, 5, 0, 0, 6, 7, "oops")

    @Test
    fun `every stored kind and status of an item has a name in the app`() {
        mapOf(
            DownloadedItemV2Entity.TYPE_PAGE to DownloadItemType.Page,
            DownloadedItemV2Entity.TYPE_FILE to DownloadItemType.File,
            DownloadedItemV2Entity.TYPE_ASSET to DownloadItemType.Asset,
            "something else" to DownloadItemType.Unknown,
        ).forEach { (stored, type) -> assertEquals(type, item(stored, DownloadedItemV2Entity.STATUS_PENDING).toDomain().type) }
        mapOf(
            DownloadedItemV2Entity.STATUS_PENDING to DownloadItemStatus.Pending,
            DownloadedItemV2Entity.STATUS_RUNNING to DownloadItemStatus.Running,
            DownloadedItemV2Entity.STATUS_COMPLETED to DownloadItemStatus.Completed,
            DownloadedItemV2Entity.STATUS_FAILED to DownloadItemStatus.Failed,
            DownloadedItemV2Entity.STATUS_CANCELED to DownloadItemStatus.Canceled,
            "something else" to DownloadItemStatus.Unknown,
        ).forEach { (stored, status) -> assertEquals(status, item(DownloadedItemV2Entity.TYPE_PAGE, stored).toDomain().status) }
    }

    @Test
    fun `every stored kind and status of a job has a name in the app`() {
        mapOf(
            DownloadJobV2Entity.TYPE_SERIES to DownloadJobType.Series,
            DownloadJobV2Entity.TYPE_VOLUME to DownloadJobType.Volume,
            DownloadJobV2Entity.TYPE_CHAPTER to DownloadJobType.Chapter,
            "something else" to DownloadJobType.Unknown,
        ).forEach { (stored, type) -> assertEquals(type, job(stored, DownloadJobV2Entity.STATUS_PENDING).toDomain().type) }
        mapOf(
            DownloadJobV2Entity.STATUS_PENDING to DownloadJobStatus.Pending,
            DownloadJobV2Entity.STATUS_RUNNING to DownloadJobStatus.Running,
            DownloadJobV2Entity.STATUS_PAUSED to DownloadJobStatus.Paused,
            DownloadJobV2Entity.STATUS_COMPLETED to DownloadJobStatus.Completed,
            DownloadJobV2Entity.STATUS_FAILED to DownloadJobStatus.Failed,
            DownloadJobV2Entity.STATUS_CANCELED to DownloadJobStatus.Canceled,
            "something else" to DownloadJobStatus.Unknown,
        ).forEach { (stored, status) -> assertEquals(status, job(DownloadJobV2Entity.TYPE_CHAPTER, stored).toDomain().status) }
    }

    @Test
    fun `a status goes back to the word the database knows it by`() {
        DownloadJobStatus.entries.filter { it != DownloadJobStatus.Unknown }.forEach { status ->
            assertEquals(status, job(DownloadJobV2Entity.TYPE_CHAPTER, status.toStored()).toDomain().status)
        }
        DownloadItemStatus.entries.filter { it != DownloadItemStatus.Unknown }.forEach { status ->
            assertEquals(status, item(DownloadedItemV2Entity.TYPE_PAGE, status.toStored()).toDomain().status)
        }
    }

    @Test
    fun `there is no stored word for a status that is not known`() {
        assertThrows(IllegalStateException::class.java) { DownloadJobStatus.Unknown.toStored() }
        assertThrows(IllegalStateException::class.java) { DownloadItemStatus.Unknown.toStored() }
    }

    @Test
    fun `what the screens show is carried over`() {
        val item = item(DownloadedItemV2Entity.TYPE_FILE, DownloadedItemV2Entity.STATUS_COMPLETED).toDomain()
        assertEquals(listOf(3, 4, 5, 6), listOf(item.seriesId, item.volumeId, item.chapterId, item.page))
        assertEquals("path", item.localPath)
        assertEquals(7L, item.bytes)
        assertEquals(9L, item.updatedAt)
        val job = job(DownloadJobV2Entity.TYPE_CHAPTER, DownloadJobV2Entity.STATUS_FAILED).toDomain()
        assertEquals(10, job.totalItems)
        assertEquals(5, job.completedItems)
        assertEquals(6L, job.createdAt)
        assertEquals("oops", job.error)
    }
}
