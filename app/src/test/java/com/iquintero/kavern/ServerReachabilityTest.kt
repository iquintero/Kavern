package com.iquintero.kavern

import com.iquintero.kavern.core.network.KavitaApis
import com.iquintero.kavern.core.network.ServerReachability
import com.iquintero.kavern.core.storage.KavitaConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ServerReachabilityTest {
    private var now = 1_000_000L
    private val scope = CoroutineScope(SupervisorJob())
    private lateinit var reachability: ServerReachability

    @Before
    fun setUp() {
        reachability = ServerReachability(clock = { now }, scope = scope)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun client(respond: (Interceptor.Chain) -> Response) = OkHttpClient.Builder().addInterceptor(respond).build()

    private fun reply(
        chain: Interceptor.Chain,
        code: Int,
    ) = Response
        .Builder()
        .request(chain.request())
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("test")
        .body("".toResponseBody())
        .build()

    @Test
    fun theServerAnsweringAgainAfterAFailureIsAnnouncedOnce() =
        runBlocking {
            val announced = mutableListOf<Unit>()
            val job = launch(Dispatchers.Unconfined) { reachability.recovered.collect { announced += it } }
            reachability.markReachable()
            assertEquals("an answer with no failure before it is nothing to announce", 0, announced.size)
            reachability.markUnreachable()
            reachability.markReachable()
            reachability.markReachable()
            assertEquals(1, announced.size)
            job.cancel()
        }

    @Test
    fun probeMarksTheServerReachableOnAnyHealthyAnswer() {
        reachability.markUnreachable()
        runBlocking { reachability.probe(client { reply(it, 200) }, "https://kavita.example") }
        assertFalse(reachability.isUnreachable())
        assertTrue(reachability.verified.value)
    }

    @Test
    fun probeMarksTheServerUnreachableWhenTheCallTimesOut() {
        runBlocking {
            reachability.probe(client { throw InterruptedIOException("timeout") }, "https://kavita.example")
        }
        assertTrue(reachability.isUnreachable())
        assertTrue(reachability.verified.value)
    }

    @Test
    fun probeMarksTheServerUnreachableOnAProxyErrorPage() {
        runBlocking { reachability.probe(client { reply(it, 502) }, "https://kavita.example") }
        assertTrue(reachability.isUnreachable())
    }

    @Test
    fun startsReachable() {
        assertFalse(reachability.isUnreachable())
    }

    @Test
    fun unreachableUntilTheCooldownEnds() {
        reachability.markUnreachable()
        assertTrue(reachability.isUnreachable())
        now += ServerReachability.COOLDOWN_MS - 1
        assertTrue(reachability.isUnreachable())
        now += 1
        assertFalse(reachability.isUnreachable())
    }

    @Test
    fun aSuccessfulCallClearsTheMark() {
        reachability.markUnreachable()
        reachability.markReachable()
        assertFalse(reachability.isUnreachable())
    }

    @Test
    fun resetClearsTheMarkWhenTheNetworkChanges() {
        reachability.markUnreachable()
        reachability.reset()
        assertFalse(reachability.isUnreachable())
    }

    @Test
    fun theObservableStateFollowsTheMark() {
        assertFalse(reachability.unreachable.value)
        reachability.markUnreachable()
        assertTrue(reachability.unreachable.value)
        reachability.markReachable()
        assertFalse(reachability.unreachable.value)
        reachability.markUnreachable()
        reachability.reset()
        assertFalse(reachability.unreachable.value)
    }

    @Test
    fun aNewFailureRestartsTheCooldown() {
        reachability.markUnreachable()
        now += ServerReachability.COOLDOWN_MS - 10
        reachability.markUnreachable()
        now += ServerReachability.COOLDOWN_MS - 10
        assertTrue(reachability.isUnreachable())
    }

    @Test
    fun connectFailuresCountAsUnreachable() {
        assertTrue(ServerReachability.isConnectFailure(ConnectException("Connection refused")))
        assertTrue(ServerReachability.isConnectFailure(UnknownHostException("kavita.home")))
        assertTrue(ServerReachability.isConnectFailure(NoRouteToHostException("No route to host")))
        assertTrue(
            ServerReachability.isConnectFailure(
                SocketTimeoutException("failed to connect to /192.168.1.10 (port 5000) after 8000ms"),
            ),
        )
    }

    @Test
    fun aRefusedConnectionMarksTheServerUnreachableQuickly() {
        val api =
            KavitaApis(reachability).createAuthenticated(
                KavitaConfig(serverUrl = "http://127.0.0.1:1", apiKey = "key", imageApiKey = "key", userId = 1),
            )
        val started = System.nanoTime()
        val failed = runCatching { runBlocking { api.getBookInfo(1) } }.isFailure
        val seconds = (System.nanoTime() - started) / 1_000_000_000.0
        assertTrue(failed)
        assertTrue("expected a fast failure but took $seconds s", seconds < 5)
        assertTrue(reachability.isUnreachable())
    }

    @Test
    fun slowResponsesAndOtherErrorsDoNotCountAsUnreachable() {
        assertFalse(ServerReachability.isConnectFailure(SocketTimeoutException("timeout")))
        assertFalse(ServerReachability.isConnectFailure(SocketTimeoutException("Read timed out")))
        assertFalse(ServerReachability.isConnectFailure(IOException("Canceled")))
    }
}
