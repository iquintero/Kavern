package com.iquintero.kavern.core.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withTimeoutOrNull

/** What the app currently knows about its link to the server. */
enum class ServerConnection {
    Connected,
    Checking,
    Unknown,
    OfflineMode,
    NoNetwork,
    ServerUnreachable,
    ;

    /** True when the server cannot be used, so only downloaded content is available. */
    val isUnavailable: Boolean
        get() = this == OfflineMode || this == NoNetwork || this == ServerUnreachable
}

/**
 * The one answer to "can the server be used right now?", from the three things that decide it: the user's offline mode, the
 * device's network, and whether the server has been answering. Everything that must not wait for a connection that is not
 * there (lists, the reader, the library) asks this, so they all agree with each other and with the cloud icon.
 *
 * A server that has not been tried yet counts as usable: the answer is only no when there is a reason for it.
 */
class ServerConnectivity(
    private val network: StateFlow<NetworkStatus>,
    val reachability: ServerReachability,
) {
    /** The link as it is now. */
    fun current(): ServerConnection = connectionOf(network.value, reachability.isUnreachable(), reachability.verified.value, reachability.checking.value)

    /** The link as it changes, for anything that shows it or reacts to it. */
    val state: Flow<ServerConnection> =
        combine(network, reachability.unreachable, reachability.verified, reachability.checking, ::connectionOf).distinctUntilChanged()

    /** Whether to ask the server, or to go on with what is on the device. */
    fun canUseServer(): Boolean = !current().isUnavailable

    /**
     * Whether the device may use the network at all, for work that has its own way of waiting and retrying (downloads, the
     * progress sync) and should not be held back by a server that was only briefly out of reach.
     */
    fun deviceOnline(): Boolean = network.value.isOnlineAllowed

    /** Whether the server has answered and not failed since, so there is no doubt about it. */
    fun isConfirmed(): Boolean = current() == ServerConnection.Connected && reachability.isConfirmed()

    /**
     * Asks the server through [call], but without letting a server that was never heard from hold things up: while the link is
     * not confirmed (the app has just started, or the network changed, and the check has no verdict yet) the answer is only
     * waited for [UNCONFIRMED_WAIT_MS]. Once the server has answered the call runs as it always did. Null means no answer came
     * in time, so the caller goes on with what is on the device, which is what it would do offline.
     */
    suspend fun <T : Any> askServer(call: suspend () -> T): T? = if (isConfirmed()) call() else withTimeoutOrNull(UNCONFIRMED_WAIT_MS) { call() }

    /**
     * [askServer] for a call that blocks its thread and cannot be stopped from outside, as a plain HTTP call cannot. The call is
     * run on [scope] and only waited for, so that giving up on it frees the caller at once; the call itself ends by its own
     * timeout and its result is dropped. The answer is wrapped so that a call that gives null is told from one that did not answer.
     */
    suspend fun <T> askServerBlocking(
        scope: CoroutineScope,
        call: () -> T,
    ): ServerAnswer<T>? = askServer { scope.async { ServerAnswer(call()) }.await() }

    companion object {
        const val UNCONFIRMED_WAIT_MS = 2_500L
    }
}

/** What the server answered, kept apart from "it did not answer in time". */
class ServerAnswer<out T>(
    val value: T,
)

internal fun connectionOf(
    network: NetworkStatus,
    unreachable: Boolean,
    verified: Boolean,
    checking: Boolean,
): ServerConnection =
    when {
        network.offlineMode -> ServerConnection.OfflineMode
        !network.isOnline -> ServerConnection.NoNetwork
        unreachable -> ServerConnection.ServerUnreachable
        verified -> ServerConnection.Connected
        checking -> ServerConnection.Checking
        else -> ServerConnection.Unknown
    }
