package com.iquintero.kavern.core.network

import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.data.api.KavitaApi
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.Call
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.converter.scalars.ScalarsConverterFactory
import java.io.IOException
import java.util.concurrent.TimeUnit

object KavitaApiFactory {
    private const val DEFAULT_TIMEOUT_SECONDS = 30L

    // An unreachable server (e.g. a home server on mobile data) should be noticed quickly.
    private const val CONNECT_TIMEOUT_SECONDS = 8L

    private val moshi: Moshi by lazy { Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build() }

    private fun baseRetrofitBuilder(
        baseUrl: String,
        client: Call.Factory,
    ): Retrofit.Builder =
        Retrofit
            .Builder()
            .baseUrl(if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/")
            .callFactory(client)
            .addConverterFactory(ScalarsConverterFactory.create())
            .addConverterFactory(MoshiConverterFactory.create(moshi))

    fun createUnauthenticated(baseUrl: String): KavitaApi {
        val client =
            OkHttpClient
                .Builder()
                .addInterceptor(NetworkLoggingInterceptor)
                .callTimeout(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .connectTimeout(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()

        val retrofit = baseRetrofitBuilder(baseUrl, client).build()
        return retrofit.create(KavitaApi::class.java)
    }

    /** The clients in use, by what they were made for. A client keeps its connections, so every call must not make its own. */
    private val clients =
        object : LinkedHashMap<ClientKey, KavitaApi>(CACHED_CLIENTS, LOAD_FACTOR, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ClientKey, KavitaApi>?): Boolean = size > CACHED_CLIENTS
        }

    private data class ClientKey(
        val config: KavitaConfig,
        val followRedirects: Boolean,
    )

    /** What every client shares: the connections, the threads and the timeouts. */
    private val shared: OkHttpClient by lazy {
        OkHttpClient
            .Builder()
            .callTimeout(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    /**
     * The API of the server [config] points to. The same one is handed out again for the same settings, so that
     * requests reuse their connections instead of connecting again each time.
     */
    fun createAuthenticated(
        config: KavitaConfig,
        followRedirects: Boolean = true,
    ): KavitaApi =
        synchronized(clients) {
            clients.getOrPut(ClientKey(config, followRedirects)) { build(config, followRedirects) }
        }

    private fun build(
        config: KavitaConfig,
        followRedirects: Boolean,
    ): KavitaApi {
        val apiKeyInterceptor =
            Interceptor { chain ->
                val original = chain.request()
                val newRequest =
                    original
                        .newBuilder()
                        .header("x-api-key", config.apiKey)
                        .build()
                chain.proceed(newRequest)
            }

        val reachabilityInterceptor =
            Interceptor { chain ->
                try {
                    chain.proceed(chain.request()).also { ServerReachability.markReachable() }
                } catch (error: IOException) {
                    if (ServerReachability.isConnectFailure(error)) ServerReachability.markUnreachable()
                    throw error
                }
            }

        val client =
            shared
                .newBuilder()
                .addInterceptor(reachabilityInterceptor)
                .addInterceptor(apiKeyInterceptor)
                .addInterceptor(NetworkLoggingInterceptor)
                .followRedirects(followRedirects)
                .addNetworkInterceptor(CrossHostApiKeyGuard)
                .build()

        val retrofit = baseRetrofitBuilder(config.serverUrl, client.forServer(config)).build()
        return retrofit.create(KavitaApi::class.java)
    }

    private const val CACHED_CLIENTS = 4
    private const val LOAD_FACTOR = 0.75f
}
