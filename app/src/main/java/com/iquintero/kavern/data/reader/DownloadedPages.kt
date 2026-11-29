package com.iquintero.kavern.data.reader

import com.iquintero.kavern.data.download.DownloadStorageManager
import com.iquintero.kavern.data.local.db.entity.DownloadedItemV2Entity
import com.iquintero.kavern.domain.model.ReaderPageResult
import java.io.IOException

/** The page a downloaded item holds, with the files it refers to, or null when the item is not there or its file is gone. */
internal suspend fun DownloadStorageManager.downloadedPage(item: DownloadedItemV2Entity?): ReaderPageResult? {
    val downloaded = item ?: return null
    val path = downloaded.localPath ?: return null
    val html = readText(path) ?: return null
    val assets =
        try {
            epubAssetPaths(downloaded, path)
        } catch (_: IOException) {
            emptySet()
        } catch (_: SecurityException) {
            emptySet()
        }
    return ReaderPageResult(html, true, assets)
}
