package com.iquintero.kavern.data.grimmory

import com.iquintero.kavern.core.logging.LoggingManager
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException

/**
 * Lets the parts of the app that fetch by URL, the image loader and the reader's web view, reach a Grimmory server: they
 * ask for its covers and the files of a book, and this adds the login the app holds for it. Nothing else of Grimmory goes
 * through here, since the Grimmory screens talk to the server directly.
 */
internal class GrimmoryInterceptor(
    private val server: GrimmoryServer,
) : Interceptor {
    private val client = server.client

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        return try {
            when {
                request.url.encodedPath.startsWith("/api/v1/") ->
                    if (servesToViews(request.method, request.url.encodedPath)) {
                        passThrough(request)
                    } else {
                        LoggingManager.w("Grimmory", "Not passed on: ${request.method} ${request.url.encodedPath}")
                        reply(request, NOT_FOUND)
                    }
                // Whether the server can be reached is asked of the server itself.
                request.url.encodedPath == "/api/health" -> reply(request, client.ping())
                else -> reply(request, NOT_FOUND)
            }
        } catch (e: GrimmoryHttpException) {
            LoggingManager.w("Grimmory", "${request.url.encodedPath}: HTTP ${e.code}")
            reply(request, if (e.code == 401 || e.code == 403 || e.code == 404) e.code else BAD_GATEWAY)
        } catch (e: IOException) {
            throw e
        } catch (e: RuntimeException) {
            LoggingManager.e("Grimmory", "${request.url.encodedPath} could not be answered", e)
            throw IOException("Grimmory answer could not be built", e)
        }
    }

    private fun passThrough(request: Request): Response {
        // The app adds its Kavita-style key to image and file URLs; the secret behind it is never passed on.
        val query =
            request.url
                .newBuilder()
                .removeAllQueryParameters("apiKey")
                .build()
                .encodedQuery
        servedFromKindle(request)?.let { return it }
        val upstream = client.openEncoded(request.url.encodedPath, query)
        val body = upstream.body ?: return reply(request, NOT_FOUND)
        return Response
            .Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(OK)
            .message("OK")
            .header("Content-Type", upstream.header("Content-Type") ?: "application/octet-stream")
            .body(body)
            .build()
    }

    /** A file of a Kindle book, which the server has no way of giving: the book is taken apart here, and this is what it holds. */
    private fun servedFromKindle(request: Request): Response? {
        val segments = request.url.pathSegments
        if (segments.size < FILE_SEGMENTS || segments[2] != "epub" || segments[4] != "file") return null
        val book = segments[3].toIntOrNull()?.let { server.epubs.kindleBook(it) } ?: return null
        val file = book.file(segments.drop(FILE_SEGMENTS - 1).joinToString("/")) ?: return reply(request, NOT_FOUND)
        return Response
            .Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(OK)
            .message("OK")
            .header("Content-Type", file.mime)
            .body(file.bytes.toResponseBody(file.mime.toMediaType()))
            .build()
    }

    private fun reply(
        request: Request,
        code: Int,
    ): Response =
        Response
            .Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(code.toString())
            .body("".toResponseBody())
            .build()

    internal companion object {
        private val SERVED =
            listOf(
                Regex("^/api/v1/media/book/\\d+/(cover|thumbnail)$"),
                Regex("^/api/v1/epub/\\d+/file/.+$"),
                Regex("^/api/v1/media/book/\\d+/cbx/pages/\\d+$"),
            )
        private val DOT_SEGMENT = Regex("^(\\.|%2e){1,2}$", RegexOption.IGNORE_CASE)

        /**
         * Whether a request from an image or a book page may be answered with the user's login: only the covers and the files
         * of a book. What a book's own markup asks for must not reach the rest of the server's API as the user.
         */
        fun servesToViews(
            method: String,
            encodedPath: String,
        ): Boolean =
            method == "GET" &&
                encodedPath.split('/').none { DOT_SEGMENT.matches(it) } &&
                SERVED.any { it.matches(encodedPath) }

        private const val FILE_SEGMENTS = 6
        private const val OK = 200
        private const val NOT_FOUND = 404
        private const val BAD_GATEWAY = 502
    }
}
