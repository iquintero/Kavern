package com.iquintero.kavern.data.download.strategies

import android.content.Context
import android.net.Uri
import com.iquintero.kavern.core.logging.LoggingManager
import com.iquintero.kavern.core.network.NetworkLoggingInterceptor
import com.iquintero.kavern.core.network.ServerConnectivity
import com.iquintero.kavern.core.network.guardApiKey
import com.iquintero.kavern.core.storage.AppPreferences
import com.iquintero.kavern.core.storage.GrimmoryConfig
import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.core.storage.ServerConfig
import com.iquintero.kavern.data.api.KavitaApis
import com.iquintero.kavern.data.download.DownloadPaths
import com.iquintero.kavern.data.download.DownloadRequestV2
import com.iquintero.kavern.data.download.DownloadStorageManager
import com.iquintero.kavern.data.download.DownloadStrategyV2
import com.iquintero.kavern.data.grimmory.GrimmoryServers
import com.iquintero.kavern.data.grimmory.forServer
import com.iquintero.kavern.data.local.db.dao.DownloadV2Dao
import com.iquintero.kavern.data.local.db.entity.DownloadJobV2Entity
import com.iquintero.kavern.data.local.db.entity.DownloadedItemV2Entity
import com.iquintero.kavern.domain.model.Format
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import retrofit2.HttpException
import java.io.IOException
import java.security.MessageDigest
import java.util.regex.Pattern

/**
 * EPUB download strategy that fetches HTML pages and rewrites assets to local storage.
 *
 * Pages are stored as HTML files and referenced assets are downloaded into a shared assets folder.
 */
internal class EpubDownloadStrategyV2(
    private val appContext: Context,
    private val downloadDao: DownloadV2Dao,
    private val appPreferences: AppPreferences,
    private val apis: KavitaApis,
    private val connectivity: ServerConnectivity,
    private val grimmory: GrimmoryServers,
) : DownloadStrategyV2 {
    override val key: String = FORMAT_EPUB

    private val httpClient =
        OkHttpClient
            .Builder()
            .guardApiKey()
            .addInterceptor(NetworkLoggingInterceptor)
            .build()
    private val storageManager = DownloadStorageManager(appContext, appPreferences)

    /** Where the assets (style sheets, fonts, images) already kept are, by address, so that a book's pages share them. */
    private val keptAssets = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * Create a job with missing pages only and return its id, or -1 if nothing to download.
     */
    override suspend fun enqueue(request: DownloadRequestV2): Long {
        val seriesId = request.seriesId ?: return -1L
        val volumeId = request.volumeId
        val chapterId = request.chapterId ?: return -1L
        val pageCount = request.pageCount
        val pageIndex = request.pageIndex
        val now = System.currentTimeMillis()
        val existing = downloadDao.getItemsForChapter(chapterId)
        val completedPages =
            buildSet {
                existing
                    .filter { it.status == DownloadedItemV2Entity.STATUS_COMPLETED && it.page != null }
                    .forEach { item ->
                        if (storageManager.exists(item.localPath)) {
                            item.page?.let { add(it) }
                        }
                    }
            }
        if (pageIndex == null && pageCount == null) return -1L
        if (pageIndex != null) {
            downloadDao.deleteItemsForChapterPageNotStatus(chapterId, pageIndex)
        } else {
            downloadDao.deleteItemsForChapterNotStatus(chapterId)
        }
        val missingPages =
            if (pageIndex != null) {
                listOf(pageIndex).filter { page -> page !in completedPages }
            } else {
                val count = pageCount ?: return -1L
                (0 until count).filter { page -> page !in completedPages }
            }
        if (missingPages.isEmpty()) {
            if (LoggingManager.isDebugEnabled()) {
                LoggingManager.d(
                    "EpubDownloadV2",
                    "Skip enqueue chapter=$chapterId page=$pageIndex (already downloaded)",
                )
            }
            return -1L
        }
        val job =
            DownloadJobV2Entity(
                type = request.storedType,
                format = request.format,
                strategy = key,
                seriesId = seriesId,
                volumeId = volumeId,
                chapterId = chapterId,
                status = DownloadJobV2Entity.STATUS_PENDING,
                totalItems = missingPages.size,
                completedItems = 0,
                retryCount = 0,
                priority = request.priority,
                createdAt = now,
                updatedAt = now,
                error = null,
            )
        val items =
            missingPages.map { page ->
                DownloadedItemV2Entity(
                    jobId = 0,
                    type = DownloadedItemV2Entity.TYPE_PAGE,
                    seriesId = seriesId,
                    volumeId = volumeId,
                    chapterId = chapterId,
                    page = page,
                    url = null,
                    localPath = null,
                    bytes = null,
                    checksum = null,
                    status = DownloadedItemV2Entity.STATUS_PENDING,
                    createdAt = now,
                    updatedAt = now,
                    format = Format.Epub,
                    error = null,
                )
            }
        return downloadDao.insertJobWithItems(job, items)
    }

    /**
     * Execute the job: fetch HTML pages, rewrite assets, and update progress.
     */
    override suspend fun run(jobId: Long) {
        val job = downloadDao.getJob(jobId) ?: return
        if (job.status != DownloadJobV2Entity.STATUS_RUNNING) return
        val offlineMode = appPreferences.offlineModeFlow.first()
        if (offlineMode || !connectivity.deviceOnline()) {
            updateJob(
                job,
                status = DownloadJobV2Entity.STATUS_FAILED,
                error = "Offline mode",
            )
            LoggingManager.w("EpubDownloadV2", "Offline; job=${job.id} failed")
            return
        }
        val config = appPreferences.serverFlow.first()
        if (config == null) {
            updateJob(
                job,
                status = DownloadJobV2Entity.STATUS_FAILED,
                error = "Not configured",
            )
            LoggingManager.w("EpubDownloadV2", "Not configured; job=${job.id} failed")
            return
        }
        val seriesId = job.seriesId ?: return
        val chapterId = job.chapterId ?: return
        val volumeId = job.volumeId
        val assetsRelativeDir = DownloadPaths.epubAssetsRelativeDir(seriesId, volumeId, chapterId)

        if (LoggingManager.isDebugEnabled()) {
            LoggingManager.d(
                "EpubDownloadV2",
                "Run job=${job.id} chapter=$chapterId pending=${job.totalItems ?: 0}",
            )
        }

        val pages = bookPages(config)
        val (finishedItems, pendingItems) =
            downloadDao.getItemsForJob(jobId).partition { it.status == DownloadedItemV2Entity.STATUS_COMPLETED }
        var completed = finishedItems.size
        var currentItem: DownloadedItemV2Entity? = null
        try {
            for (item in pendingItems) {
                if (downloadDao.getJob(jobId)?.status != DownloadJobV2Entity.STATUS_RUNNING) return
                currentItem = item
                val page = requireNotNull(item.page)
                val htmlRaw = pages(chapterId, page)
                if (downloadDao.getJob(jobId)?.status != DownloadJobV2Entity.STATUS_RUNNING) return
                val htmlPath = DownloadPaths.epubPageRelativePath(seriesId, volumeId, chapterId, page)
                val saved =
                    storageManager.saveDownload {
                        val (rewrittenHtml, assetsBytes) = rewriteAndDownloadImages(htmlRaw, assetsRelativeDir, config, this)
                        if (downloadDao.getJob(jobId)?.status != DownloadJobV2Entity.STATUS_RUNNING) return@saveDownload false
                        val storedHtml = writeText(htmlPath, rewrittenHtml)
                        commit {
                            downloadDao.updateRunningJob(
                                job.copy(completedItems = completed + 1, updatedAt = System.currentTimeMillis()),
                                item.copy(
                                    status = DownloadedItemV2Entity.STATUS_COMPLETED,
                                    localPath = storedHtml.localPath,
                                    bytes = storedHtml.bytes + assetsBytes,
                                    updatedAt = System.currentTimeMillis(),
                                    error = null,
                                ),
                            )
                        }
                    }
                if (!saved) return
                completed++
                currentItem = null
            }
            val finished =
                downloadDao.updateRunningJob(
                    job.copy(
                        completedItems = completed,
                        status = DownloadJobV2Entity.STATUS_COMPLETED,
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
            if (finished && LoggingManager.isDebugEnabled()) {
                LoggingManager.d("EpubDownloadV2", "Completed job=${job.id} pages=$completed")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LoggingManager.e("EpubDownloadV2", "Download failed", e)
            downloadDao.updateRunningJob(
                job.copy(
                    completedItems = completed,
                    status = DownloadJobV2Entity.STATUS_FAILED,
                    updatedAt = System.currentTimeMillis(),
                    error = e.message,
                ),
                currentItem?.copy(
                    status = DownloadedItemV2Entity.STATUS_FAILED,
                    updatedAt = System.currentTimeMillis(),
                    error = e.message,
                ),
            )
        }
    }

    /**
     * Persist job status changes.
     */
    private suspend fun updateJob(
        job: DownloadJobV2Entity,
        status: String,
        error: String?,
    ) {
        val updated =
            job.copy(
                status = status,
                updatedAt = System.currentTimeMillis(),
                error = error,
            )
        downloadDao.updateRunningJob(updated)
    }

    /** Where the pages of a book come from: the Kavita server's book pages, or the parts of a book on a Grimmory server. */
    private fun bookPages(config: ServerConfig): suspend (Int, Int) -> String =
        when (config) {
            is GrimmoryConfig -> grimmoryPages(config)
            is KavitaConfig -> kavitaPages(config)
        }

    private fun grimmoryPages(config: GrimmoryConfig): suspend (Int, Int) -> String {
        val reading = grimmory.serverFor(config).reading
        return { book, page -> withContext(Dispatchers.IO) { reading.page(book, page) } }
    }

    private fun kavitaPages(config: KavitaConfig): suspend (Int, Int) -> String {
        val api = apis.createAuthenticated(config)
        return { chapter, page ->
            val response = api.getBookPage(chapter, page)
            if (!response.isSuccessful) throw HttpException(response)
            response.body() ?: ""
        }
    }

    @Suppress("LoopWithTooManyJumpStatements", "MagicNumber")
    /**
     * Rewrite image URLs in HTML and download referenced assets locally.
     */
    private suspend fun rewriteAndDownloadImages(
        html: String,
        assetsRelativeDir: String,
        config: ServerConfig,
        pending: DownloadStorageManager.DownloadWrite,
    ): Pair<String, Long> =
        withContext(Dispatchers.IO) {
            var result = html
            val matcher = SRC_PATTERN.matcher(html)
            val replacements = mutableMapOf<String, String>()
            var totalBytes = 0L
            val calls = httpClient.forServer(config, grimmory)

            while (matcher.find()) {
                val src = matcher.group(1) ?: continue
                if (replacements.containsKey(src)) continue

                val absoluteUrl = absoluteAssetUrl(src, config.serverUrl) ?: continue

                val ext =
                    absoluteUrl
                        .substringAfterLast('.', missingDelimiterValue = "")
                        .takeIf { it.length in 2..5 }
                        ?.let { ".$it" }
                        .orEmpty()
                val fileName = hashName(absoluteUrl) + ext
                try {
                    val (localPath, bytes) = keepAsset(absoluteUrl, "$assetsRelativeDir/$fileName", (config as? KavitaConfig)?.apiKey.orEmpty(), calls, pending)
                    totalBytes += bytes
                    replacements[src] = toHtmlUri(localPath)
                } catch (e: IOException) {
                    // A missing asset will never download, so skip it. Anything else (network, 5xx)
                    // fails the page so the job's retry fetches it again instead of storing a broken page.
                    if (!isPermanentAssetFailure(e)) throw e
                    LoggingManager.w("EpubDownloadV2", "Skipping unavailable image (${e.message})")
                }
            }

            val apiKey = (config as? KavitaConfig)?.apiKey.orEmpty()
            for (href in EpubStyles.links(html)) {
                if (replacements.containsKey(href)) continue
                val sheetUrl = absoluteAssetUrl(href, config.serverUrl) ?: continue
                try {
                    val (localPath, bytes) = keepStyleSheet(sheetUrl, assetsRelativeDir, apiKey, calls, pending)
                    totalBytes += bytes
                    replacements[href] = toHtmlUri(localPath)
                } catch (e: IOException) {
                    if (!isPermanentAssetFailure(e)) throw e
                    LoggingManager.w("EpubDownloadV2", "Skipping unavailable style sheet (${e.message})")
                }
            }

            for ((old, new) in replacements) {
                result = result.replace(old, new)
            }
            Pair(result, totalBytes)
        }

    /**
     * Keeps a style sheet and what it uses (fonts, images) beside the page: the sheet is written with each of its `url(...)` naming the
     * file kept for it, so the sheet works from where it is kept. Returns where the sheet is and how many bytes all of it came to.
     */
    private suspend fun keepStyleSheet(
        sheetUrl: String,
        assetsRelativeDir: String,
        apiKey: String,
        calls: Call.Factory,
        pending: DownloadStorageManager.DownloadWrite,
    ): Pair<String, Long> =
        withContext(Dispatchers.IO) {
            keptAssets[sheetUrl]?.takeIf { storageManager.exists(it) }?.let { return@withContext it to 0L }
            val css = fetchText(sheetUrl, apiKey, calls)
            var total = 0L
            val names = mutableMapOf<String, String>()
            for ((ref, assetUrl) in EpubStyles.assets(css, sheetUrl)) {
                val ext =
                    assetUrl
                        .substringBefore('?')
                        .substringAfterLast('.', "")
                        .takeIf { it.length in 2..5 }
                        ?.let { ".$it" }
                        .orEmpty()
                val name = hashName(assetUrl) + ext
                try {
                    total += keepAsset(assetUrl, "$assetsRelativeDir/$name", apiKey, calls, pending).second
                    names[ref] = name
                } catch (e: IOException) {
                    if (!isPermanentAssetFailure(e)) throw e
                    LoggingManager.w("EpubDownloadV2", "Skipping unavailable style sheet asset (${e.message})")
                }
            }
            val stored = pending.write("$assetsRelativeDir/${hashName(sheetUrl)}.css", EpubStyles.rewrite(css, names).byteInputStream())
            keptAssets[sheetUrl] = stored.localPath
            stored.localPath to total + stored.bytes
        }

    private fun fetchText(
        url: String,
        apiKey: String,
        calls: Call.Factory,
    ): String =
        calls
            .newCall(
                Request
                    .Builder()
                    .url(url)
                    .addHeader("x-api-key", apiKey)
                    .build(),
            ).execute()
            .use { response ->
                if (!response.isSuccessful) throw AssetHttpException(response.code)
                response.body?.string() ?: throw IOException("Empty body")
            }

    /** Keeps an asset, or finds it where an earlier page kept it: the bytes are counted only when they were fetched now. */
    private suspend fun keepAsset(
        url: String,
        relativePath: String,
        apiKey: String,
        calls: Call.Factory,
        pending: DownloadStorageManager.DownloadWrite,
    ): Pair<String, Long> {
        keptAssets[url]?.takeIf { storageManager.exists(it) }?.let { return it to 0L }
        return downloadBinary(url, relativePath, apiKey, calls, pending).also { keptAssets[url] = it.first }
    }

    /**
     * Download a binary asset and return the local URI + byte size.
     */
    private suspend fun downloadBinary(
        url: String,
        relativePath: String,
        apiKey: String,
        calls: Call.Factory,
        pending: DownloadStorageManager.DownloadWrite,
    ): Pair<String, Long> =
        withContext(Dispatchers.IO) {
            val request =
                Request
                    .Builder()
                    .url(url)
                    .addHeader("x-api-key", apiKey)
                    .build()
            calls.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw AssetHttpException(response.code)
                val body = response.body ?: throw IOException("Empty body")
                val stored =
                    body.byteStream().use { input ->
                        pending.write(relativePath, input)
                    }
                stored.localPath to stored.bytes
            }
        }

    private fun toHtmlUri(localPath: String): String =
        if (localPath.startsWith("content://") || localPath.startsWith("file://")) {
            localPath
        } else {
            Uri.fromFile(java.io.File(localPath)).toString()
        }

    private fun hashName(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val bytes = md.digest(input.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val FORMAT_EPUB = "epub"
        private val SRC_PATTERN = Pattern.compile("src=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE)
    }
}

/** A non-success HTTP answer for a book asset. */
internal class AssetHttpException(
    val code: Int,
) : IOException("HTTP $code")

/** True for answers that will not change on retry (404, 410 …); timeouts and rate limits do. */
internal fun isPermanentAssetFailure(error: IOException): Boolean = error is AssetHttpException && error.code in 400..499 && error.code != 408 && error.code != 429

/**
 * Full URL for an image `src` found in a book page, or null when it is not one we can fetch.
 * Kavita writes its own resources as `//host/...`, which must use the server's scheme: forcing https
 * makes every image fail on a server that is reached over http.
 */
internal fun absoluteAssetUrl(
    src: String,
    serverUrl: String,
): String? =
    when {
        src.startsWith("//") -> "${serverUrl.substringBefore("://", missingDelimiterValue = "https")}:$src"
        src.startsWith("http://") || src.startsWith("https://") -> src
        src.startsWith("/") -> serverUrl.trimEnd('/') + src
        // Grimmory writes the files of a book as `api/v1/...`, which is relative to the server.
        src.startsWith("api/v1/") -> serverUrl.trimEnd('/') + "/" + src
        else -> null
    }
