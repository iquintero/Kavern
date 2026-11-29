package com.iquintero.kavern.data.grimmory

import okhttp3.Call
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Where the browser sends the user back to the app; the server has to list it among the addresses it allows. */
internal const val OIDC_REDIRECT_URI = "grimmory://oauth2-callback"

/** Why a single sign-on could not be done, for telling the user. */
internal enum class OidcProblem {
    /** The address is not one a server can be at. */
    InvalidAddress,

    /** The server does not offer single sign-on, or is not set up to. */
    NotEnabled,

    /** The server or its identity provider could not be reached or did not make sense. */
    Unreachable,

    /** The user turned the sign-in down at the identity provider, or it failed there. */
    Denied,

    /** The way back to the app was not one that was started here, or too much time passed. */
    Expired,

    /** The server did not accept the sign-in. */
    Rejected,

    /** A sign-in meant to renew one account came out as another. */
    WrongUser,
}

internal class OidcException(
    val problem: OidcProblem,
    cause: Throwable? = null,
) : IOException("Single sign-on failed: $problem", cause)

/** What the server says about its single sign-on. */
internal data class OidcProvider(
    val name: String?,
    val issuer: String,
    val clientId: String,
    val scopes: String,
)

/** A sign-in that was begun and waits for the browser to send the user back. */
internal data class OidcLogin(
    /** Where to send the user. */
    val url: HttpUrl,
    val state: String,
    val verifier: String,
    val nonce: String,
)

/** What the browser brought back. */
internal data class OidcCallback(
    val code: String,
    val state: String,
)

/**
 * Signing in through the identity provider the Grimmory server is set up with, the way its own mobile apps do: the user signs in
 * in the browser, which sends them back to [OIDC_REDIRECT_URI] with a code that only this app, which made the secret the code is
 * tied to (PKCE), can turn into a sign-in at the server.
 *
 * [calls] reach the Grimmory server, [identity] its identity provider, which is a different party and so is not held to the
 * certificate authority the user gave for the server.
 */
internal class GrimmoryOidc(
    private val calls: Call.Factory,
    private val identity: Call.Factory,
    private val origin: HttpUrl,
    private val now: () -> Long,
    private val random: SecureRandom = SecureRandom(),
) {
    /** The server's single sign-on, or null when it has none. */
    fun provider(): OidcProvider? {
        val settings = getJson(calls, origin.newBuilder().addPathSegments("api/v1/public-settings").build())
        if (settings["oidcEnabled"] != true) return null
        val details = settings.obj("oidcProviderDetails") ?: return null
        return OidcProvider(
            name = details.str("providerName"),
            issuer = details.str("issuerUri") ?: return null,
            clientId = details.str("clientId") ?: return null,
            scopes = details.str("scopes") ?: DEFAULT_SCOPES,
        )
    }

    /** Gets what the browser needs to be sent to, and what is needed to finish when it is back. */
    fun begin(provider: OidcProvider): OidcLogin {
        val state = getJson(calls, origin.newBuilder().addPathSegments("api/v1/auth/oidc/state").build()).str("state") ?: throw OidcException(OidcProblem.Unreachable)
        val verifier = randomString()
        val nonce = randomString()
        val endpoint = authorizationEndpoint(provider.issuer)
        val url =
            endpoint
                .newBuilder()
                .addQueryParameter("response_type", "code")
                .addQueryParameter("client_id", provider.clientId)
                .addQueryParameter("redirect_uri", OIDC_REDIRECT_URI)
                .addQueryParameter("scope", provider.scopes)
                .addQueryParameter("code_challenge", challengeOf(verifier))
                .addQueryParameter("code_challenge_method", "S256")
                .addQueryParameter("state", state)
                .addQueryParameter("nonce", nonce)
                .build()
        return OidcLogin(url, state, verifier, nonce)
    }

    /** Turns what the browser brought back into a sign-in, which is not yet saved anywhere. */
    fun finish(
        login: OidcLogin,
        callback: OidcCallback,
    ): GrimmoryTokens {
        // A code that came with a different state was not asked for by this sign-in.
        if (callback.state != login.state) throw OidcException(OidcProblem.Expired)
        val answer = exchange(login, callback)
        return GrimmoryTokens.from(answer, now()) ?: throw OidcException(OidcProblem.Unreachable)
    }

    private fun exchange(
        login: OidcLogin,
        callback: OidcCallback,
    ): Json {
        val body =
            FormBody
                .Builder()
                .add("code", callback.code)
                .add("code_verifier", login.verifier)
                .add("redirect_uri", OIDC_REDIRECT_URI)
                .add("nonce", login.nonce)
                .add("state", login.state)
                .build()
        val request =
            Request
                .Builder()
                .url(origin.newBuilder().addPathSegments("api/v1/auth/oidc/mobile/callback").build())
                .post(body)
                .build()
        return calls.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw OidcException(if (response.code in REFUSED) OidcProblem.Rejected else OidcProblem.Unreachable)
            parse(response.body?.string())
        }
    }

    /** The user name an access token belongs to; it is not known before signing in, since the identity provider chooses it. */
    fun username(accessToken: String): String {
        val request =
            Request
                .Builder()
                .url(origin.newBuilder().addPathSegments("api/v1/users/me").build())
                .header("Authorization", "Bearer $accessToken")
                .build()
        val me = calls.newCall(request).execute().use { response -> if (response.isSuccessful) parse(response.body?.string()) else throw OidcException(OidcProblem.Rejected) }
        return me.str("username") ?: throw OidcException(OidcProblem.Unreachable)
    }

    private fun authorizationEndpoint(issuer: String): HttpUrl {
        val document = issuer.trimEnd('/') + "/.well-known/openid-configuration"
        val url = document.toHttpUrlOrNull() ?: throw OidcException(OidcProblem.NotEnabled)
        return getJson(identity, url).str("authorization_endpoint")?.toHttpUrlOrNull() ?: throw OidcException(OidcProblem.Unreachable)
    }

    private fun getJson(
        factory: Call.Factory,
        url: HttpUrl,
    ): Json =
        factory.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw OidcException(OidcProblem.Unreachable)
            parse(response.body?.string())
        }

    private fun parse(text: String?): Json =
        try {
            GrimmoryJson.parse(text.orEmpty()) as? Json
        } catch (e: IOException) {
            throw OidcException(OidcProblem.Unreachable, e)
        } ?: throw OidcException(OidcProblem.Unreachable)

    private fun randomString(): String = encoder.encodeToString(ByteArray(RANDOM_BYTES).also(random::nextBytes))

    private fun challengeOf(verifier: String): String = encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    companion object {
        private const val DEFAULT_SCOPES = "openid profile email groups offline_access"
        private const val RANDOM_BYTES = 32
        private val REFUSED = setOf(400, 401, 403)
        private val encoder = Base64.getUrlEncoder().withoutPadding()

        /**
         * What the browser sent the app back with, or null for an address that is not the way back from a sign-in. An error from
         * the identity provider (the user said no) is told apart from a code.
         */
        fun callbackOf(address: String): Result<OidcCallback>? {
            val uri =
                try {
                    URI(address)
                } catch (_: URISyntaxException) {
                    return null
                }
            if (uri.scheme != "grimmory" || uri.host != "oauth2-callback") return null
            val query =
                uri.rawQuery
                    .orEmpty()
                    .split('&')
                    .filter { it.contains('=') }
                    .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            val code = query["code"]
            val state = query["state"]
            return when {
                query.containsKey("error") -> Result.failure(OidcException(OidcProblem.Denied))
                code.isNullOrEmpty() || state.isNullOrEmpty() -> Result.failure(OidcException(OidcProblem.Expired))
                else -> Result.success(OidcCallback(code, state))
            }
        }
    }
}
