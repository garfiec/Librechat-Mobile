package com.garfiec.librechat.feature.settings.di

import android.app.Application
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import com.garfiec.librechat.core.common.AppInfo
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.data.datastore.AccountRoster
import com.garfiec.librechat.core.data.datastore.ArtifactLibraryConsentStore
import com.garfiec.librechat.core.data.datastore.DateTimePrefsStore
import com.garfiec.librechat.core.data.datastore.McpAppLocationConsentStore
import com.garfiec.librechat.core.data.datastore.PreferenceStore
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.data.datastore.ThemeDataStore
import com.garfiec.librechat.core.data.marketplace.MarketplacePublishControllerFactory
import com.garfiec.librechat.core.data.prefetch.AttachmentWarmer
import com.garfiec.librechat.core.data.prefetch.PrefetchController
import com.garfiec.librechat.core.data.prefetch.PrefetchStatusReporter
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.data.repository.ApiKeyRepository
import com.garfiec.librechat.core.data.repository.ArtifactDraftRepository
import com.garfiec.librechat.core.data.repository.AuthRepository
import com.garfiec.librechat.core.data.repository.BackgroundSignInRepository
import com.garfiec.librechat.core.data.repository.BalanceRepository
import com.garfiec.librechat.core.data.repository.CodeEnvironmentRepository
import com.garfiec.librechat.core.data.repository.CodeMachinesRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.data.repository.EventSetupRepository
import com.garfiec.librechat.core.data.repository.FavoritesRepository
import com.garfiec.librechat.core.data.repository.FileRepository
import com.garfiec.librechat.core.data.repository.InsightsRepository
import com.garfiec.librechat.core.data.repository.IntegrationsRepository
import com.garfiec.librechat.core.data.repository.KeyRepository
import com.garfiec.librechat.core.data.repository.McpOAuthLauncher
import com.garfiec.librechat.core.data.repository.McpRepository
import com.garfiec.librechat.core.data.repository.MemoryRepository
import com.garfiec.librechat.core.data.repository.PasskeyRepository
import com.garfiec.librechat.core.data.repository.PermissionsRepository
import com.garfiec.librechat.core.data.repository.PresetRepository
import com.garfiec.librechat.core.data.repository.PullRequestConnectionRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.SearchCapabilityRepository
import com.garfiec.librechat.core.data.repository.ServerRepository
import com.garfiec.librechat.core.data.repository.ShareRepository
import com.garfiec.librechat.core.data.repository.SpeechRepository
import com.garfiec.librechat.core.data.repository.UsageRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.data.share.ShareLinkControllerFactory
import com.garfiec.librechat.core.data.update.AppInstallSource
import com.garfiec.librechat.core.data.update.AppUpdateRepository
import com.garfiec.librechat.core.data.util.PermissionGate
import com.garfiec.librechat.core.logging.DiagnosticLogRepository
import com.garfiec.librechat.core.logging.PlatformInfo
import com.garfiec.librechat.core.network.client.CertificateTrustRegistry
import com.garfiec.librechat.core.network.client.ClientCertificateStore
import com.garfiec.librechat.core.network.client.ServerTrustStore
import com.garfiec.librechat.core.notifications.NotificationPermission
import com.garfiec.librechat.feature.settings.util.ContentReader
import com.garfiec.librechat.feature.settings.util.PlatformCacheCleaner
import com.garfiec.librechat.feature.settings.viewmodel.delegate.SpeechSettingsFactory
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.Test
import org.koin.test.verify.verify
import kotlin.time.Clock

class SettingsModuleVerificationTest {
    @Test
    fun verifySettingsModule() {
        settingsModule.verify(
            extraTypes = listOf(
                MarketplacePublishControllerFactory::class,
                InsightsRepository::class,
                ArtifactDraftRepository::class,
                IntegrationsRepository::class,
                EventSetupRepository::class,
                BackgroundSignInRepository::class,
                Context::class,
                Application::class,
                // Supplied by a ViewModel's CreationExtras at resolution time, never declared.
                SavedStateHandle::class,
                AppInfo::class,
                PlatformInfo::class,
                ArtifactLibraryConsentStore::class,
                McpAppLocationConsentStore::class,
                UsageRepository::class,
                UserRepository::class,
                PasskeyRepository::class,
                PullRequestConnectionRepository::class,
                ActiveAccountProvider::class,
                CodeMachinesRepository::class,
                CodeEnvironmentRepository::class,
                AuthRepository::class,
                AgentRepository::class,
                ConfigRepository::class,
                CertificateTrustRegistry::class,
                AccountRoster::class,
                ServerTrustStore::class,
                ClientCertificateStore::class,
                ConversationRepository::class,
                FileRepository::class,
                FavoritesRepository::class,
                McpRepository::class,
                McpOAuthLauncher::class,
                PermissionsRepository::class,
                MemoryRepository::class,
                RoleRepository::class,
                PermissionGate::class,
                SpeechRepository::class,
                BalanceRepository::class,
                ShareRepository::class,
                ShareLinkControllerFactory::class,
                SearchCapabilityRepository::class,
                KeyRepository::class,
                ApiKeyRepository::class,
                PresetRepository::class,
                ThemeDataStore::class,
                ServerDataStore::class,
                ServerRepository::class,
                DateTimePrefsStore::class,
                SettingsDataStore::class,
                PreferenceStore::class,
                NotificationPermission::class,
                ContentReader::class,
                AttachmentWarmer::class,
                PrefetchStatusReporter::class,
                PrefetchController::class,
                PlatformCacheCleaner::class,
                SpeechSettingsFactory::class,
                DiagnosticLogRepository::class,
                AppUpdateRepository::class,
                AppInstallSource::class,
                // Provided by core:common CommonModule via KoinQualifiers.IO.
                CoroutineDispatcher::class,
                // Constructor defaults the explicit `viewModel {}` blocks never pass, and a route argument.
                Clock::class,
                String::class,
            ),
        )
    }
}
