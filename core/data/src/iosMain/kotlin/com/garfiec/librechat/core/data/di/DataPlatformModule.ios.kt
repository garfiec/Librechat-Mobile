package com.garfiec.librechat.core.data.di

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.garfiec.librechat.core.common.ChannelPolicy
import com.garfiec.librechat.core.common.di.KoinQualifiers
import com.garfiec.librechat.core.data.datastore.CommonTokenDataStore
import com.garfiec.librechat.core.data.datastore.IosTokenDataStore
import com.garfiec.librechat.core.data.datastore.PreferenceMigrationRunner
import com.garfiec.librechat.core.data.datastore.SecureValueStore
import com.garfiec.librechat.core.data.datastore.iosAppSupportDirectory
import com.garfiec.librechat.core.data.datastore.iosDataStoreDirectory
import com.garfiec.librechat.core.data.datastore.iosDataStorePath
import com.garfiec.librechat.core.data.datastore.iosDatabasePath
import com.garfiec.librechat.core.data.db.LibreChatDatabase
import com.garfiec.librechat.core.data.db.migration.MIGRATION_3_4
import com.garfiec.librechat.core.data.db.migration.MIGRATION_4_5
import com.garfiec.librechat.core.data.gate.IosLoopbackReceiver
import com.garfiec.librechat.core.data.gate.IosSystemAuthBrowser
import com.garfiec.librechat.core.data.gate.LoopbackReceiverFactory
import com.garfiec.librechat.core.data.gate.SystemAuthBrowser
import com.garfiec.librechat.core.data.pdf.PdfKitPdfNormalizer
import com.garfiec.librechat.core.data.pdf.PdfNormalizer
import com.garfiec.librechat.core.data.prefetch.AttachmentWarmer
import com.garfiec.librechat.core.data.prefetch.IosPrefetchScheduler
import com.garfiec.librechat.core.data.prefetch.NoopAttachmentWarmer
import com.garfiec.librechat.core.data.prefetch.PrefetchScheduler
import com.garfiec.librechat.core.data.repository.ArtifactDataStores
import com.garfiec.librechat.core.data.repository.CommonSessionCacheCleaner
import com.garfiec.librechat.core.data.repository.IosSwitchCacheCleaner
import com.garfiec.librechat.core.data.repository.SessionCacheCleaner
import com.garfiec.librechat.core.data.repository.SwitchCacheCleaner
import com.garfiec.librechat.core.data.repository.WebStoreEraser
import com.garfiec.librechat.core.data.update.AppInstallSource
import com.garfiec.librechat.core.data.update.AppUpdateRepository
import com.garfiec.librechat.core.data.update.AppUpdateRepositoryImpl
import com.garfiec.librechat.core.data.update.NoopAppInstallSource
import com.garfiec.librechat.core.network.client.RefreshCookieCredentials
import com.garfiec.librechat.core.network.client.TokenManager
import io.ktor.client.HttpClient
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import okio.Path.Companion.toPath
import org.koin.core.module.Module
import org.koin.dsl.bind
import org.koin.dsl.binds
import org.koin.dsl.module
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask

@OptIn(ExperimentalForeignApi::class)
private fun ensureDirectoryExists(path: String) {
    NSFileManager.defaultManager.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
}

actual val dataPlatformModule: Module = module {

    single<AttachmentWarmer> { NoopAttachmentWarmer() }
    single<SystemAuthBrowser> { IosSystemAuthBrowser() }
    single {
        val io = get<CoroutineDispatcher>(KoinQualifiers.IO)
        LoopbackReceiverFactory { IosLoopbackReceiver(io) }
    }
    single<PrefetchScheduler> { IosPrefetchScheduler() }
    single<PdfNormalizer> { PdfKitPdfNormalizer() }
    single<AppInstallSource> { NoopAppInstallSource() }
    single<AppUpdateRepository> {
        // iOS has no self-update path on any channel; the open-source IPA still offers release notes.
        AppUpdateRepositoryImpl(
            isSupported = false,
            releaseNotesSupported = get<ChannelPolicy>().releaseNotes,
            api = get(),
            store = get(),
            appInfo = get(),
        )
    }

    // --- Database ---
    single {
        val dbDir = iosAppSupportDirectory()
        ensureDirectoryExists(dbDir)
        Room.databaseBuilder<LibreChatDatabase>(name = iosDatabasePath())
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .addMigrations(MIGRATION_3_4, MIGRATION_4_5)
            .build()
    }

    // --- DataStore ---
    single<DataStore<Preferences>> {
        val datastoreDir = iosDataStoreDirectory()
        ensureDirectoryExists(datastoreDir)
        val path = iosDataStorePath()
        PreferenceDataStoreFactory.createWithPath(
            corruptionHandler = settingsCorruptionHandler(),
            migrations = listOf(PreferenceMigrationRunner(get())),
            produceFile = { path.toPath() },
        )
    }

    // --- Token Storage ---
    single {
        IosTokenDataStore(
            refreshClient = lazy(LazyThreadSafetyMode.NONE) { get<HttpClient>(KoinQualifiers.Refresh) },
            ioDispatcher = get(KoinQualifiers.IO),
        )
        // Bound as CommonTokenDataStore too: TokenCacheWarmer needs warmTokenCache(), which is
        // deliberately not part of the TokenManager contract.
    } binds arrayOf(
        TokenManager::class,
        // The refresh-cookie seam (ImageCookiePlugin, logout): per-account refresh-token reads, kept off
        // TokenManager so the six fakes that implement it don't gain a second credential.
        RefreshCookieCredentials::class,
        CommonTokenDataStore::class,
        SecureValueStore::class,
    )

    // --- Session Cache Cleaner ---
    single<SessionCacheCleaner> {
        CommonSessionCacheCleaner(
            cacheRoot = {
                @OptIn(ExperimentalForeignApi::class)
                val cachePath = NSSearchPathForDirectoriesInDomains(
                    NSCachesDirectory,
                    NSUserDomainMask,
                    true,
                ).firstOrNull() as? String ?: error("Unable to resolve NSCachesDirectory")
                cachePath
            },
        )
    }

    // --- Switch Cache Cleaner (account switch, non-partitionable caches) ---
    single { ArtifactDataStores() } bind WebStoreEraser::class
    single<SwitchCacheCleaner> { IosSwitchCacheCleaner(webStores = get()) }
}
