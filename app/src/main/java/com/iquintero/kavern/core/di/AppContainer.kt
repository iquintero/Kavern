package com.iquintero.kavern.core.di

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Debug
import com.iquintero.kavern.core.logging.LoggingManager
import com.iquintero.kavern.core.network.NetworkMonitor
import com.iquintero.kavern.core.network.ServerConnectivity
import com.iquintero.kavern.core.network.ServerReachability
import com.iquintero.kavern.core.notification.AppNotificationManager
import com.iquintero.kavern.core.storage.AppPreferences
import com.iquintero.kavern.core.storage.KavitaProfile
import com.iquintero.kavern.core.storage.KavitaSession
import com.iquintero.kavern.core.storage.SecureStorage
import com.iquintero.kavern.core.storage.ServerConfig
import com.iquintero.kavern.core.sync.ProgressSyncWorker
import com.iquintero.kavern.core.util.runCatchingCancellable
import com.iquintero.kavern.data.api.KavitaApis
import com.iquintero.kavern.data.download.DownloadManagerV2
import com.iquintero.kavern.data.download.DownloadPaths
import com.iquintero.kavern.data.grimmory.GrimmoryServers
import com.iquintero.kavern.data.grimmory.SecureGrimmoryTokenStore
import com.iquintero.kavern.data.grimmory.forServer
import com.iquintero.kavern.data.local.db.KavernDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap

/**
 * Everything the app shares while it runs, built once and handed to whatever needs it: the connection to the network and the
 * server, the clients for both kinds of server, and the databases. What belongs to one signed-in account is a
 * [SessionContainer], which this makes.
 *
 * Screens get theirs through the composition and the code that runs without a screen (the sync and download jobs) through
 * [from]. Anything else is given what it needs when it is made, so that it can be made with something else in a test.
 */
class AppContainer private constructor(
    context: Context,
) {
    val appContext: Context = context.applicationContext

    /** The settings, for whichever account is signed in. */
    val preferences = AppPreferences(appContext) { url, user -> grimmory.forget(url, user) }

    init {
        LoggingManager.init(appContext)
        // Migrate legacy API key storage into encrypted prefs.
        runCatchingCancellable { runBlocking { preferences.migrateSensitiveIfNeeded() } }
        AppNotificationManager.init(appContext)
    }

    val network = NetworkMonitor(appContext, preferences)
    val reachability = ServerReachability()

    /** Whether the server can be used right now: the one answer the lists, the reader and the icon all go by. */
    val connectivity = ServerConnectivity(network.status, reachability)
    val kavitaApis = KavitaApis(reachability)
    internal val grimmory: GrimmoryServers

    init {
        val secure = SecureStorage(appContext)
        grimmory =
            GrimmoryServers(
                connectivity = connectivity,
                storage = appContext.filesDir.resolve("grimmory"),
                cache = appContext.cacheDir.resolve("grimmory"),
                tokenStores = { url, user, dropPassword -> SecureGrimmoryTokenStore(secure, url, user, dropPassword) },
                passwordDropped = { url, user -> runBlocking { preferences.dropGrimmoryPassword(url, user) } },
            )
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val databases = ConcurrentHashMap<KavitaProfile, KavernDatabase>()
    private val sessions = ConcurrentHashMap<KavitaSession, SessionContainer>()

    /** The database of an account. One is kept for each, since each one open is a file, a connection pool and a set of caches. */
    fun database(profile: KavitaProfile): KavernDatabase = databases.getOrPut(profile) { KavernDatabase.open(appContext, profile) }

    /** What belongs to the account in [session], made once and handed out again for as long as the account stays the same. */
    fun session(session: KavitaSession): SessionContainer =
        sessions.getOrPut(session) {
            // An account whose settings changed is a new session; the ones before it are of no use any more.
            sessions.keys.filter { it.profile == session.profile }.forEach { sessions.remove(it) }
            SessionContainer(this, session)
        }

    /** The account that is signed in now. */
    suspend fun activeSession(): SessionContainer = session(preferences.activeSessionFlow.first())

    /** Calls to [server]: a Kavita server as it is, a Grimmory server through its sign-in. */
    internal fun callsFor(
        client: OkHttpClient,
        server: ServerConfig,
    ): Call.Factory = client.forServer(server, grimmory)

    /** The browser has sent the user back from a single sign-on at a Grimmory server; what came of it is in [GrimmoryServers.oidcOutcome]. */
    fun onSignInCallback(address: String) {
        scope.launch(Dispatchers.IO) { runCatchingCancellable { grimmory.completeOidc(address) } }
    }

    /** Brings back the one-off jobs that wait for the app to be in front, e.g. sending reading progress. */
    fun onResume() {
        scope.launch {
            val session = preferences.activeSessionFlow.first()
            if (session.config.isConfigured) ProgressSyncWorker.enqueue(appContext, session.profile, network, retryNow = true)
        }
    }

    init {
        startJobs()
    }

    private fun startJobs() {
        val isDebuggable = (appContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        LoggingManager.setErrorsEnabled(true)
        // Log uncaught exceptions to file/logcat for post-mortem debugging.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            LoggingManager.e("Uncaught", "Thread=${thread.name}", error)
            previous?.uncaughtException(thread, error)
        }
        preferences.configFlow
            .onEach { config ->
                val host =
                    kotlin
                        .runCatching {
                            val raw = config.serverUrl
                            val parsed = java.net.URI(if (raw.startsWith("http")) raw else "https://$raw")
                            parsed.host ?: raw
                        }.getOrDefault("")
                LoggingManager.updateHostMask(host)
            }.launchIn(scope)
        preferences.verboseLoggingFlow
            .onEach { enabled -> LoggingManager.setEnabled(enabled || (isDebuggable && Debug.isDebuggerConnected())) }
            .launchIn(scope)
        // A different connection (e.g. mobile data to home wifi) may reach the server again, so the old verdict is dropped.
        network.status
            .map { it.connectionType }
            .distinctUntilChanged()
            .onEach { reachability.reset() }
            .launchIn(scope)
        combine(network.status, preferences.activeSessionFlow, ::Pair)
            .onEach { (status, session) ->
                if (LoggingManager.isDebugEnabled()) {
                    LoggingManager.d(
                        "NetworkMonitor",
                        "online=${status.isOnline} allowed=${status.isOnlineAllowed} type=${status.connectionType} " +
                            "metered=${status.isMetered} roaming=${status.isRoaming} offlineMode=${status.offlineMode}",
                    )
                }
                if (status.isOnlineAllowed && session.config.isConfigured) {
                    // The network changed, e.g. back on the home wifi: do not wait out a retry delay.
                    ProgressSyncWorker.enqueue(appContext, session.profile, network, retryNow = true)
                    if (database(session.profile).downloadV2Dao().hasUnfinishedJobs()) {
                        DownloadManagerV2.enqueueWorker(session(session).preferences, network)
                    }
                }
            }.launchIn(scope)
        // Reading done while the server could not be reached (e.g. away from the home network) is sent as soon as
        // the server answers again, without waiting for a retry delay.
        reachability.recovered
            .onEach {
                val session = preferences.activeSessionFlow.first()
                if (session.config.isConfigured) ProgressSyncWorker.enqueue(appContext, session.profile, network, retryNow = true)
            }.launchIn(scope)
        scope.launch(Dispatchers.IO) {
            val tempDir = DownloadPaths.pdfTempDir(appContext)
            if (tempDir.exists()) {
                tempDir.deleteRecursively()
                if (LoggingManager.isDebugEnabled()) {
                    LoggingManager.d("PdfReader", "Cleared temp PDF cache on startup: ${tempDir.absolutePath}")
                }
            }
        }
    }

    companion object {
        @Volatile
        private var instance: AppContainer? = null

        /** The container of this process, made on first use. For code that starts without a screen; screens are handed theirs. */
        fun from(context: Context): AppContainer =
            instance ?: synchronized(this) {
                instance ?: AppContainer(context).also { instance = it }
            }
    }
}
