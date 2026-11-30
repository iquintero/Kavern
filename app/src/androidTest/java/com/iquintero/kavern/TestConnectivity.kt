package com.iquintero.kavern

import com.iquintero.kavern.core.network.ConnectionType
import com.iquintero.kavern.core.network.NetworkStatus
import com.iquintero.kavern.core.network.ServerConnectivity
import com.iquintero.kavern.core.network.ServerReachability
import com.iquintero.kavern.data.api.KavitaApis
import kotlinx.coroutines.flow.MutableStateFlow

/** A network that is up, for tests that need a connectivity but are not about it. */
internal fun networkStatus(online: Boolean = true) =
    NetworkStatus(
        isOnline = online,
        connectionType = if (online) ConnectionType.Wifi else ConnectionType.None,
        isMetered = false,
        isRoaming = false,
        offlineMode = false,
    )

/** A connectivity over a network the test controls and a reachability it can look at. */
internal fun testConnectivity(
    network: MutableStateFlow<NetworkStatus> = MutableStateFlow(networkStatus()),
    reachability: ServerReachability = ServerReachability(),
) = ServerConnectivity(network, reachability)

/** The Kavita API clients over a connectivity, the way the app makes them. */
internal fun testApis(connectivity: ServerConnectivity = testConnectivity()) = KavitaApis(connectivity.reachability)

/** The Kavita reader over a database, the way the app makes it, with the server as far away as the test says. */
internal fun testReaderRepository(
    context: android.content.Context,
    preferences: com.iquintero.kavern.core.storage.AppPreferences,
    database: com.iquintero.kavern.data.local.db.KavernDatabase,
    connectivity: ServerConnectivity = testConnectivity(),
) = com.iquintero.kavern.data.repository.ReaderRepositoryImpl(
    context,
    preferences,
    testApis(connectivity),
    connectivity,
    com.iquintero.kavern.core.network
        .NetworkMonitor(context, preferences),
    database.readerDao(),
    database.downloadV2Dao(),
)

/** The app's theme, in the container the screens expect to be shown in: the account that is signed in. */
@androidx.compose.runtime.Composable
internal fun TestTheme(
    darkTheme: Boolean,
    dynamicColor: Boolean = false,
    session: com.iquintero.kavern.core.di.SessionContainer? = null,
    content: @androidx.compose.runtime.Composable () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val shown =
        session ?: androidx.compose.runtime.remember {
            kotlinx.coroutines.runBlocking {
                com.iquintero.kavern.core.di.AppContainer
                    .from(context)
                    .activeSession()
            }
        }
    androidx.compose.runtime.CompositionLocalProvider(com.iquintero.kavern.ui.common.LocalSession provides shown) {
        com.iquintero.kavern.ui.theme
            .KavernTheme(darkTheme = darkTheme, dynamicColor = dynamicColor, content = content)
    }
}
