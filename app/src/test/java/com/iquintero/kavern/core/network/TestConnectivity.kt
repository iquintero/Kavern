package com.iquintero.kavern.core.network

import kotlinx.coroutines.flow.MutableStateFlow

/** A network that is up, for tests that need a connectivity but are not about it. */
internal fun networkStatus(
    online: Boolean = true,
    offlineMode: Boolean = false,
    type: ConnectionType = if (online) ConnectionType.Wifi else ConnectionType.None,
) = NetworkStatus(isOnline = online, connectionType = type, isMetered = false, isRoaming = false, offlineMode = offlineMode)

/** A connectivity over a network the test controls and a reachability it can look at. */
internal fun testConnectivity(
    network: MutableStateFlow<NetworkStatus> = MutableStateFlow(networkStatus()),
    reachability: ServerReachability = ServerReachability(),
) = ServerConnectivity(network, reachability)
