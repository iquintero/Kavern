package com.iquintero.kavern.data.grimmory

import com.iquintero.kavern.core.network.testConnectivity
import com.iquintero.kavern.core.storage.GrimmoryConfig
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64

class GrimmoryOidcTest {
    private val settings =
        """{"oidcEnabled":true,"oidcForceOnlyMode":false,"oidcProviderDetails":{"providerName":"Authentik","clientId":"grimmory",""" +
            """"issuerUri":"https://id.example/application/o/grimmory/","scopes":"openid profile"}}"""
    private val discovery = """{"authorization_endpoint":"https://id.example/application/o/authorize/","token_endpoint":"https://id.example/token"}"""

    private fun reply(
        body: String,
        code: Int = 200,
    ) = Triple(code, body, emptyMap<String, String>())

    private fun serverAnswering(
        settingsBody: String = settings,
        callback: (Request) -> Triple<Int, String, Map<String, String>> = { reply("""{"accessToken":"a1","refreshToken":"r1","expires":3600}""") },
    ) = FakeServer { request ->
        when (request.url.encodedPath) {
            "/api/v1/public-settings" -> reply(settingsBody)
            "/api/v1/auth/oidc/state" -> reply("""{"state":"server-state"}""")
            "/api/v1/auth/oidc/mobile/callback" -> callback(request)
            "/api/v1/users/me" -> reply("""{"id":7,"username":"nacho"}""")
            else -> reply("", 404)
        }
    }

    private val identity = FakeServer { reply(discovery) }

    private fun oidc(server: FakeServer) = GrimmoryOidc(server.client, identity.client, "https://grim.example/".toHttpUrl(), { 1_000L })

    @Test
    fun noProviderWhenTheServerHasNoSingleSignOn() {
        val server = serverAnswering(settingsBody = """{"oidcEnabled":false}""")
        assertNull(oidc(server).provider())
    }

    @Test
    fun readsTheProviderTheServerOffers() {
        val provider = oidc(serverAnswering()).provider()
        assertEquals(OidcProvider("Authentik", "https://id.example/application/o/grimmory/", "grimmory", "openid profile"), provider)
    }

    @Test
    fun defaultScopesWhenTheServerGivesNone() {
        val server = serverAnswering(settingsBody = """{"oidcEnabled":true,"oidcProviderDetails":{"clientId":"c","issuerUri":"https://id.example"}}""")
        assertEquals("openid profile email groups offline_access", oidc(server).provider()?.scopes)
    }

    @Test
    fun theBrowserIsSentToTheProviderWithAChallengeOfTheSecretKeptHere() {
        val server = serverAnswering()
        val oidc = oidc(server)
        val login = oidc.begin(oidc.provider()!!)
        val url = login.url
        assertEquals("id.example", url.host)
        assertEquals("/application/o/authorize/", url.encodedPath)
        assertEquals("code", url.queryParameter("response_type"))
        assertEquals("grimmory", url.queryParameter("client_id"))
        assertEquals("grimmory://oauth2-callback", url.queryParameter("redirect_uri"))
        assertEquals("openid profile", url.queryParameter("scope"))
        assertEquals("server-state", url.queryParameter("state"))
        assertEquals(login.nonce, url.queryParameter("nonce"))
        assertEquals("S256", url.queryParameter("code_challenge_method"))
        val expected = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(login.verifier.toByteArray()))
        assertEquals(expected, url.queryParameter("code_challenge"))
        // The secret itself goes only to the server, later.
        assertFalse(url.toString().contains(login.verifier))
    }

    @Test
    fun everySignInHasItsOwnSecretAndNonce() {
        val oidc = oidc(serverAnswering())
        val provider = oidc.provider()!!
        val a = oidc.begin(provider)
        val b = oidc.begin(provider)
        assertTrue(a.verifier != b.verifier && a.nonce != b.nonce)
        assertTrue(a.verifier.length >= 43)
    }

    @Test
    fun theCodeIsExchangedWithTheSecretAtTheServer() {
        val server = serverAnswering()
        val oidc = oidc(server)
        val login = oidc.begin(oidc.provider()!!)
        val tokens = oidc.finish(login, OidcCallback("the-code", "server-state"))
        assertEquals("a1", tokens.accessToken)
        assertEquals("r1", tokens.refreshToken)
        assertEquals(1_000L + 3_600_000L, tokens.accessExpiresAt)
        val sent = server.requests.last { it.url.encodedPath.endsWith("mobile/callback") }
        val body = Buffer().also { sent.body!!.writeTo(it) }.readUtf8()
        val form = (sent.body as FormBody)
        assertEquals("POST", sent.method)
        assertEquals("the-code", (0 until form.size).first { form.name(it) == "code" }.let { form.value(it) })
        assertTrue(body.contains("code_verifier=" + login.verifier))
        assertTrue(body.contains("nonce=" + login.nonce))
        assertTrue(body.contains("redirect_uri=grimmory%3A%2F%2Foauth2-callback"))
        assertTrue(body.contains("state=server-state"))
    }

    @Test
    fun aCodeThatCameWithAnotherStateIsNotSentToTheServer() {
        val server = serverAnswering()
        val oidc = oidc(server)
        val login = oidc.begin(oidc.provider()!!)
        val failure = runCatching { oidc.finish(login, OidcCallback("code", "somebody-elses")) }.exceptionOrNull() as OidcException
        assertEquals(OidcProblem.Expired, failure.problem)
        assertTrue(server.requests.none { it.url.encodedPath.endsWith("mobile/callback") })
    }

    @Test
    fun aServerThatRefusesTheCodeIsToldApart() {
        val oidc = oidc(serverAnswering(callback = { reply("{}", 401) }))
        val login = oidc.begin(oidc.provider()!!)
        val failure = runCatching { oidc.finish(login, OidcCallback("code", "server-state")) }.exceptionOrNull() as OidcException
        assertEquals(OidcProblem.Rejected, failure.problem)
    }

    @Test
    fun theUserNameComesFromTheServerWithTheNewToken() {
        val server = serverAnswering()
        assertEquals("nacho", oidc(server).username("a1"))
        assertEquals("Bearer a1", server.requests.last().header("Authorization"))
    }

    @Test
    fun readsTheWayBackFromTheBrowser() {
        val callback = GrimmoryOidc.callbackOf("grimmory://oauth2-callback?code=abc%2B1&state=xyz")!!.getOrThrow()
        assertEquals(OidcCallback("abc+1", "xyz"), callback)
    }

    @Test
    fun aProviderSayingNoIsToldApartFromACode() {
        val result = GrimmoryOidc.callbackOf("grimmory://oauth2-callback?error=access_denied&state=xyz")!!
        assertEquals(OidcProblem.Denied, (result.exceptionOrNull() as OidcException).problem)
    }

    @Test
    fun aWayBackWithoutACodeIsNotAGoodOne() {
        val result = GrimmoryOidc.callbackOf("grimmory://oauth2-callback?state=xyz")!!
        assertEquals(OidcProblem.Expired, (result.exceptionOrNull() as OidcException).problem)
    }

    @Test
    fun otherAddressesAreNotTheWayBack() {
        assertNull(GrimmoryOidc.callbackOf("https://grim.example/oauth2-callback?code=a&state=b"))
        assertNull(GrimmoryOidc.callbackOf("grimmory://elsewhere?code=a&state=b"))
        assertNull(GrimmoryOidc.callbackOf("not an address"))
    }

    // The whole sign-in as the app runs it.

    private fun servers(server: FakeServer) = GrimmoryServers(testConnectivity(), tokenStores = { _, _, _ -> stores }, oidcClient = server.client)

    private val stores = RecordingStore()
    private val config = GrimmoryConfig("https://grim.example", "", 0)

    /** The server and the identity provider, told apart by the address. */
    private fun both(): FakeServer {
        val inner = serverAnswering()
        return FakeServer { request ->
            if (request.url.host == "id.example") {
                reply(discovery)
            } else {
                inner.client
                    .newCall(request)
                    .execute()
                    .use { Triple(it.code, it.body!!.string(), emptyMap()) }
            }
        }
    }

    @Test
    fun signingInKeepsTheTokensForTheUserTheServerNames() {
        val servers = servers(both())
        val url = servers.beginOidc(config)
        assertEquals("id.example", url.host)
        val state = url.queryParameter("state")
        assertTrue(servers.completeOidc("grimmory://oauth2-callback?code=c&state=$state"))
        val outcome = servers.oidcOutcome.value as OidcOutcome.SignedIn
        assertEquals("nacho", outcome.config.username)
        assertNull(outcome.config.password)
        assertEquals("r1", stores.tokens?.refreshToken)
    }

    @Test
    fun aWayBackThatWasNotStartedHereSignsNobodyIn() {
        val servers = servers(both())
        assertTrue(servers.completeOidc("grimmory://oauth2-callback?code=c&state=forged"))
        assertEquals(OidcOutcome.Failed(OidcProblem.Expired), servers.oidcOutcome.value)
        assertNull(stores.tokens)
    }

    @Test
    fun aSignInIsUsedOnlyOnce() {
        val servers = servers(both())
        val state = servers.beginOidc(config).queryParameter("state")
        servers.completeOidc("grimmory://oauth2-callback?code=c&state=$state")
        servers.completeOidc("grimmory://oauth2-callback?code=c&state=$state")
        assertEquals(OidcOutcome.Failed(OidcProblem.Expired), servers.oidcOutcome.value)
    }

    @Test
    fun renewingOneAccountDoesNotAcceptAnother() {
        val servers = servers(both())
        val state = servers.beginOidc(config, expectUser = "someone-else").queryParameter("state")
        servers.completeOidc("grimmory://oauth2-callback?code=c&state=$state")
        assertEquals(OidcOutcome.Failed(OidcProblem.WrongUser), servers.oidcOutcome.value)
        assertNull(stores.tokens)
    }

    @Test
    fun renewingTheRightAccountLeavesNothingForAScreenToDo() {
        val servers = servers(both())
        val state = servers.beginOidc(config, expectUser = "nacho").queryParameter("state")
        servers.completeOidc("grimmory://oauth2-callback?code=c&state=$state")
        assertNull(servers.oidcOutcome.value)
        assertNotNull(stores.tokens)
    }

    @Test
    fun aServerWithoutSingleSignOnSaysSo() {
        val servers = servers(FakeServer { reply("""{"oidcEnabled":false}""") })
        val failure = runCatching { servers.beginOidc(config) }.exceptionOrNull() as OidcException
        assertEquals(OidcProblem.NotEnabled, failure.problem)
    }

    @Test
    fun otherAddressesAreLeftAlone() {
        assertFalse(servers(both()).completeOidc("https://example.com"))
    }
}
