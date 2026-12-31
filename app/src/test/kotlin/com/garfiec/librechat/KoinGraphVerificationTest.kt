package com.garfiec.librechat

import android.app.Application
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import com.garfiec.librechat.core.common.AppInfo
import com.garfiec.librechat.core.common.ChannelPolicy
import com.garfiec.librechat.core.common.DistributionChannel
import com.garfiec.librechat.core.common.conversation.OpenConversationRegistry
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.lifecycle.DeferredWorkWindow
import com.garfiec.librechat.core.common.lifecycle.ForegroundSignal
import com.garfiec.librechat.core.common.network.ConnectivityObserver
import com.garfiec.librechat.core.common.network.NetworkConditionObserver
import com.garfiec.librechat.core.common.network.RequestActivityTracker
import com.garfiec.librechat.core.common.power.PowerStateObserver
import com.garfiec.librechat.core.data.datastore.AccountRoster
import com.garfiec.librechat.core.data.datastore.ArtifactLibraryConsentStore
import com.garfiec.librechat.core.data.datastore.CodeWorkspacePreferenceStore
import com.garfiec.librechat.core.data.datastore.ComposerToolPinsStore
import com.garfiec.librechat.core.data.datastore.ConfigCacheDataStore
import com.garfiec.librechat.core.data.datastore.ConversationWebSearchStore
import com.garfiec.librechat.core.data.datastore.DateTimePrefsStore
import com.garfiec.librechat.core.data.datastore.DrawerPinsStore
import com.garfiec.librechat.core.data.datastore.McpAppLocationConsentStore
import com.garfiec.librechat.core.data.datastore.PreferenceStore
import com.garfiec.librechat.core.data.datastore.ScheduleWatchList
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.data.datastore.SsoRiskDataStore
import com.garfiec.librechat.core.data.datastore.ThemeDataStore
import com.garfiec.librechat.core.data.gate.GateAccess
import com.garfiec.librechat.core.data.marketplace.MarketplacePublishControllerFactory
import com.garfiec.librechat.core.data.prefetch.AttachmentWarmer
import com.garfiec.librechat.core.data.prefetch.PrefetchController
import com.garfiec.librechat.core.data.prefetch.PrefetchStatusReporter
import com.garfiec.librechat.core.data.repository.AccountSwitcher
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.data.repository.AgentToolsRepository
import com.garfiec.librechat.core.data.repository.ApiKeyRepository
import com.garfiec.librechat.core.data.repository.ArtifactDraftRepository
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.data.repository.AuthRepository
import com.garfiec.librechat.core.data.repository.BackgroundSignInRepository
import com.garfiec.librechat.core.data.repository.BackgroundTaskRepository
import com.garfiec.librechat.core.data.repository.BalanceRepository
import com.garfiec.librechat.core.data.repository.BalanceStatus
import com.garfiec.librechat.core.data.repository.BannerRepository
import com.garfiec.librechat.core.data.repository.BookmarksGate
import com.garfiec.librechat.core.data.repository.ChatRepository
import com.garfiec.librechat.core.data.repository.CodeEnvironmentRepository
import com.garfiec.librechat.core.data.repository.CodeMachinesRepository
import com.garfiec.librechat.core.data.repository.CodeRunRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.data.repository.DraftRepository
import com.garfiec.librechat.core.data.repository.EndpointTokenRepository
import com.garfiec.librechat.core.data.repository.EventAutomationRepository
import com.garfiec.librechat.core.data.repository.EventSetupRepository
import com.garfiec.librechat.core.data.repository.EventWatchRepository
import com.garfiec.librechat.core.data.repository.FavoritesRepository
import com.garfiec.librechat.core.data.repository.FileExclusionRepository
import com.garfiec.librechat.core.data.repository.FileRepository
import com.garfiec.librechat.core.data.repository.InsightsRepository
import com.garfiec.librechat.core.data.repository.IntegrationsRepository
import com.garfiec.librechat.core.data.repository.KeyRepository
import com.garfiec.librechat.core.data.repository.LiveArtifactsRepository
import com.garfiec.librechat.core.data.repository.MarketplaceRepository
import com.garfiec.librechat.core.data.repository.McpAppsRepository
import com.garfiec.librechat.core.data.repository.McpOAuthLauncher
import com.garfiec.librechat.core.data.repository.McpRepository
import com.garfiec.librechat.core.data.repository.MemoryRepository
import com.garfiec.librechat.core.data.repository.MessageRepository
import com.garfiec.librechat.core.data.repository.PasskeyRepository
import com.garfiec.librechat.core.data.repository.PermissionsRepository
import com.garfiec.librechat.core.data.repository.PresetRepository
import com.garfiec.librechat.core.data.repository.ProjectChatShareRepository
import com.garfiec.librechat.core.data.repository.ProjectRepository
import com.garfiec.librechat.core.data.repository.PromptRepository
import com.garfiec.librechat.core.data.repository.PullRequestConnectionRepository
import com.garfiec.librechat.core.data.repository.PullRequestRepository
import com.garfiec.librechat.core.data.repository.QueuedTurnRepository
import com.garfiec.librechat.core.data.repository.ReasoningCapabilitiesRepository
import com.garfiec.librechat.core.data.repository.ResumePinStore
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.ScheduleRepository
import com.garfiec.librechat.core.data.repository.SearchCapabilityRepository
import com.garfiec.librechat.core.data.repository.SearchRepository
import com.garfiec.librechat.core.data.repository.ServerRepository
import com.garfiec.librechat.core.data.repository.SessionHandoffRepository
import com.garfiec.librechat.core.data.repository.ShareRepository
import com.garfiec.librechat.core.data.repository.SideChatRepository
import com.garfiec.librechat.core.data.repository.SkillLearningRepository
import com.garfiec.librechat.core.data.repository.SkillsRepository
import com.garfiec.librechat.core.data.repository.SpeechRepository
import com.garfiec.librechat.core.data.repository.SubagentRepository
import com.garfiec.librechat.core.data.repository.TagRepository
import com.garfiec.librechat.core.data.repository.ToolFavoritesRepository
import com.garfiec.librechat.core.data.repository.TraceRepository
import com.garfiec.librechat.core.data.repository.UsageRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.data.repository.WebSearchReadinessRepository
import com.garfiec.librechat.core.data.search.MessageSearchRepository
import com.garfiec.librechat.core.data.share.ShareLinkControllerFactory
import com.garfiec.librechat.core.data.update.AppInstallSource
import com.garfiec.librechat.core.data.update.AppUpdateRepository
import com.garfiec.librechat.core.data.util.ForegroundRoleRefresh
import com.garfiec.librechat.core.data.util.PermissionGate
import com.garfiec.librechat.core.data.util.SessionTask
import com.garfiec.librechat.core.data.util.SessionTaskRunner
import com.garfiec.librechat.core.logging.DiagnosticLogRepository
import com.garfiec.librechat.core.logging.PlatformInfo
import com.garfiec.librechat.core.model.exhibits.SharedArtifactSource
import com.garfiec.librechat.core.network.api.AgentEventsApi
import com.garfiec.librechat.core.network.api.AgentToolsApi
import com.garfiec.librechat.core.network.api.AgentsApi
import com.garfiec.librechat.core.network.api.ApiKeysApi
import com.garfiec.librechat.core.network.api.ArtifactsApi
import com.garfiec.librechat.core.network.api.AuthApi
import com.garfiec.librechat.core.network.api.BackgroundSignInApi
import com.garfiec.librechat.core.network.api.BalanceApi
import com.garfiec.librechat.core.network.api.BannerApi
import com.garfiec.librechat.core.network.api.ChatApi
import com.garfiec.librechat.core.network.api.CodeEnvironmentsApi
import com.garfiec.librechat.core.network.api.ConfigApi
import com.garfiec.librechat.core.network.api.ConversationsApi
import com.garfiec.librechat.core.network.api.EndpointTokenApi
import com.garfiec.librechat.core.network.api.FavoritesApi
import com.garfiec.librechat.core.network.api.FilesApi
import com.garfiec.librechat.core.network.api.FilesExtApi
import com.garfiec.librechat.core.network.api.GateOAuthApi
import com.garfiec.librechat.core.network.api.InsightsApi
import com.garfiec.librechat.core.network.api.IntegrationsApi
import com.garfiec.librechat.core.network.api.KeysApi
import com.garfiec.librechat.core.network.api.MarketplaceApi
import com.garfiec.librechat.core.network.api.McpApi
import com.garfiec.librechat.core.network.api.McpAppsApi
import com.garfiec.librechat.core.network.api.MemoriesApi
import com.garfiec.librechat.core.network.api.MessagesApi
import com.garfiec.librechat.core.network.api.PasskeyApi
import com.garfiec.librechat.core.network.api.PermissionsApi
import com.garfiec.librechat.core.network.api.PresetsApi
import com.garfiec.librechat.core.network.api.ProjectsApi
import com.garfiec.librechat.core.network.api.PromptsApi
import com.garfiec.librechat.core.network.api.PullRequestsApi
import com.garfiec.librechat.core.network.api.QueuedTurnsApi
import com.garfiec.librechat.core.network.api.SchedulesApi
import com.garfiec.librechat.core.network.api.SearchApi
import com.garfiec.librechat.core.network.api.SessionHandoffApi
import com.garfiec.librechat.core.network.api.ShareApi
import com.garfiec.librechat.core.network.api.SkillsApi
import com.garfiec.librechat.core.network.api.SpeechApi
import com.garfiec.librechat.core.network.api.SubagentsApi
import com.garfiec.librechat.core.network.api.TagsApi
import com.garfiec.librechat.core.network.api.TracesApi
import com.garfiec.librechat.core.network.api.UserApi
import com.garfiec.librechat.core.network.client.AccountReadyGate
import com.garfiec.librechat.core.network.client.CertificateTrustRegistry
import com.garfiec.librechat.core.network.client.ClientCertificateStore
import com.garfiec.librechat.core.network.client.GateCredentialProvider
import com.garfiec.librechat.core.network.client.PermissionDeniedSignal
import com.garfiec.librechat.core.network.client.ServerTrustStore
import com.garfiec.librechat.core.network.client.ServerUrlProvider
import com.garfiec.librechat.core.network.client.SwitchGate
import com.garfiec.librechat.core.network.client.TokenManager
import com.garfiec.librechat.core.network.sse.SseClient
import com.garfiec.librechat.core.notifications.NotificationPermission
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactPlace
import com.garfiec.librechat.feature.conversations.export.ConversationExporter
import com.garfiec.librechat.feature.files.platform.FileReader
import com.garfiec.librechat.feature.schedules.viewmodel.ActivitySubject
import com.garfiec.librechat.feature.schedules.viewmodel.EventEditorOpening
import com.garfiec.librechat.feature.schedules.viewmodel.EventEditorViewModel
import com.garfiec.librechat.feature.schedules.viewmodel.FixedRunTarget
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleRunsViewModel
import com.garfiec.librechat.shared.di.sharedKoinModules
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import org.junit.Test
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.test.verify.definition
import org.koin.test.verify.injectedParameters
import org.koin.test.verify.verify
import java.io.File
import kotlin.reflect.KClass

class KoinGraphVerificationTest {

    /**
     * Integration-level Koin graph verification over the shared module list
     * ([sharedKoinModules]) — the same list both platforms start from.
     *
     * Koin's verify() operates per-module and cannot resolve definitions
     * from other modules. This test whitelists all cross-module and
     * framework types so every module is verified in a single test class.
     * If a type is renamed or removed, this test will catch it.
     *
     * Scope: this JVM test resolves the shared list against **Android** actuals
     * (verify() runs on the JVM, so `networkModule.includes(networkPlatformModule)`
     * binds the Android engine). The iOS actuals and the iOS-only `LibreChatSDK`
     * binding are covered by `IosKoinGraphTest` (`:shared:iosSimulatorArm64Test`).
     */
    @Suppress("LongMethod") // debt: 122 lines
    @OptIn(KoinExperimentalAPI::class)
    @Test
    fun verifyFullKoinGraph() {
        val extraTypes = mutableListOf<KClass<*>>(
            // Android framework
            Context::class,
            Application::class,
            // Supplied by a ViewModel's CreationExtras at resolution time, never declared.
            SavedStateHandle::class,
            // core:common provides
            CoroutineDispatcher::class,
            CoroutineScope::class,
            ConnectivityObserver::class,
            NetworkConditionObserver::class,
            PowerStateObserver::class,
            ForegroundSignal::class,
            DeferredWorkWindow::class,
            OpenConversationRegistry::class,
            RequestActivityTracker::class,
            ActiveAccountProvider::class,
            AppInfo::class,
            ChannelPolicy::class,
            // core:logging provides
            DiagnosticLogRepository::class,
            PlatformInfo::class,
            // core:network provides
            TokenManager::class,
            ServerUrlProvider::class,
            AccountReadyGate::class,
            PermissionDeniedSignal::class,
            SwitchGate::class,
            CertificateTrustRegistry::class,
            ServerTrustStore::class,
            ClientCertificateStore::class,
            SseClient::class,
            AgentEventsApi::class,
            AgentToolsApi::class,
            AgentsApi::class,
            ApiKeysApi::class,
            AuthApi::class,
            BalanceApi::class,
            GateOAuthApi::class,
            BannerApi::class,
            CodeEnvironmentsApi::class,
            ChatApi::class,
            ConfigApi::class,
            ConversationsApi::class,
            SearchApi::class,
            EndpointTokenApi::class,
            FavoritesApi::class,
            FilesApi::class,
            FilesExtApi::class,
            KeysApi::class,
            McpApi::class,
            McpAppsApi::class,
            IntegrationsApi::class,
            BackgroundSignInApi::class,
            MarketplaceApi::class,
            ArtifactsApi::class,
            InsightsApi::class,
            MemoriesApi::class,
            MessagesApi::class,
            PermissionsApi::class,
            PresetsApi::class,
            ProjectsApi::class,
            PromptsApi::class,
            PullRequestsApi::class,
            QueuedTurnsApi::class,
            SchedulesApi::class,
            ShareApi::class,
            SkillsApi::class,
            SpeechApi::class,
            SubagentsApi::class,
            SessionHandoffApi::class,
            TagsApi::class,
            TracesApi::class,
            UserApi::class,
            PasskeyApi::class,
            // core:data provides
            GateCredentialProvider::class,
            GateAccess::class,
            ConfigCacheDataStore::class,
            ServerDataStore::class,
            ServerRepository::class,
            AccountRoster::class,
            AccountSwitcher::class,
            DateTimePrefsStore::class,
            SettingsDataStore::class,
            PreferenceStore::class,
            DrawerPinsStore::class,
            ArtifactLibraryConsentStore::class,
            SsoRiskDataStore::class,
            ThemeDataStore::class,
            ConversationWebSearchStore::class,
            McpAppLocationConsentStore::class,
            CodeWorkspacePreferenceStore::class,
            ComposerToolPinsStore::class,
            ScheduleWatchList::class,
            AgentRepository::class,
            AgentToolsRepository::class,
            ApiKeyRepository::class,
            AuthRepository::class,
            BalanceRepository::class,
            BalanceStatus::class,
            ForegroundRoleRefresh::class,
            BannerRepository::class,
            CodeEnvironmentRepository::class,
            CodeMachinesRepository::class,
            BackgroundTaskRepository::class,
            ChatRepository::class,
            ConfigRepository::class,
            ConversationRepository::class,
            DraftRepository::class,
            EndpointTokenRepository::class,
            FavoritesRepository::class,
            FileRepository::class,
            KeyRepository::class,
            McpRepository::class,
            McpAppsRepository::class,
            McpOAuthLauncher::class,
            MemoryRepository::class,
            MessageRepository::class,
            PermissionsRepository::class,
            PresetRepository::class,
            ResumePinStore::class,
            ProjectRepository::class,
            PromptRepository::class,
            PullRequestConnectionRepository::class,
            PullRequestRepository::class,
            EventAutomationRepository::class,
            EventSetupRepository::class,
            EventWatchRepository::class,
            FileExclusionRepository::class,
            CodeRunRepository::class,
            QueuedTurnRepository::class,
            ReasoningCapabilitiesRepository::class,
            RoleRepository::class,
            ScheduleRepository::class,
            PasskeyRepository::class,
            SearchRepository::class,
            SideChatRepository::class,
            MessageSearchRepository::class,
            SearchCapabilityRepository::class,
            ShareRepository::class,
            SkillsRepository::class,
            SubagentRepository::class,
            SessionHandoffRepository::class,
            SpeechRepository::class,
            TagRepository::class,
            ToolFavoritesRepository::class,
            TraceRepository::class,
            UserRepository::class,
            WebSearchReadinessRepository::class,
            ShareLinkControllerFactory::class,
            SkillLearningRepository::class,
            IntegrationsRepository::class,
            BackgroundSignInRepository::class,
            ProjectChatShareRepository::class,
            MarketplacePublishControllerFactory::class,
            ArtifactsRepository::class,
            LiveArtifactsRepository::class,
            InsightsRepository::class,
            UsageRepository::class,
            ArtifactDraftRepository::class,
            MarketplaceRepository::class,
            PermissionGate::class,
            BookmarksGate::class,
            SessionTask::class,
            AttachmentWarmer::class,
            PrefetchStatusReporter::class,
            PrefetchController::class,
            SessionTaskRunner::class,
            AppUpdateRepository::class,
            AppInstallSource::class,
            // core:notifications platform provides
            NotificationPermission::class,
            // feature:files platform provides
            FileReader::class,
            // feature:conversations provides (consumed cross-module by shared NavHostViewModel)
            ConversationExporter::class,
            // Wrappers/DSL types that verify can't resolve via constructor
            Lazy::class,
            File::class,
            // ServerUrlViewModel's addAccount mode flag, injected via parametersOf
            Boolean::class,
            // FixedRunReviewViewModel's run, injected via parametersOf
            FixedRunTarget::class,
            // SharedArtifactViewModel's artifact, injected via parametersOf
            SharedArtifactSource::class,
            // ArtifactEditorViewModel's artifact, injected via parametersOf
            ArtifactPlace::class,
        )

        // Types whose libraries aren't on the app test classpath (transitive
        // implementation deps). Resolve via reflection at runtime.
        val reflectionTypes = listOf(
            "io.ktor.client.HttpClient",
            "io.ktor.client.engine.HttpClientEngine",
            "io.ktor.client.engine.HttpClientEngineConfig",
            "kotlinx.serialization.json.Json",
            "androidx.datastore.core.DataStore",
        )
        reflectionTypes.forEach { className ->
            extraTypes.add(Class.forName(className).kotlin)
        }

        sharedKoinModules.forEach { module ->
            module.verify(
                extraTypes = extraTypes,
                // Exempt for ChannelPolicy alone: DistributionChannel is deliberately not in the
                // graph, so a definition that injects it must still fail here.
                injections = injectedParameters(
                    definition<ChannelPolicy>(DistributionChannel::class),
                    definition<ScheduleRunsViewModel>(ActivitySubject::class),
                    definition<EventEditorViewModel>(EventEditorOpening::class),
                ),
            )
        }
    }
}
