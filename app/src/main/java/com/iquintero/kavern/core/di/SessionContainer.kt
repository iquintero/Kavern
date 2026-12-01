package com.iquintero.kavern.core.di

import com.iquintero.kavern.core.network.NetworkMonitor
import com.iquintero.kavern.core.network.ServerConnectivity
import com.iquintero.kavern.core.storage.AppPreferences
import com.iquintero.kavern.core.storage.GrimmoryConfig
import com.iquintero.kavern.core.storage.KavitaProfile
import com.iquintero.kavern.core.storage.KavitaSession
import com.iquintero.kavern.core.storage.ServerConfig
import com.iquintero.kavern.core.storage.toServer
import com.iquintero.kavern.data.api.KavitaApis
import com.iquintero.kavern.data.cache.CacheManager
import com.iquintero.kavern.data.cache.CacheManagerImpl
import com.iquintero.kavern.data.download.DownloadManagerV2
import com.iquintero.kavern.data.download.DownloadStorageManager
import com.iquintero.kavern.data.download.DownloadStrategyV2
import com.iquintero.kavern.data.download.strategies.ChapterImageArchiveDownloadStrategyV2
import com.iquintero.kavern.data.download.strategies.DownloadApiStrategyV2
import com.iquintero.kavern.data.download.strategies.EpubDownloadStrategyV2
import com.iquintero.kavern.data.download.strategies.GrimmoryComicDownloadStrategy
import com.iquintero.kavern.data.download.strategies.GrimmoryPdfDownloadStrategy
import com.iquintero.kavern.data.download.strategies.PdfDownloadStrategyV2
import com.iquintero.kavern.data.grimmory.GrimmoryBooks
import com.iquintero.kavern.data.grimmory.GrimmoryDownloads
import com.iquintero.kavern.data.grimmory.GrimmoryReaderRepository
import com.iquintero.kavern.data.local.db.KavernDatabase
import com.iquintero.kavern.data.repository.AuthRepositoryImpl
import com.iquintero.kavern.data.repository.BrowseMetadataRepository
import com.iquintero.kavern.data.repository.CollectionsRepositoryImpl
import com.iquintero.kavern.data.repository.DownloadsRepositoryImpl
import com.iquintero.kavern.data.repository.HistoryRepository
import com.iquintero.kavern.data.repository.LibraryRepositoryImpl
import com.iquintero.kavern.data.repository.PersonRepositoryImpl
import com.iquintero.kavern.data.repository.ReaderRepositoryImpl
import com.iquintero.kavern.data.repository.ReadingListRepositoryImpl
import com.iquintero.kavern.data.repository.SeriesDetailRepository
import com.iquintero.kavern.data.repository.SeriesRepositoryImpl
import com.iquintero.kavern.data.repository.StatsRepository
import com.iquintero.kavern.data.repository.VolumeRepository
import com.iquintero.kavern.domain.repository.AuthRepository
import com.iquintero.kavern.domain.repository.CollectionsRepository
import com.iquintero.kavern.domain.repository.DownloadsRepository
import com.iquintero.kavern.domain.repository.LibraryRepository
import com.iquintero.kavern.domain.repository.PersonRepository
import com.iquintero.kavern.domain.repository.ReaderRepository
import com.iquintero.kavern.domain.repository.ReadingListRepository
import com.iquintero.kavern.domain.repository.SeriesRepository
import java.io.File

/** The repositories of a Kavita server. A Grimmory server has its own, so these are only made when they are asked for. */
class KavitaRepositories internal constructor(
    val library: LibraryRepository,
    val series: SeriesRepository,
    val collections: CollectionsRepository,
    val readingList: ReadingListRepository,
    val person: PersonRepository,
    val history: HistoryRepository,
    val stats: StatsRepository,
    val browseMetadata: BrowseMetadataRepository,
    val seriesDetail: SeriesDetailRepository,
    val volumes: VolumeRepository,
)

/**
 * What belongs to one signed-in account: its settings, its database and the repositories that read and write them. Made by
 * [AppContainer.session], once for as long as the account stays the same.
 */
class SessionContainer internal constructor(
    val app: AppContainer,
    val session: KavitaSession,
) {
    val profile: KavitaProfile get() = session.profile

    /** The server this account is on, or null before one is set up. */
    val server: ServerConfig? = session.config.toServer()

    /** The settings of this account. */
    val preferences = AppPreferences(app.appContext, session) { url, user -> app.grimmory.forget(url, user) }
    val connectivity: ServerConnectivity get() = app.connectivity
    val network: NetworkMonitor get() = app.network
    val kavitaApis: KavitaApis get() = app.kavitaApis
    val database: KavernDatabase get() = app.database(profile)

    val cacheManager: CacheManager by lazy {
        CacheManagerImpl(
            preferences,
            database.libraryV2Dao(),
            database.seriesDetailV2Dao(),
            File(app.appContext.filesDir, profile.thumbnailFolder),
            app.appContext.getDatabasePath(profile.databaseName),
        )
    }

    val downloadsRepository: DownloadsRepository by lazy { DownloadsRepositoryImpl(database, DownloadStorageManager(app.appContext, preferences)) }

    val authRepository: AuthRepository by lazy { AuthRepositoryImpl(preferences::updateKavitaConfig, kavitaApis, app.grimmory) }

    /** Reads and sends progress for whichever kind of server this is. */
    val readerRepository: ReaderRepository by lazy {
        val database = database
        val server = server
        if (server is GrimmoryConfig) {
            GrimmoryReaderRepository(
                app.appContext,
                preferences,
                database.readerDao(),
                database.downloadV2Dao(),
                app.grimmory.serverFor(server),
                connectivity,
                network,
            )
        } else {
            ReaderRepositoryImpl(
                app.appContext,
                preferences,
                kavitaApis,
                connectivity,
                network,
                database.readerDao(),
                database.downloadV2Dao(),
                cachedSeriesName = { id -> runCatching { database.libraryV2Dao().seriesName(id) }.getOrNull() },
            )
        }
    }

    val kavita: KavitaRepositories by lazy {
        KavitaRepositories(
            library = LibraryRepositoryImpl(preferences, kavitaApis, connectivity),
            series = SeriesRepositoryImpl(preferences, kavitaApis, connectivity, cacheManager),
            collections = CollectionsRepositoryImpl(preferences, kavitaApis, connectivity),
            readingList = ReadingListRepositoryImpl(preferences, kavitaApis, connectivity),
            person = PersonRepositoryImpl(preferences, kavitaApis, connectivity),
            history = HistoryRepository(preferences.kavitaConfigFlow, kavitaApis),
            stats = StatsRepository(preferences.kavitaConfigFlow, kavitaApis),
            browseMetadata = BrowseMetadataRepository(preferences.kavitaConfigFlow, kavitaApis),
            seriesDetail = SeriesDetailRepository(preferences.kavitaConfigFlow, kavitaApis),
            volumes = VolumeRepository(preferences.kavitaConfigFlow, kavitaApis),
        )
    }

    /** How each kind of download is done. A strategy is made once; they read their settings and the connection when they run. */
    private val downloadStrategies: Map<String, DownloadStrategyV2> by lazy {
        val dao = database.downloadV2Dao()
        val context = app.appContext
        listOf(
            EpubDownloadStrategyV2(context, dao, preferences, kavitaApis, connectivity, app.grimmory),
            PdfDownloadStrategyV2(context, dao, preferences, kavitaApis, connectivity),
            GrimmoryPdfDownloadStrategy(context, dao, preferences, connectivity, app.grimmory),
            GrimmoryComicDownloadStrategy(context, dao, preferences, connectivity, app.grimmory),
            DownloadApiStrategyV2(context, dao, preferences, connectivity),
            ChapterImageArchiveDownloadStrategyV2(context, dao, preferences, kavitaApis, connectivity, ChapterImageArchiveDownloadStrategyV2.FORMAT_IMAGE),
            ChapterImageArchiveDownloadStrategyV2(context, dao, preferences, kavitaApis, connectivity, ChapterImageArchiveDownloadStrategyV2.FORMAT_ARCHIVE),
        ).associateBy { it.key }
    }

    /** The strategy that handles [format], or null when none does. */
    fun downloadStrategy(format: String?): DownloadStrategyV2? = downloadStrategies[format]

    /** Queues downloads and schedules the work that does them. */
    val downloads: DownloadManagerV2 by lazy { DownloadManagerV2(preferences, network, downloadStrategies) }

    /** The books of the Grimmory server this account is on. */
    internal fun grimmoryBooks(config: GrimmoryConfig): GrimmoryBooks = GrimmoryBooks(app.grimmory.serverFor(config), config.serverUrl, connectivity)

    internal fun grimmoryDownloads(): GrimmoryDownloads = GrimmoryDownloads(preferences, database, downloads)
}
