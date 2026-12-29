package com.garfiec.librechat.core.network.di

import com.garfiec.librechat.core.common.AppInfo
import com.garfiec.librechat.core.common.di.KoinQualifiers
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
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
import com.garfiec.librechat.core.network.api.GitHubReleasesApi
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
import com.garfiec.librechat.core.network.client.AuthInterceptorPlugin
import com.garfiec.librechat.core.network.client.CertificateTrustRegistry
import com.garfiec.librechat.core.network.client.ClientCertificateStore
import com.garfiec.librechat.core.network.client.ClientLimitsHolder
import com.garfiec.librechat.core.network.client.GateCredentialProvider
import com.garfiec.librechat.core.network.client.GatewayDetectionPlugin
import com.garfiec.librechat.core.network.client.LibreChatHttpClient
import com.garfiec.librechat.core.network.client.OpenIdCookiePlugin
import com.garfiec.librechat.core.network.client.PermissionDeniedSignal
import com.garfiec.librechat.core.network.client.RefreshCookieCredentials
import com.garfiec.librechat.core.network.client.ServerHeadersPlugin
import com.garfiec.librechat.core.network.client.ServerHeadersProvider
import com.garfiec.librechat.core.network.client.ServerTrustStore
import com.garfiec.librechat.core.network.client.ServerUrlProvider
import com.garfiec.librechat.core.network.client.ServerUrlReadyPlugin
import com.garfiec.librechat.core.network.client.SwitchBarrierPlugin
import com.garfiec.librechat.core.network.client.SwitchGate
import com.garfiec.librechat.core.network.client.TokenManager
import com.garfiec.librechat.core.network.client.applyBrowserDefaults
import com.garfiec.librechat.core.network.client.installGateCredentials
import com.garfiec.librechat.core.network.client.refreshDeadline
import com.garfiec.librechat.core.network.sse.SseClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import org.koin.core.module.Module
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module

expect val networkPlatformModule: Module

/**
 * Top-level (not inline in the Koin block) so wire-shape tests decode against the shipped instance.
 * LenientInstantSerializerTest in core/model hand-mirrors these settings — update both together.
 */
val librechatJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    encodeDefaults = false
    explicitNulls = false
    coerceInputValues = true
}

val networkModule = module {
    includes(networkPlatformModule)

    single { librechatJson }

    single { CertificateTrustRegistry() }
    single { ServerTrustStore() }
    single { ClientCertificateStore(getOrNull()) }

    single { PermissionDeniedSignal() }

    // The switch barrier: one gate shared by both HTTP clients and (on iOS) the SSE transport, so a
    // single account switch flips URL + token key + identity atomically for all transports at once.
    single {
        SwitchGate(
            activeAccountProvider = get<ActiveAccountProvider>(),
            serverUrlProvider = get(),
            tokenManager = get(),
            accountReadyGate = getOrNull(),
            serverHeadersProvider = get(),
        )
    }

    single {
        LibreChatHttpClient.create(
            engineFactory = get<HttpClientEngineFactory<*>>(),
            json = get(),
            tokenManager = get(),
            serverUrlProvider = get(),
            redactor = get(),
            refreshCookieCredentials = get<RefreshCookieCredentials>(),
            accountReadyGate = getOrNull(),
            switchGate = get(),
            serverHeadersProvider = get(),
            requestActivityTracker = get(),
            gateCredentialProvider = get(),
            permissionDeniedSignal = get(),
            certificateTrust = get(),
        )
    }

    single(KoinQualifiers.Streaming) {
        val tokenManager = get<TokenManager>()
        val serverUrlProvider = get<ServerUrlProvider>()
        val engineFactory = get<HttpClientEngineFactory<*>>()
        val switchGate = get<SwitchGate>()
        val serverHeadersProvider = get<ServerHeadersProvider>()
        val gateCredentialProvider = get<GateCredentialProvider>()
        HttpClient(engineFactory) {
            install(AuthInterceptorPlugin) {
                this.tokenManager = tokenManager
                this.serverUrlProvider = serverUrlProvider
            }
            install(OpenIdCookiePlugin) {
                this.serverUrlProvider = serverUrlProvider
            }
            install(ServerHeadersPlugin) {
                this.serverHeadersProvider = serverHeadersProvider
                this.serverUrlProvider = serverUrlProvider
            }
            installGateCredentials(gateCredentialProvider, serverUrlProvider)
            // No HttpResponseValidator here, so without this the gateway's 302→200 sign-in page
            // reaches the SSE parser as a valid response and the chat hangs with no error.
            install(GatewayDetectionPlugin)
            install(SwitchBarrierPlugin) {
                this.switchGate = switchGate
            }
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000
                requestTimeoutMillis = Long.MAX_VALUE
                socketTimeoutMillis = Long.MAX_VALUE
            }
            defaultRequest {
                applyBrowserDefaults()
            }
        }
    }

    single { ClientLimitsHolder() }

    single(KoinQualifiers.Refresh) {
        val json = get<Json>()
        val clientLimits = get<ClientLimitsHolder>()
        val serverUrlProvider = get<ServerUrlProvider>()
        val engineFactory = get<HttpClientEngineFactory<*>>()
        val serverHeadersProvider = get<ServerHeadersProvider>()
        val gateCredentialProvider = get<GateCredentialProvider>()
        HttpClient(engineFactory) {
            install(ContentNegotiation) { json(json) }
            install(ServerUrlReadyPlugin) {
                this.serverUrlProvider = serverUrlProvider
            }
            // `/api/auth/refresh` is gated by the access gateway like every other route, and this
            // client has neither a SwitchBarrier snapshot nor an AuthInterceptor to hang an append on.
            // Without this the session dies at the first refresh: refresh is a POST, which Ktor does
            // not redirect, so the gateway's bare 302 falls to `performRefresh`'s catch-all arm and
            // classifies as Retryable — it never routes to re-auth and never recovers, it just
            // silently stops working.
            //
            // Not folded into ServerUrlReadyPlugin, which now does set the host: the host-scoped,
            // per-server header lookup belongs to ServerHeadersPlugin on all three clients.
            install(OpenIdCookiePlugin) {
                this.serverUrlProvider = serverUrlProvider
            }
            install(ServerHeadersPlugin) {
                this.serverHeadersProvider = serverHeadersProvider
                this.serverUrlProvider = serverUrlProvider
            }
            installGateCredentials(gateCredentialProvider, serverUrlProvider)
            // Detection reads the challenge off that 302 directly, so it does not depend on the
            // redirect being followed — which on a POST it is not. See RefreshAttempt.GatewayBlocked.
            install(GatewayDetectionPlugin)
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000
            }
            install(refreshDeadline(clientLimits))
            defaultRequest {
                contentType(ContentType.Application.Json)
            }
        }
    }

    // Third-party hosts only (the GitHub update check). Deliberately carries none of the LibreChat
    // plugins: the server's tokens, gateway headers and browser UA must never leave its own host.
    single(KoinQualifiers.External) {
        val appInfo = get<AppInfo>()
        HttpClient(get<HttpClientEngineFactory<*>>()) {
            expectSuccess = true
            install(ContentNegotiation) { json(get<Json>()) }
            install(HttpTimeout) {
                requestTimeoutMillis = 15_000
                connectTimeoutMillis = 10_000
            }
            defaultRequest {
                headers.append(HttpHeaders.UserAgent, "Switchboard/${appInfo.versionName}")
            }
        }
    }

    // SSE — SseHttpTransport is provided by networkPlatformModule because its
    // constructor signature differs between Android (takes the Ktor streaming
    // HttpClient) and iOS (takes NWConnection dependencies in Phase 2).
    single {
        SseClient(
            json = get(),
            transport = get(),
            activeAccountProvider = get(),
            requestActivityTracker = get(),
        )
    }

    // API services
    singleOf(::AgentsApi)
    singleOf(::AgentToolsApi)
    singleOf(::ApiKeysApi)
    singleOf(::AuthApi)
    singleOf(::BalanceApi)
    singleOf(::BannerApi)
    singleOf(::ChatApi)
    singleOf(::CodeEnvironmentsApi)
    singleOf(::PullRequestsApi)
    singleOf(::InsightsApi)
    singleOf(::IntegrationsApi)
    singleOf(::BackgroundSignInApi)
    singleOf(::MarketplaceApi)
    singleOf(::ArtifactsApi)
    singleOf(::AgentEventsApi)
    singleOf(::ConfigApi)
    singleOf(::ConversationsApi)
    singleOf(::EndpointTokenApi)
    singleOf(::FavoritesApi)
    singleOf(::FilesApi)
    singleOf(::FilesExtApi)
    single { GitHubReleasesApi(get(KoinQualifiers.External)) }
    single { GateOAuthApi(get(KoinQualifiers.External), get()) }
    singleOf(::KeysApi)
    singleOf(::McpApi)
    singleOf(::McpAppsApi)
    singleOf(::MemoriesApi)
    singleOf(::MessagesApi)
    singleOf(::PasskeyApi)
    singleOf(::PermissionsApi)
    singleOf(::PresetsApi)
    singleOf(::ProjectsApi)
    singleOf(::PromptsApi)
    singleOf(::QueuedTurnsApi)
    singleOf(::RolesApi)
    singleOf(::SchedulesApi)
    singleOf(::SearchApi)
    singleOf(::ShareApi)
    singleOf(::SkillsApi)
    singleOf(::SpeechApi)
    singleOf(::SubagentsApi)
    singleOf(::SessionHandoffApi)
    singleOf(::TagsApi)
    singleOf(::TracesApi)
    singleOf(::UserApi)
}
