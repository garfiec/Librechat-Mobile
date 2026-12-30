package com.garfiec.librechat.core.data.di

import android.app.Application
import android.content.Context
import androidx.datastore.core.DataStore
import com.garfiec.librechat.core.common.ChannelPolicy
import com.garfiec.librechat.core.common.conversation.OpenConversationRegistry
import com.garfiec.librechat.core.common.lifecycle.DeferredWorkWindow
import com.garfiec.librechat.core.common.lifecycle.ForegroundSignal
import com.garfiec.librechat.core.common.network.ConnectivityObserver
import com.garfiec.librechat.core.common.network.NetworkConditionObserver
import com.garfiec.librechat.core.common.network.RequestActivityTracker
import com.garfiec.librechat.core.common.power.PowerStateObserver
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
import com.garfiec.librechat.core.network.api.RolesApi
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
import com.garfiec.librechat.core.network.client.CertificateTrustRegistry
import com.garfiec.librechat.core.network.client.ClientCertificateStore
import com.garfiec.librechat.core.network.client.PermissionDeniedSignal
import com.garfiec.librechat.core.network.client.ServerTrustStore
import com.garfiec.librechat.core.network.client.SwitchGate
import com.garfiec.librechat.core.network.sse.SseClient
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.Json
import org.junit.Test
import org.koin.test.verify.verify

class DataModuleVerificationTest {
    @Test
    fun verifyDataModule() {
        dataModule.verify(
            extraTypes = listOf(
                MarketplaceApi::class,
                ArtifactsApi::class,
                InsightsApi::class,
                Context::class,
                Application::class,
                Lazy::class,
                HttpClient::class,
                CertificateTrustRegistry::class,
                ServerTrustStore::class,
                ClientCertificateStore::class,
                Json::class,
                CoroutineDispatcher::class,
                CoroutineScope::class,
                ConnectivityObserver::class,
                // The prefetcher's inputs, all bound in :core:common.
                NetworkConditionObserver::class,
                PowerStateObserver::class,
                ForegroundSignal::class,
                DeferredWorkWindow::class,
                OpenConversationRegistry::class,
                ChannelPolicy::class,
                RequestActivityTracker::class,
                SseClient::class,
                AuthApi::class,
                UserApi::class,
                PasskeyApi::class,
                PullRequestsApi::class,
                ChatApi::class,
                ConversationsApi::class,
                SearchApi::class,
                EndpointTokenApi::class,
                ProjectsApi::class,
                IntegrationsApi::class,
                BackgroundSignInApi::class,
                MessagesApi::class,
                FavoritesApi::class,
                FilesApi::class,
                FilesExtApi::class,
                AgentEventsApi::class,
                AgentToolsApi::class,
                AgentsApi::class,
                PermissionsApi::class,
                PresetsApi::class,
                PromptsApi::class,
                QueuedTurnsApi::class,
                RolesApi::class,
                SubagentsApi::class,
                SessionHandoffApi::class,
                TagsApi::class,
                TracesApi::class,
                SchedulesApi::class,
                ShareApi::class,
                ConfigApi::class,
                BalanceApi::class,
                GateOAuthApi::class,
                SkillsApi::class,
                KeysApi::class,
                ApiKeysApi::class,
                McpApi::class,
                McpAppsApi::class,
                MemoriesApi::class,
                SpeechApi::class,
                BannerApi::class,
                CodeEnvironmentsApi::class,
                DataStore::class,
                // AccountSwitcher pulls the switch barrier from :core:network (cross-module).
                SwitchGate::class,
                // ForegroundRoleRefresh re-reads the role on the main client's permission 403s.
                PermissionDeniedSignal::class,
            ),
        )
    }
}
