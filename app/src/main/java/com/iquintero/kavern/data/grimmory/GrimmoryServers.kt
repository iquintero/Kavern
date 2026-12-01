package com.iquintero.kavern.data.grimmory

import com.iquintero.kavern.core.network.NetworkLoggingInterceptor
import com.iquintero.kavern.core.network.ServerConnection
import com.iquintero.kavern.core.network.ServerConnectivity
import com.iquintero.kavern.core.network.forServerCa
import com.iquintero.kavern.core.storage.GrimmoryAccount
import com.iquintero.kavern.core.storage.GrimmoryConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Everything the app holds for one Grimmory server and login: the connection, the loaded library and what is known of its EPUBs. */
internal class GrimmoryServer(
    val client: GrimmoryClient,
    val account: GrimmoryAccount,
    store: java.io.File? = null,
    kindleFolder: java.io.File? = null,
    connection: () -> ServerConnection = { ServerConnection.Unknown },
) {
    val catalog = GrimmoryCatalog(client, store, connection)
    val kindle = GrimmoryKindle(client, kindleFolder)
    val epubs = GrimmoryEpubs(client, kindle) { id -> catalog.heldBook(id)?.isKindle == true }
    val paged = GrimmoryPaged(client)
    val reading by lazy { GrimmoryReading(this) }
    val sessions by lazy { GrimmorySessions(client, catalog) }
}

/**
 * Hands out the servers and the calls for them. One [GrimmoryServer] is kept per server and login, so that the sign-in
 * and the loaded library are shared by everything in the app that talks to it instead of starting over on every request.
 */
internal class GrimmoryServers(
    /** What every call to the server shows about whether it can be reached, so the icon and the lists agree with the calls. */
    private val connectivity: ServerConnectivity,
    /** A folder the app can keep what it has learned of the servers in. */
    private val storage: java.io.File? = null,
    /** A folder for what can be fetched again when it is lost, such as the Kindle books that were opened. */
    private val cache: java.io.File? = null,
    /**
     * Where the tokens of an account are kept. The tokens change every time they are renewed, so they are not part of the saved
     * configuration: it holds only who is signed in, and the servers here are found by that.
     */
    private val tokenStores: ((serverUrl: String, username: String, dropPassword: () -> Unit) -> GrimmoryTokenStore)? = null,
    /** Called when an older save's password has been used to sign in once, and can be removed from what is saved. */
    private val passwordDropped: (serverUrl: String, username: String) -> Unit = { _, _ -> },
    /** The client the single sign-on is made with, where it should not be the usual one. */
    private val oidcClient: OkHttpClient? = null,
) {
    private data class Key(
        val url: String,
        val username: String,
        val ca: String?,
    )

    private val signInNeeded = MutableStateFlow<String?>(null)

    /** The user name of the account whose saved sign-in is no longer accepted, so that the app can ask for the password. */
    val signInRequired: StateFlow<String?> = signInNeeded

    private fun storeFor(
        serverUrl: String,
        username: String,
        dropPassword: () -> Unit = {},
    ): GrimmoryTokenStore = tokenStores?.invoke(serverUrl, username, dropPassword) ?: MemoryTokenStore()

    private val servers = ConcurrentHashMap<Key, GrimmoryServer>()

    /** The client every call to a Grimmory server is made with. */
    internal fun plainClient(): OkHttpClient =
        OkHttpClient
            .Builder()
            .addInterceptor(connectivity.reachability.interceptor())
            .addInterceptor(NetworkLoggingInterceptor)
            // A redirect is never followed by the client itself: the login and the files carry the user's credentials.
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()

    /** The Grimmory server [config] points to, shared by everything in the app that talks to it. */
    fun serverFor(config: GrimmoryConfig): GrimmoryServer {
        val account = config.account
        return servers.getOrPut(Key(config.serverUrl.trimEnd('/'), account.username, config.caCertificate)) {
            // Grimmory is called with its own client, so nothing the app adds for Kavita (the API key header)
            // is ever sent to it.
            val plain = plainClient()
            val once = plain.newBuilder().retryOnConnectionFailure(false).build()
            val client =
                GrimmoryClient(
                    calls = plain.forServerCa(config),
                    onceCalls = once.forServerCa(config),
                    origin = config.serverUrl.toHttpUrl(),
                    account = account,
                    store = storeFor(config.serverUrl, account.username) { dropSavedPassword(config.serverUrl, account.username) },
                    onSignInRequired = { required -> signInNeeded.value = if (required) account.username else signInNeeded.value.takeUnless { it == account.username } },
                )
            val name = "books-" + Integer.toHexString((config.serverUrl + "|" + account.username).hashCode()) + ".json"
            GrimmoryServer(client, account, storage?.resolve(name), cache?.resolve("kindle-" + name.removePrefix("books-").removeSuffix(".json"))) { connectivity.current() }
        }
    }

    private fun dropSavedPassword(
        serverUrl: String,
        username: String,
    ) = passwordDropped(serverUrl, username)

    fun callsFor(
        app: OkHttpClient,
        config: GrimmoryConfig,
    ): Call.Factory {
        val translating = app.newBuilder().addInterceptor(GrimmoryInterceptor(serverFor(config))).build()
        return Call.Factory { translating.newCall(it) }
    }

    /**
     * Signs in with a password, for checking an address and a login before they are saved or for signing in again, and keeps the
     * tokens that come of it. What is held for the account is then started afresh, so that it uses them.
     */
    fun signIn(
        config: GrimmoryConfig,
        password: String,
    ) {
        val username = config.username
        val plain =
            OkHttpClient
                .Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
        val calls = plain.forServerCa(config)
        GrimmoryClient(calls, calls, config.serverUrl.toHttpUrl(), GrimmoryAccount(username), storeFor(config.serverUrl, username)).signIn(password)
        forget(config.serverUrl, username, keepTokens = true)
        if (signInNeeded.value == username) signInNeeded.value = null
    }

    /** What came of the last single sign-on, until the screen that waits for it has taken it. */
    val oidcOutcome = MutableStateFlow<OidcOutcome?>(null)

    private class PendingOidc(
        val config: GrimmoryConfig,
        val login: OidcLogin,
        /** The account a sign-in is meant to renew, so that it is not taken for another one. */
        val expectUser: String?,
    )

    @Volatile
    private var pendingOidc: PendingOidc? = null

    private fun oidcFor(config: GrimmoryConfig): GrimmoryOidc {
        val origin = config.serverUrl.toHttpUrlOrNull() ?: throw OidcException(OidcProblem.InvalidAddress)
        val plain =
            oidcClient ?: OkHttpClient
                .Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
        return GrimmoryOidc(plain.forServerCa(config), plain, origin, System::currentTimeMillis)
    }

    /**
     * Begins a single sign-on with the server of [config] and says where to send the user's browser. The sign-in finishes in
     * [completeOidc] when the browser is back. Blocks, as it asks the server. [expectUser] is the account being renewed, if any.
     */
    fun beginOidc(
        config: GrimmoryConfig,
        expectUser: String? = null,
    ): HttpUrl {
        val oidc = oidcFor(config)
        val provider = oidc.provider() ?: throw OidcException(OidcProblem.NotEnabled)
        val login = oidc.begin(provider)
        pendingOidc = PendingOidc(config, login, expectUser)
        oidcOutcome.value = null
        return login.url
    }

    /**
     * Finishes the sign-in the browser has come back from, keeps its tokens and says what came of it in [oidcOutcome]. An address
     * that is not the way back from a sign-in is left alone, and false is returned. Blocks.
     */
    fun completeOidc(address: String): Boolean {
        val callback = GrimmoryOidc.callbackOf(address) ?: return false
        // Whatever the outcome, this sign-in is over: its state has been used.
        val pending = pendingOidc
        pendingOidc = null
        oidcOutcome.value =
            try {
                val sent = callback.getOrThrow()
                OidcOutcome.SignedIn(signInPending(pending ?: throw OidcException(OidcProblem.Expired), sent))
            } catch (e: OidcException) {
                OidcOutcome.Failed(e.problem)
            } catch (_: IOException) {
                OidcOutcome.Failed(OidcProblem.Unreachable)
            }
        // A renewed account is signed in for everything that holds it, with nothing more for a screen to do.
        if (pending?.expectUser != null && oidcOutcome.value is OidcOutcome.SignedIn) oidcOutcome.value = null
        return true
    }

    private fun signInPending(
        pending: PendingOidc,
        callback: OidcCallback,
    ): GrimmoryConfig {
        val oidc = oidcFor(pending.config)
        val tokens = oidc.finish(pending.login, callback)
        val username = oidc.username(tokens.accessToken.orEmpty())
        if (pending.expectUser != null && username != pending.expectUser) throw OidcException(OidcProblem.WrongUser)
        storeFor(pending.config.serverUrl, username).save(tokens)
        forget(pending.config.serverUrl, username, keepTokens = true)
        return pending.config.copy(username = username, password = null)
    }

    /** Checks that what is saved still signs in, without a password: the tokens may have to be renewed to find out. */
    fun checkSignedIn(config: GrimmoryConfig) {
        val server = serverFor(config)
        if (server.client.signInRequired) throw GrimmoryHttpException(HTTP_UNAUTHORIZED)
        server.client.open("api/v1/app/users/me").close()
    }

    /** Lets go of an account: what is held in memory for it and, unless [keepTokens], the tokens that are kept. */
    fun forget(
        serverUrl: String,
        username: String,
        keepTokens: Boolean = false,
    ) {
        servers.keys.filter { it.url == serverUrl.trimEnd('/') && it.username == username }.forEach { servers.remove(it) }
        if (!keepTokens) storeFor(serverUrl, username).clear()
        if (signInNeeded.value == username) signInNeeded.value = null
    }

    private companion object {
        const val TIMEOUT_SECONDS = 30L

        /**
         * A connect that gets no answer is given up after this long. A name can have several addresses and each is tried in turn,
         * so they must all fit in [TIMEOUT_SECONDS]: otherwise the call times out first and is not taken for a lost connection.
         */
        const val CONNECT_TIMEOUT_SECONDS = 5L
        const val HTTP_UNAUTHORIZED = 401
    }
}

/** What came of a single sign-on. */
internal sealed interface OidcOutcome {
    /** Signed in as the user of [config], whose tokens are kept. */
    data class SignedIn(
        val config: GrimmoryConfig,
    ) : OidcOutcome

    data class Failed(
        val problem: OidcProblem,
    ) : OidcOutcome
}
