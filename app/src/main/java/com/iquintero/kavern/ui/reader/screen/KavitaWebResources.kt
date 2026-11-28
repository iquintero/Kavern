package com.iquintero.kavern.ui.reader.screen

import android.webkit.WebResourceResponse
import com.iquintero.kavern.core.logging.LoggingManager
import com.iquintero.kavern.core.network.guardApiKey
import com.iquintero.kavern.core.network.isSameOrigin
import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.core.storage.ServerConfig
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.security.GeneralSecurityException

/**
 * Fetches what a book page refers to: its images and styles, from the server it is on. [calls] reaches that server, the way
 * its kind of server needs.
 */
internal class KavitaWebResources(
    private val config: ServerConfig,
    private val calls: Call.Factory,
) {
    private val origin = config.serverUrl.toHttpUrl()

    fun fetch(url: HttpUrl): WebResourceResponse? {
        if (!origin.isSameOrigin(url)) return null
        val clean = url.withoutApiKey()
        val request = Request.Builder().url(clean)
        val apiKey = (config as? KavitaConfig)?.apiKey
        if (apiKey != null && clean.pathSegments.lastOrNull() == "book-resources") {
            // Keep compatibility with Kavita versions that read the key from the query.
            request
                .url(clean.newBuilder().addQueryParameter("apiKey", apiKey).build())
                .header("x-api-key", apiKey)
        }
        return try {
            val response = calls.newCall(request.build()).execute()
            val body = response.body
            if (!response.isSuccessful || body == null) {
                LoggingManager.w("BookResources", "Could not load ${clean.encodedPath}: HTTP ${response.code}")
                response.close()
                null
            } else {
                val type = body.contentType()
                WebResourceResponse(type?.let { "${it.type}/${it.subtype}" }, type?.charset()?.name(), body.byteStream())
            }
        } catch (e: IOException) {
            LoggingManager.w("BookResources", "Could not load ${clean.encodedPath}: ${e.javaClass.simpleName}")
            null
        } catch (e: GeneralSecurityException) {
            LoggingManager.w("BookResources", "Could not load ${clean.encodedPath}: ${e.javaClass.simpleName}")
            null
        }
    }

    companion object {
        /** The client the calls are made with: it never follows a redirect, which would take the key to another server. */
        val client =
            OkHttpClient
                .Builder()
                .guardApiKey()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
    }
}
