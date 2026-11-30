package com.iquintero.kavern.data.grimmory

import com.iquintero.kavern.domain.model.DownloadState

/** How much of a series is on the device, for the one button that downloads or removes all of it. */
internal data class SeriesDownload(
    val books: Int,
    val downloaded: Int,
    val downloading: Int,
    /** Books of the series the app cannot read, which are never downloaded and are not counted in [books]. */
    val unreadable: Int = 0,
) {
    /** Every book is on the device. */
    val complete: Boolean get() = books > 0 && downloaded == books

    /** Some book is still on its way. */
    val busy: Boolean get() = downloading > 0

    /** Something is on the device or on its way, so there is something to remove. */
    val any: Boolean get() = downloaded > 0 || downloading > 0

    companion object {
        fun of(
            books: List<GrimmoryBook>,
            states: Map<Int, DownloadState>,
        ): SeriesDownload {
            val readable = books.filter { it.format == GrimmoryBook.FORMAT_EPUB }
            return SeriesDownload(
                books = readable.size,
                downloaded = readable.count { states[it.id] == DownloadState.Complete },
                downloading = readable.count { states[it.id] == DownloadState.Partial },
                unreadable = books.size - readable.size,
            )
        }

        /**
         * The books a download of the whole series has to start: those that are not on the device and not already on their way, or
         * whose last try failed, in reading order. Books the app cannot read are left out.
         */
        fun toQueue(
            books: List<GrimmoryBook>,
            states: Map<Int, DownloadState>,
            failed: Set<Int>,
        ): List<GrimmoryBook> =
            books.filter { it.format == GrimmoryBook.FORMAT_EPUB }.filter { book ->
                when (states[book.id] ?: DownloadState.None) {
                    DownloadState.None -> true
                    DownloadState.Partial -> book.id in failed
                    DownloadState.Complete -> false
                }
            }
    }
}

/** What asking for a whole series came to. */
internal data class SeriesQueued(
    /** Books whose download was started. */
    val queued: Int,
    /** Books that could not be started: the server could not say how they are read, or they are not books the app reads. */
    val skipped: Int,
)
