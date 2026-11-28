package com.iquintero.kavern.data.repository

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress

/** One request the local server was asked, as the tests want to look at it. */
internal data class Seen(
    val method: String,
    val path: String,
    val query: String? = null,
    val headers: Map<String, String>,
    val body: String,
)

/** A real HTTP server on this machine for tests of code that makes real requests; [answer] says what each one gets. */
internal class LocalHttpServer(
    private val answer: (Seen) -> Pair<Int, String>,
) : AutoCloseable {
    val seen = mutableListOf<Seen>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

    val url: String get() = "http://127.0.0.1:${server.address.port}"

    init {
        server.createContext("/") { exchange ->
            val request =
                Seen(
                    method = exchange.requestMethod,
                    path = exchange.requestURI.path,
                    query = exchange.requestURI.rawQuery,
                    headers = exchange.requestHeaders.entries.associate { it.key.lowercase() to it.value.joinToString() },
                    body = exchange.requestBody.readBytes().decodeToString(),
                )
            synchronized(seen) { seen += request }
            val (code, body) = answer(request)
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        server.start()
    }

    override fun close() = server.stop(0)
}
