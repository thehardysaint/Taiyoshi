package app.taiyoshi.di

import android.content.Context
import app.taiyoshi.core.common.Clock
import app.taiyoshi.core.common.DefaultAppDispatchers
import app.taiyoshi.core.common.Logger
import app.taiyoshi.core.database.TaiyoshiDatabase
import app.taiyoshi.core.network.HttpTransport
import app.taiyoshi.core.preferences.UserPreferences
import app.taiyoshi.data.creator.ProjectStore
import app.taiyoshi.data.discovery.PackageManagerExtensionDiscovery
import app.taiyoshi.data.fetch.NetworkIndexFetcher
import app.taiyoshi.data.install.UpdateInstallCoordinator
import app.taiyoshi.data.store.RoomRepositoryStore
import app.taiyoshi.domain.compatibility.CompatibilityRegistry
import app.taiyoshi.domain.creator.ProjectStorage
import app.taiyoshi.domain.extensions.InstalledExtensionDiscovery
import app.taiyoshi.domain.repositories.BackgroundRefreshScheduler
import app.taiyoshi.domain.repositories.RepositoryManager
import app.taiyoshi.domain.repositories.RepositoryStore
import app.taiyoshi.domain.updates.UpdateInstaller
import app.taiyoshi.domain.updates.UpdatePlanner

/**
 * Manual dependency container (no DI framework on purpose — the graph
 * is small, explicit, and trivially overridable in tests).
 *
 * Construction order matters: low-level core objects first, then data
 * implementations, then domain services built on top of them.
 */
class AppContainer(
    context: Context,
    val logger: Logger,
    val backgroundScheduler: BackgroundRefreshScheduler,
) {
    private val appContext = context.applicationContext

    // Core
    val dispatchers = DefaultAppDispatchers
    val clock: Clock = Clock.System
    val preferences = UserPreferences(appContext)
    val database: TaiyoshiDatabase = TaiyoshiDatabase.get(appContext)
    val transport = HttpTransport()

    // Data implementations
    val repositoryStore: RepositoryStore =
        RoomRepositoryStore(database.repositoryDao(), database.cachedExtensionDao())
    val discovery: InstalledExtensionDiscovery = PackageManagerExtensionDiscovery(appContext)
    val installer: UpdateInstaller = UpdateInstallCoordinator(appContext, transport)
    val projectStorage: ProjectStorage = ProjectStore(appContext)
    val readerSelection: app.taiyoshi.domain.extensions.ReaderSelection =
        app.taiyoshi.data.prefs.DatastoreReaderSelection(preferences)

    // Domain services
    val repositoryManager = RepositoryManager(
        store = repositoryStore,
        fetcher = NetworkIndexFetcher(transport),
        clock = clock,
    )
    val compatibilityRegistry = CompatibilityRegistry()
    val updatePlanner = UpdatePlanner(compatibilityRegistry)

    fun close() {
        database.close()
    }
}
