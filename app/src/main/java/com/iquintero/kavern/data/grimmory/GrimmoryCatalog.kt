package com.iquintero.kavern.data.grimmory

import com.iquintero.kavern.core.network.ServerConnection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

/** One Grimmory book, as the app lists it. */
internal data class GrimmoryBook(
    val id: Int,
    val title: String,
    val authors: List<String>,
    val seriesName: String?,
    val seriesNumber: Float?,
    val libraryId: Int?,
    val addedOn: String?,
    val lastReadTime: String?,
    /** 0 to 100. */
    val progress: Float,
    val fileType: String?,
    /** The pages of the printed book, when the server knows them. */
    val pageCount: Int? = null,
) {
    /** Started and not yet finished. */
    val inProgress: Boolean get() = progress > 0f && progress < FINISHED

    /** Kavita's format ids: 1 archive, 2 unknown, 3 epub, 4 pdf. */
    val format: Int
        get() =
            when (fileType?.uppercase()) {
                "EPUB" -> FORMAT_EPUB
                "PDF" -> FORMAT_PDF
                "AZW3" -> FORMAT_KINDLE
                "CBX", "CBZ", "CBR", "CB7" -> FORMAT_ARCHIVE
                else -> FORMAT_UNKNOWN
            }

    /** Read page by page: a PDF or a comic. An EPUB is read part by part. */
    val isPaged: Boolean get() = format == FORMAT_PDF || format == FORMAT_ARCHIVE

    /** A Kindle book (AZW3), which the app takes apart itself and reads like an EPUB. */
    val isKindle: Boolean get() = format == FORMAT_KINDLE

    /** Read part by part: an EPUB, or a Kindle book made into one. */
    val isParted: Boolean get() = format == FORMAT_EPUB || isKindle

    /** A book the app can open. */
    val isReadable: Boolean get() = isParted || isPaged

    companion object {
        const val FORMAT_ARCHIVE = 1
        const val FORMAT_UNKNOWN = 2
        const val FORMAT_EPUB = 3
        const val FORMAT_PDF = 4
        const val FORMAT_KINDLE = 5

        /** From this progress on a book counts as read. */
        const val FINISHED = 99f

        fun from(json: Json): GrimmoryBook? {
            val id = json.int("id") ?: return null
            return GrimmoryBook(
                id = id,
                title = json.str("title") ?: "Book $id",
                authors = json.strings("authors"),
                seriesName = json.str("seriesName"),
                seriesNumber = json.num("seriesNumber")?.toFloat(),
                libraryId = json.int("libraryId"),
                addedOn = json.str("addedOn"),
                lastReadTime = json.str("lastReadTime"),
                progress = (json.num("readProgress") ?: 0.0).toFloat().coerceIn(0f, 100f),
                fileType = json.str("primaryFileType"),
                pageCount = json.num("pageCount")?.toInt()?.takeIf { it > 0 },
            )
        }
    }
}

/**
 * The library as the app sees it. Books are loaded once and kept for a short while, since every list on the home page
 * is drawn from the same few hundred of them.
 *
 * The copy kept from the last time the server answered is what the app starts from when the server is out of reach, and it is
 * used at once: nothing waits for a connection that is known not to be there. While it is not yet known whether the server
 * answers, [booksQuickly] shows the kept copy straight away and asks the server in the background.
 */
internal class GrimmoryCatalog(
    private val client: GrimmoryClient,
    /** Where the last answer is kept, so that the books can still be listed without the server. */
    private val store: File? = null,
    /** What is known of the link to the server now: whether to ask it, or to go on with the kept copy. */
    private val connection: () -> ServerConnection = { ServerConnection.Unknown },
    private val clock: () -> Long = System::currentTimeMillis,
    /** Runs the background refresh; replaced in tests so that they decide when it happens. */
    private val background: (Runnable) -> Unit = { work -> thread(isDaemon = true, name = "grimmory-refresh") { work.run() } },
) {
    /** Guards what is held. It is never kept while the server is being asked, so that nothing else waits on a slow connection. */
    private val state = Any()

    /** Only one load of the library at a time; whoever waits for it finds the books loaded. */
    private val loading = ReentrantLock()
    private var cached: List<GrimmoryBook> = emptyList()
    private var loadedAt = 0L
    private val refreshing = AtomicBoolean(false)
    private val versionState = MutableStateFlow(0)

    /** Changes when the books held change, e.g. when the server answers after the kept copy was shown first. */
    val version: StateFlow<Int> = versionState

    /** True while the books shown are the ones kept from the last time the server answered. */
    @Volatile
    var fromStore: Boolean = false
        private set

    /** The books, asking the server unless it is known to be out of reach and there is a kept copy to use instead. */
    fun books(): List<GrimmoryBook> {
        fresh()?.let { return it }
        return loading.withLock {
            fresh() ?: if (serverUsable()) loadAll() else (kept()?.let { adopt(it, fromStore = true) } ?: loadAll())
        }
    }

    /**
     * The books for a screen that should not wait: when it is not yet known that the server answers, the kept copy is
     * returned at once and the server is asked in the background; [version] changes when its answer is in.
     */
    fun booksQuickly(): List<GrimmoryBook> {
        fresh()?.let { return it }
        val link = connection()
        if (link == ServerConnection.Connected) return books()
        val kept = kept() ?: return books()
        if (link.isUnavailable) return adopt(kept, fromStore = true)
        adopt(kept, fromStore = false, stale = true)
        refreshInBackground()
        return kept
    }

    private fun serverUsable(): Boolean = !connection().isUnavailable

    private fun fresh(): List<GrimmoryBook>? = synchronized(state) { cached.takeIf { it.isNotEmpty() && clock() - loadedAt <= refreshAfter() } }

    /**
     * How long the books last. The kept copy is tried again soon, but not while the server is known to be out of reach,
     * since each try would wait for a connection that is not there while every other call waits behind it.
     */
    private fun refreshAfter(): Long =
        when {
            !fromStore -> CACHE_MS
            !serverUsable() -> CACHE_MS
            else -> RETRY_MS
        }

    /** What is held, or else what was kept from before. */
    private fun kept(): List<GrimmoryBook>? = synchronized(state) { cached.takeIf { it.isNotEmpty() } } ?: readStore()

    /**
     * Makes [books] the ones held. Changes [version] only when that is a change, so that a screen reacting to it does not
     * start a round of loading that ends in the same place.
     */
    private fun adopt(
        books: List<GrimmoryBook>,
        fromStore: Boolean,
        stale: Boolean = false,
    ): List<GrimmoryBook> {
        val changed =
            synchronized(state) {
                val changed = books !== cached || fromStore != this.fromStore
                cached = books
                // The time is when the answer was in, not when the question was asked: a slow answer is not already old.
                loadedAt = if (stale) 0L else clock()
                this.fromStore = fromStore
                changed
            }
        if (changed) versionState.update { it + 1 }
        return books
    }

    private fun refreshInBackground() {
        if (!refreshing.compareAndSet(false, true)) return
        background {
            try {
                loading.withLock { if (fresh() == null) loadAll() }
            } catch (_: IOException) {
                // The kept copy stays; the answer that did not come is not the screen's to hear about.
            } catch (_: GrimmoryHttpException) {
            } finally {
                refreshing.set(false)
            }
        }
    }

    fun forget() {
        synchronized(state) {
            cached = emptyList()
            loadedAt = 0L
        }
    }

    /** A book from what is already held, in memory or kept from before, without asking the server, which may be out of reach. */
    fun heldBook(id: Int): GrimmoryBook? = synchronized(state) { cached.firstOrNull { it.id == id } } ?: readStore()?.firstOrNull { it.id == id }

    /** A book for a screen that should not wait: from the held list as [booksQuickly] gives it, and from the server only when it is not in it. */
    fun book(id: Int): GrimmoryBook? = booksQuickly().firstOrNull { it.id == id } ?: GrimmoryBook.from(client.getObject("api/v1/app/books/$id"))

    /** The books of the series this one belongs to, in reading order, or just itself when it has none. */
    fun siblings(book: GrimmoryBook): List<GrimmoryBook> {
        val name = book.seriesName ?: return listOf(book)
        return booksQuickly()
            .filter { it.seriesName == name }
            .sortedBy { it.seriesNumber ?: Float.MAX_VALUE }
            .ifEmpty { listOf(book) }
    }

    fun libraries(): List<Json> = client.getList("api/v1/libraries")

    private fun loadAll(): List<GrimmoryBook> =
        try {
            val raw = mutableListOf<Json>()
            var page = 0
            while (true) {
                val body = client.getObject("api/v1/app/books", mapOf("page" to page.toString(), "size" to PAGE_SIZE.toString()))
                raw += body.objects("content")
                if (body["hasNext"] != true || page >= MAX_PAGES) break
                page++
            }
            runCatching { store?.also { it.parentFile?.mkdirs() }?.writeText(GrimmoryJson.write(raw)) }
            // The server's pages can overlap when books change while they are read; a book is listed once.
            adopt(raw.mapNotNull { GrimmoryBook.from(it) }.distinctBy { it.id }, fromStore = false)
        } catch (e: GrimmoryHttpException) {
            // A server that answers with an error is not one the app is offline from: only a lost connection falls back.
            throw e
        } catch (e: IOException) {
            adopt(kept() ?: throw e, fromStore = true)
        }

    @Suppress("UNCHECKED_CAST")
    private fun readStore(): List<GrimmoryBook>? =
        runCatching {
            val text = store?.takeIf { it.isFile }?.readText() ?: return null
            (GrimmoryJson.parse(text) as? List<Any?>)
                .orEmpty()
                .filterIsInstance<Map<String, Any?>>()
                .mapNotNull { GrimmoryBook.from(it) }
                .distinctBy { it.id }
        }.getOrNull()?.takeIf { it.isNotEmpty() }

    private companion object {
        const val PAGE_SIZE = 50
        const val MAX_PAGES = 200
        const val CACHE_MS = 60_000L

        /** How soon the server is asked again while the books shown are only the ones kept from before. */
        const val RETRY_MS = 5_000L
    }
}
