package com.iquintero.kavern.core.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one answer to "can the server be used?". The lists, the reader, the library and the cloud icon all go by it, so what it
 * says in each situation is fixed here.
 */
class ServerConnectivityTest {
    private var now = 1_000_000L
    private val scope = CoroutineScope(Job())
    private val network = MutableStateFlow(networkStatus())
    private val reachability = ServerReachability(clock = { now }, scope = scope)
    private val connectivity = ServerConnectivity(network, reachability)

    @After
    fun cleanUp() = scope.cancel()

    @Test
    fun `a server that has not been tried yet is used`() {
        assertEquals(ServerConnection.Unknown, connectivity.current())
        assertTrue(connectivity.canUseServer())
    }

    @Test
    fun `a server being checked, or known to answer, is used`() {
        reachability.markReachable()
        assertEquals(ServerConnection.Connected, connectivity.current())
        assertTrue(connectivity.canUseServer())
    }

    @Test
    fun `the user's offline mode means no server, whatever else is true`() {
        reachability.markReachable()
        network.value = networkStatus(offlineMode = true)
        assertEquals(ServerConnection.OfflineMode, connectivity.current())
        assertFalse(connectivity.canUseServer())
    }

    @Test
    fun `no network means no server`() {
        network.value = networkStatus(online = false)
        assertEquals(ServerConnection.NoNetwork, connectivity.current())
        assertFalse(connectivity.canUseServer())
    }

    @Test
    fun `a server that stopped answering is not used until it may have come back`() {
        reachability.markUnreachable()
        assertEquals(ServerConnection.ServerUnreachable, connectivity.current())
        assertFalse(connectivity.canUseServer())
        now += ServerReachability.COOLDOWN_MS
        assertTrue("it is tried again once the wait is over", connectivity.canUseServer())
    }

    @Test
    fun `an answer from the server ends the wait at once`() {
        reachability.markUnreachable()
        reachability.markReachable()
        assertEquals(ServerConnection.Connected, connectivity.current())
    }

    @Test
    fun `no network and offline mode are reported before an unreachable server`() {
        reachability.markUnreachable()
        network.value = networkStatus(online = false)
        assertEquals(ServerConnection.NoNetwork, connectivity.current())
        network.value = networkStatus(offlineMode = true)
        assertEquals(ServerConnection.OfflineMode, connectivity.current())
    }

    @Test
    fun `work that waits and retries by itself only needs the device, not a server that was briefly out of reach`() {
        reachability.markUnreachable()
        assertTrue(connectivity.deviceOnline())
        network.value = networkStatus(online = false)
        assertFalse(connectivity.deviceOnline())
        network.value = networkStatus(offlineMode = true)
        assertFalse(connectivity.deviceOnline())
    }

    @Test
    fun `it agrees with the two checks it replaced in every situation`() {
        for (situation in 0 until SITUATIONS) {
            val online = situation and 1 != 0
            val offlineMode = situation and 2 != 0
            val unreachable = situation and 4 != 0
            val verified = situation and 8 != 0
            val checking = situation and 16 != 0
            val status = networkStatus(online = online, offlineMode = offlineMode)
            val before = status.isOnlineAllowed && !unreachable
            val after = !connectionOf(status, unreachable, verified, checking).isUnavailable
            assertEquals("online=$online offline=$offlineMode unreachable=$unreachable", before, after)
        }
    }

    @Test
    fun `what is shown changes as the link does`() {
        val seen = mutableListOf<ServerConnection>()
        val job = scope.launch(Dispatchers.Unconfined) { connectivity.state.collect { seen += it } }
        reachability.markReachable()
        network.value = networkStatus(online = false)
        network.value = networkStatus()
        reachability.markUnreachable()
        reachability.reset()
        job.cancel()
        assertEquals(
            listOf(
                ServerConnection.Unknown,
                ServerConnection.Connected,
                ServerConnection.NoNetwork,
                ServerConnection.Connected,
                ServerConnection.ServerUnreachable,
                ServerConnection.Unknown,
            ),
            seen,
        )
    }

    @Test
    fun `a change that does not change the link is not reported again`() {
        val seen = mutableListOf<ServerConnection>()
        val job = scope.launch(Dispatchers.Unconfined) { connectivity.state.collect { seen += it } }
        network.value = networkStatus(type = ConnectionType.Cellular)
        network.value = networkStatus(type = ConnectionType.Wifi)
        job.cancel()
        assertEquals(listOf(ServerConnection.Unknown), seen)
    }

    @Test
    fun `a server not heard from yet is only waited for a short while`() =
        runTest {
            val answer = connectivity.askServer { delay(60_000).let { "late" } }
            assertEquals(null, answer)
            assertEquals(ServerConnectivity.UNCONFIRMED_WAIT_MS, currentTime)
        }

    @Test
    fun `a server that answers in time is heard even before it is confirmed`() =
        runTest {
            assertEquals("hello", connectivity.askServer { delay(100).let { "hello" } })
            reachability.reset()
            assertEquals("hello", connectivity.askServer { "hello" })
        }

    @Test
    fun `a server that is confirmed is waited for as long as the call takes`() =
        runTest {
            reachability.markReachable()
            val answer = connectivity.askServer { delay(60_000).let { "slow but there" } }
            assertEquals("slow but there", answer)
            assertEquals(60_000L, currentTime)
        }

    @Test
    fun `a server that was marked unreachable and is tried again is not waited for long either`() =
        runTest {
            reachability.markUnreachable()
            now += ServerReachability.COOLDOWN_MS
            assertEquals(null, connectivity.askServer { delay(60_000).let { "late" } })
            assertEquals(ServerConnectivity.UNCONFIRMED_WAIT_MS, currentTime)
        }

    @Test
    fun `a call that blocks its thread is given up on without waiting for the thread`() =
        runTest {
            val release = java.util.concurrent.CountDownLatch(1)
            val answer = connectivity.askServerBlocking(scope) { release.await(30, java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals(null, answer)
            assertEquals(ServerConnectivity.UNCONFIRMED_WAIT_MS, currentTime)
            release.countDown()
        }

    @Test
    fun `a blocking call that answers null is told from one that did not answer`() =
        runTest {
            reachability.markReachable()
            val answer = connectivity.askServerBlocking(scope) { null }
            assertEquals(true, answer != null)
            assertEquals(null, answer?.value)
        }

    @Test
    fun `a blocking call that fails fails the caller as it always did`() =
        runTest {
            reachability.markReachable()
            val failure = runCatching { connectivity.askServerBlocking(scope) { throw java.io.IOException("refused") } }.exceptionOrNull()
            assertEquals("refused", failure?.message)
        }

    private companion object {
        /** Every way the five things it goes by can be, as the bits of a number. */
        const val SITUATIONS = 32
    }
}
