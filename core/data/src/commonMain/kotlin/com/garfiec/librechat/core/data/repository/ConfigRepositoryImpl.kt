package com.garfiec.librechat.core.data.repository

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.EndpointConstants
import com.garfiec.librechat.core.common.UnmappedBuildDetection
import com.garfiec.librechat.core.common.generated.BackendCommitMap
import com.garfiec.librechat.core.common.identity.deriveServerId
import com.garfiec.librechat.core.common.locale.deviceLocaleTags
import com.garfiec.librechat.core.common.result.AccessGatewayException
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.FailureKind
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.failureKind
import com.garfiec.librechat.core.common.result.message
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.data.datastore.ConfigCacheDataStore
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.logging.Diag
import com.garfiec.librechat.core.logging.LogOrigin
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.config.localeCandidates
import com.garfiec.librechat.core.model.config.withLocalizedSpecs
import com.garfiec.librechat.core.model.endpoint.isAssistantsEndpoint
import com.garfiec.librechat.core.model.response.Category
import com.garfiec.librechat.core.network.api.ConfigApi
import com.garfiec.librechat.core.network.client.ClientLimitsHolder
import com.garfiec.librechat.core.network.client.PendingRequestIdentity
import com.garfiec.librechat.core.network.client.ServerRedirectException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.encodedPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlin.concurrent.Volatile

class ConfigRepositoryImpl(
    private val configApi: ConfigApi,
    private val configCache: ConfigCacheDataStore,
    private val dispatcher: CoroutineDispatcher,
    private val serverDataStore: ServerDataStore,
    private val clientLimits: ClientLimitsHolder = ClientLimitsHolder(),
    /** The in-app language (`SettingsDataStore.selectedLanguage`); model spec labels follow it. */
    appLanguage: Flow<String> = emptyFlow(),
    appScope: CoroutineScope = CoroutineScope(dispatcher),
) : ConfigRepository {

    override val serverUrl: Flow<String> = serverDataStore.currentUrlFlow

    private val _startupConfig = MutableStateFlow<StartupConfig?>(null)
    override val startupConfig: StateFlow<StartupConfig?> = _startupConfig.asStateFlow()

    private val _startupConfigForServer = MutableStateFlow<ServerStartupConfig?>(null)
    override val startupConfigForServer: StateFlow<ServerStartupConfig?> = _startupConfigForServer.asStateFlow()

    private val _startupConfigRefreshes =
        MutableSharedFlow<StartupConfig>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val startupConfigRefreshes: Flow<StartupConfig> = _startupConfigRefreshes.asSharedFlow()

    /**
     * The one writer of both config flows. [serverId] is captured before the cache read or request:
     * a cached config is tagged with the server whose cache it came from, and a fetched one must be
     * dropped, not passed here, when the active server changed while it was in flight. Model spec
     * labels are resolved for the app's then the device's languages here, and again when the app
     * language changes, so every reader gets them as text; returns the config as published.
     */
    private fun setStartupConfig(raw: StartupConfig?, serverId: String?): StartupConfig? {
        val config = raw?.withLocalizedSpecs(specLocales())
        _startupConfigForServer.value = if (config != null && serverId != null) ServerStartupConfig(serverId, config) else null
        _startupConfig.value = config
        clientLimits.publish(config?.clientLimits)
        return config
    }

    @Volatile
    private var language: String? = null

    private fun specLocales(): List<String> = localeCandidates(appLanguage = language, deviceTags = deviceLocaleTags())

    init {
        appScope.launch {
            appLanguage.distinctUntilChanged().collect { selected ->
                language = selected
                relocalizeSpecs()
            }
        }
    }

    /** Re-resolves the published config's spec labels for the current languages; a newer publish wins. */
    private fun relocalizeSpecs() {
        val current = _startupConfig.value ?: return
        val localized = current.withLocalizedSpecs(specLocales())
        if (localized == current || !_startupConfig.compareAndSet(current, localized)) return
        _startupConfigForServer.update { tagged ->
            if (tagged?.config == current) tagged.copy(config = localized) else tagged
        }
    }

    private suspend fun activeServerId(): String? =
        serverDataStore.awaitBaseUrl().takeIf { it.isNotBlank() }?.let { deriveServerId(it).value }

    private val _endpointConfigs = MutableStateFlow<Map<String, EndpointConfig>>(emptyMap())
    override val endpointConfigs: StateFlow<Map<String, EndpointConfig>> = _endpointConfigs.asStateFlow()

    private val _availableModels = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    override val availableModels: StateFlow<Map<String, List<String>>> = _availableModels.asStateFlow()

    private val _detectedBackendVersion = MutableStateFlow<String?>(null)
    override val detectedBackendVersion: StateFlow<String?> = _detectedBackendVersion.asStateFlow()

    private val _detectedBackend = MutableStateFlow<DetectedBackend?>(null)
    override val detectedBackend: StateFlow<DetectedBackend?> = _detectedBackend.asStateFlow()

    /** Single setter so the rich flow and the plain-version convenience view never drift. */
    private fun publishDetectedBackend(detected: DetectedBackend?) {
        _detectedBackend.value = detected
        _detectedBackendVersion.value = detected?.version
    }

    /**
     * Identity of the last config we logged a snapshot for, so we emit one snapshot
     * per fetch/change rather than on every recomposition or duplicate fetch.
     */
    private var loggedConfigSignature: Int? = null

    /**
     * Emits a single redacted, low-cardinality snapshot of the server config to the
     * diagnostic log on first fetch and whenever the relevant feature flags change.
     * NEVER includes serverDomain, URLs, secrets (turnstile/balance), or analyticsGtmId.
     */
    private fun logConfigSnapshot(config: StartupConfig) {
        // Fold the detected backend version and endpoint count into the signature so a snapshot
        // re-emits once the version is detected (it's resolved after the first config fetch) or the
        // endpoint set changes — otherwise the export would forever show detectedBackendVersion=unknown.
        var signature = config.hashCode()
        signature = 31 * signature + (_detectedBackendVersion.value?.hashCode() ?: 0)
        signature = 31 * signature + _endpointConfigs.value.size
        if (signature == loggedConfigSignature) return
        loggedConfigSignature = signature

        Diag.i(
            "ServerConfig",
            attrs = mapOf(
                "registrationEnabled" to config.registrationEnabled.toString(),
                "emailLoginEnabled" to config.emailLoginEnabled.toString(),
                "socialLoginEnabled" to config.socialLoginEnabled.toString(),
                "passwordResetEnabled" to config.passwordResetEnabled.toString(),
                "sharedLinksEnabled" to config.sharedLinksEnabled.toString(),
                "webSearch" to (config.webSearch != null).toString(),
                "modelSpecs" to (config.modelSpecs != null).toString(),
                "endpointCount" to _endpointConfigs.value.size.toString(),
                "detectedBackendVersion" to (_detectedBackendVersion.value ?: "unknown"),
                "supportedBackendVersion" to BackendVersion.SUPPORTED_BACKEND_VERSION,
            ),
        ) { "server config snapshot" }
    }

    override suspend fun publishStartupConfig(config: StartupConfig) {
        setStartupConfig(config, activeServerId())?.let { _startupConfigRefreshes.tryEmit(it) }
        configCache.saveStartupConfig(config)
        logConfigSnapshot(config)
    }

    override suspend fun resolveServer(
        candidates: List<String>,
        headers: Map<String, String>,
    ): ServerResolution {
        var typedFailure: ProbeFailure? = null
        var typedRedirect: String? = null
        candidates.forEachIndexed { index, candidate ->
            val (address, outcome) = probeFollowingRedirects(candidate, headers)
            val failure = when (outcome) {
                is ProbeOutcome.Valid -> {
                    if (index > 0) {
                        Diag.i("ServerProbe", attrs = mapOf("candidate" to candidateLabel(index))) {
                            "server found at the origin of the entered address"
                        }
                    }
                    return ServerResolution.Resolved(address, outcome.config)
                }
                is ProbeFailure -> outcome
                is ProbeOutcome.Redirected -> tooManyRedirects()
            }
            val tryNext = index < candidates.lastIndex && failure.tryAnotherPath
            probeFailed(failure, candidateLabel(index), fellBack = tryNext)
            val redirectedTo = address.takeIf { it != candidate }
            val typed = typedFailure ?: failure.also {
                typedFailure = it
                typedRedirect = redirectedTo
            }
            if (!tryNext) {
                val picked = pickFailure(typed, failure)
                return ServerResolution.Failed(picked.error, picked.failure, if (picked === typed) typedRedirect else redirectedTo)
            }
        }
        return ServerResolution.Failed(
            Result.Error(message = "Please enter a server URL"),
            ServerProbeFailure.Unreachable,
        )
    }

    /**
     * Probes [candidate] and, while it redirects, the address it redirects to, each under its own
     * pending identity. Gateway headers follow only hops sharing [candidate]'s scheme, host, and
     * effective port. Returns the address that answered last.
     */
    private suspend fun probeFollowingRedirects(
        candidate: String,
        headers: Map<String, String>,
    ): Pair<String, ProbeOutcome> {
        var address = candidate
        var hopHeaders = headers
        val visited = mutableSetOf<String>()
        while (visited.add(address) && visited.size <= MAX_SERVER_REDIRECTS + 1) {
            val outcome = withContext(PendingRequestIdentity(address, headers = { hopHeaders }, bearer = { null })) {
                fetchCandidateConfig()
            }
            if (outcome !is ProbeOutcome.Redirected) return address to outcome
            if (hopHeaders.isNotEmpty() && !sameAuthority(candidate, outcome.base)) {
                hopHeaders = emptyMap()
            }
            address = outcome.base
        }
        return address to tooManyRedirects()
    }

    private fun sameAuthority(first: String, second: String): Boolean {
        val a = runCatching { Url(first) }.getOrNull() ?: return false
        val b = runCatching { Url(second) }.getOrNull() ?: return false
        if (a.host.isEmpty() || b.host.isEmpty()) return false
        return a.protocol.name.equals(b.protocol.name, ignoreCase = true) &&
            a.host.equals(b.host, ignoreCase = true) &&
            a.port == b.port
    }

    private fun tooManyRedirects(): ProbeFailure =
        ProbeFailure(
            "redirect_loop",
            ServerProbeFailure.RedirectLoop,
            Result.Error(message = "This address redirects too many times."),
        )

    /**
     * The server's address from where its `/api/config` was redirected to: the Location minus that
     * path, query and fragment, so a subpath deployment keeps its subpath. Null when the redirect
     * leads anywhere else, such as a sign-in page.
     */
    private fun serverBaseOf(location: Url): String? {
        val path = location.encodedPath.trimEnd('/')
        if (!path.endsWith(CONFIG_PATH)) return null
        return URLBuilder(location).apply {
            encodedPath = path.removeSuffix(CONFIG_PATH)
            parameters.clear()
            fragment = ""
        }.buildString().trimEnd('/')
    }

    /**
     * The typed address's error, unless a later candidate failed with something the user can act on
     * that the typed one hid: a gateway or a certificate at the origin is the real problem when the
     * path merely 404'd.
     */
    private fun pickFailure(typed: ProbeFailure, last: ProbeFailure): ProbeFailure =
        if (last !== typed && last.error.kind in ACTIONABLE_KINDS) last else typed

    private fun candidateLabel(index: Int): String = if (index == 0) "typed" else "origin"

    private sealed interface ProbeOutcome {
        data class Valid(val config: StartupConfig) : ProbeOutcome
        data class Redirected(val base: String) : ProbeOutcome
    }

    /**
     * Why a candidate failed. [tryAnotherPath] is true when the host answered and only this path
     * isn't LibreChat — the one case where the origin can still be the server.
     */
    private class ProbeFailure(
        val reason: String,
        val failure: ServerProbeFailure,
        val error: Result.Error,
        val tryAnotherPath: Boolean = false,
    ) : ProbeOutcome

    @Suppress("TooGenericExceptionCaught") // last resort after the typed catches above
    private suspend fun fetchCandidateConfig(): ProbeOutcome {
        return try {
            // Maps its own failures instead of going through safeApiCall, so it takes
            // safeApiCall's dispatcher hop explicitly (#326).
            val config = withContext(dispatcher) { configApi.probeStartupConfig() }
            if (!isValidLibreChatConfig(config)) notLibreChat(null) else ProbeOutcome.Valid(config)
        } catch (e: ServerRedirectException) {
            serverBaseOf(e.location)?.let { ProbeOutcome.Redirected(it) } ?: notLibreChat(e)
        } catch (e: SerializationException) {
            notLibreChat(e)
        } catch (e: ApiException) {
            val (failure, message) = when (e.statusCode) {
                404 -> ServerProbeFailure.NotLibreChat to NOT_LIBRECHAT_MESSAGE
                in 500..599 -> ServerProbeFailure.ServerError to "Server error. Please try again later."
                else -> ServerProbeFailure.HttpStatus to (e.message ?: "Could not connect to server")
            }
            ProbeFailure("http_status", failure, Result.Error(e, message), tryAnotherPath = e.statusCode in 400..499)
        } catch (e: HttpRequestTimeoutException) {
            ProbeFailure(
                "timeout",
                ServerProbeFailure.Timeout,
                Result.Error(e, "Connection timed out. Check the URL and try again."),
            )
        } catch (e: AccessGatewayException) {
            // Must stay above the blanket catch, which would call a reachable-and-answering gateway a
            // connection problem. Worded here rather than via FailureKind.message(): the caller is
            // the pre-login server screen, and the shared wording points at Settings — which needs
            // the sign-in the gateway is blocking.
            ProbeFailure(
                "access_gateway",
                ServerProbeFailure.AccessGateway,
                Result.Error(
                    exception = e,
                    message = "Your server's access gateway rejected this request. " +
                        "Check the gateway headers under Advanced.",
                    kind = FailureKind.AccessGateway,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            when (e.failureKind()) {
                FailureKind.Tls -> ProbeFailure(
                    "tls",
                    ServerProbeFailure.Tls,
                    Result.Error(
                        exception = e,
                        message = "This server's security certificate was rejected: it isn't trusted by this " +
                            "device, has expired, or was issued for a different address. If the server uses a " +
                            "private certificate authority, install that authority's certificate on this device.",
                        kind = FailureKind.Tls,
                    ),
                )
                FailureKind.CleartextBlocked -> ProbeFailure(
                    "cleartext",
                    ServerProbeFailure.Cleartext,
                    Result.Error(e, FailureKind.CleartextBlocked.message(), FailureKind.CleartextBlocked),
                )
                // A body that isn't JSON at all — a web page answering 200 at this path (Ktor finds no
                // transformation for text/html) — is a host that answered, not one that didn't.
                FailureKind.MalformedResponse -> notLibreChat(e)
                else -> ProbeFailure(
                    "unreachable",
                    ServerProbeFailure.Unreachable,
                    Result.Error(e, "Could not reach the server. Check the URL and your connection."),
                )
            }
        }
    }

    private fun notLibreChat(cause: Throwable?): ProbeFailure =
        ProbeFailure(
            "not_librechat",
            ServerProbeFailure.NotLibreChat,
            Result.Error(cause, NOT_LIBRECHAT_MESSAGE),
            tryAnotherPath = true,
        )

    /**
     * Records why a candidate failed: this path maps its own failures instead of going through
     * safeApiCall, so nothing else logs them. Never log the host — the log is exported before sign-in.
     * A miss the search moves past is informational; the one that ends it is the warning.
     */
    private fun probeFailed(failure: ProbeFailure, candidate: String, fellBack: Boolean) {
        val status = (failure.error.exception as? ApiException)?.statusCode
        val attrs = buildMap {
            put("path", "/api/config")
            put("reason", failure.reason)
            put("candidate", candidate)
            put("fell_back", fellBack.toString())
            status?.let { put("status", it.toString()) }
        }
        val origin = if (status != null || failure.reason == "not_librechat") LogOrigin.SERVER else LogOrigin.NETWORK
        if (fellBack) {
            Diag.i("ServerProbe", origin = origin, attrs = attrs) { "server check missed, trying the origin" }
        } else {
            Diag.w("ServerProbe", origin = origin, throwable = failure.error.exception, attrs = attrs) {
                "server check failed"
            }
        }
    }

    /**
     * Validates that the config response contains fields specific to LibreChat.
     * `serverDomain` is a required field on LibreChat's /api/config and has
     * defaulted to a non-blank value since v0.7; arbitrary JSON APIs will not
     * populate it.
     */
    private fun isValidLibreChatConfig(config: StartupConfig): Boolean {
        return config.serverDomain.isNotBlank()
    }

    override suspend fun reloadForActiveServer() {
        val serverId = activeServerId()
        setStartupConfig(configCache.loadStartupConfig(), serverId)
        _endpointConfigs.value = configCache.loadEndpointConfigs().orEmpty()
        _availableModels.value = configCache.loadAvailableModels().orEmpty().normalizedModels()
        // Version re-detects from the reloaded config on the next checkBackendVersion pass.
        publishDetectedBackend(null)
        loggedConfigSignature = null
    }

    override suspend fun fetchStartupConfig(): Result<StartupConfig> {
        // Emit cached value first if state is empty
        val serverId = activeServerId()
        if (_startupConfig.value == null) {
            configCache.loadStartupConfig()?.let { cached ->
                setStartupConfig(cached, serverId)
            }
        }

        val result = safeApiCall {
            val config = configApi.getStartupConfig()
            // Answered after a server switch: it describes the old server, so neither publish nor cache it.
            if (activeServerId() != serverId) return@safeApiCall config
            val published = setStartupConfig(config, serverId) ?: config
            _startupConfigRefreshes.tryEmit(published)
            configCache.saveStartupConfig(config)
            logConfigSnapshot(published)
            published
        }

        // On network failure, return cached data if available
        if (result is Result.Error) {
            val cached = _startupConfig.value
            if (cached != null) {
                Logger.d { "Using cached startup config (network unavailable)" }
                return Result.Success(cached)
            }
        }
        return result
    }

    override suspend fun fetchEndpoints(): Result<Map<String, EndpointConfig>> {
        val serverId = activeServerId()
        if (_endpointConfigs.value.isEmpty()) {
            configCache.loadEndpointConfigs()?.let { cached ->
                _endpointConfigs.value = cached
            }
        }

        val result = safeApiCall {
            val endpoints = configApi.getEndpoints()
            if (activeServerId() != serverId) return@safeApiCall endpoints
            _endpointConfigs.value = endpoints
            configCache.saveEndpointConfigs(endpoints)
            endpoints
        }

        if (result is Result.Error) {
            val cached = _endpointConfigs.value
            if (cached.isNotEmpty()) {
                Logger.d { "Using cached endpoint configs (network unavailable)" }
                return Result.Success(cached)
            }
        }
        return result
    }

    override suspend fun fetchModels(): Result<Map<String, List<String>>> {
        val serverId = activeServerId()
        if (_availableModels.value.isEmpty()) {
            configCache.loadAvailableModels()?.let { cached ->
                _availableModels.value = cached.normalizedModels()
            }
        }

        val result = safeApiCall {
            val models = configApi.getModels().normalizedModels()
            if (activeServerId() != serverId) return@safeApiCall models
            _availableModels.value = models
            configCache.saveAvailableModels(models)
            models
        }

        if (result is Result.Error) {
            val cached = _availableModels.value
            if (cached.isNotEmpty()) {
                Logger.d { "Using cached models (network unavailable)" }
                return Result.Success(cached)
            }
        }
        return result
    }

    /**
     * Agents come from `/api/agents`: an `agents` key or a repeated model here duplicates a model
     * selector LazyColumn key, which crashes (#541). Assistants endpoints are dropped too: they are
     * reached through assistants, not raw models, and no client route sends to them.
     */
    private fun Map<String, List<String>>.normalizedModels(): Map<String, List<String>> =
        filterKeys { it != EndpointConstants.AGENTS && !isAssistantsEndpoint(it) }
            .mapValues { (_, models) -> models.distinct() }

    /**
     * Checks the backend version against the supported version. See [detectVersion] for how the
     * version is resolved (config `version` field, else the build commit).
     *
     * If the version can't be determined, the check passes (fail-open) with
     * [VersionCheckResult.backendVersion] = null and [VersionCheckResult.isCompatible] = true.
     */
    override suspend fun checkBackendVersion(): Result<VersionCheckResult> {
        val serverId = activeServerId()
        return safeApiCall {
            // Early UI seed: resolve the version from the persisted config up front so version-gated
            // UI (the drawer's Projects section, pin) is already in place before the user opens the
            // drawer, rather than popping in a beat later once the network fetch below returns.
            // buildInfo.commit lives in the cached config, so this resolves without auth or network.
            // Intentionally does NOT populate _startupConfig — the authoritative pass below still runs
            // a fresh fetch (so a server that changed versions between sessions is detected) and
            // overwrites this; StateFlow conflation means an unchanged version won't re-emit.
            if (_detectedBackend.value == null) {
                configCache.loadStartupConfig()?.let { seed ->
                    detectVersion(seed)?.let { publishDetectedBackend(it) }
                }
            }

            // Authoritative pass: fetch a fresh config (fetchStartupConfig falls back to the cache when
            // offline) so a server that changed versions between sessions is picked up, then re-detect
            // and publish. buildInfo.commit is present in every v0.8.7+ config — cached or fresh,
            // authenticated or not — so a single fetch is enough; no auth re-fetch is needed.
            val config = (fetchStartupConfig() as? Result.Success)?.data ?: _startupConfig.value
            val detected = detectVersion(config)
            val detectedVersion = detected?.version

            val supported = BackendVersion.SUPPORTED_BACKEND_VERSION
            // A partial sync pins an untagged upstream commit, so the target reads
            // "0.8.7+dev.6c97a7f4". That suffix is build provenance for the Diag record below —
            // in the mismatch dialog it is noise the user can't act on, so the published value
            // drops it and reads as the plain release line the app targets.
            val supportedDisplay = BackendVersion.parse(supported)?.toString() ?: supported

            if (activeServerId() == serverId) publishDetectedBackend(detected)

            // Re-emit the config snapshot now that the backend version is resolved, so the export's
            // version-mismatch signal is accurate (the first snapshot ran before detection).
            config?.let { logConfigSnapshot(it) }

            if (detectedVersion != null) {
                val compatible = BackendVersion.isCompatible(supported, detectedVersion)
                // Dedicated structured record emitted the moment the version is resolved, carrying the
                // compatibility verdict — greppable by tag for triage (versions are server software
                // facts, not PII). The holistic ServerConfig snapshot above also includes the version.
                Diag.i(
                    "BackendVersion",
                    attrs = mapOf(
                        "detectedBackendVersion" to detectedVersion,
                        "supportedBackendVersion" to supported,
                        "compatible" to compatible.toString(),
                    ),
                ) { "backend version detected" }
                VersionCheckResult(
                    backendVersion = detectedVersion,
                    supportedVersion = supportedDisplay,
                    isCompatible = compatible,
                )
            } else {
                Diag.i(
                    "BackendVersion",
                    attrs = mapOf(
                        "detectedBackendVersion" to "unknown",
                        "supportedBackendVersion" to supported,
                        "compatible" to "true",
                    ),
                ) { "backend version could not be determined" }
                VersionCheckResult(
                    backendVersion = null,
                    supportedVersion = supportedDisplay,
                    isCompatible = true,
                )
            }
        }
    }

    /**
     * Resolves the backend identity from a startup config, in order:
     * 1. the build commit (`buildInfo.commit`) looked up in the baked [BackendCommitMap] — the
     *    primary signal, and the only exact one (LibreChat has no version endpoint), covering tagged
     *    official/rc images AND untagged dev builds (classification + commit date let
     *    `BackendVersion.supportsFeature` gate features a dev build carries even though its
     *    package.json still reports the previous release). Every version string below is secondary.
     * 2. the explicit `version` field (future-proof — not yet emitted by any release; yields
     *    [BackendBuildClass.UNKNOWN] with no commit date),
     * 3. for a commit the map has never seen (a server upgraded past the pin),
     *    [UnmappedBuildDetection]: a version-tag `buildInfo.branch`, else a `buildInfo.buildDate`
     *    after the pinned commit's date.
     * Null when none resolves.
     */
    private suspend fun detectVersion(config: StartupConfig?): DetectedBackend? {
        val buildInfo = config?.buildInfo
        val commit = buildInfo?.commit
        if (commit != null) {
            // First lookup lazily parses the baked ~1000-entry table; run it (and the O(1) lookups)
            // off the caller thread so the parse never janks the post-auth main-thread moment.
            val resolved = withContext(dispatcher) {
                BackendCommitMap.versionForCommit(commit)?.let { version ->
                    DetectedBackend(
                        version = version,
                        classification = when (BackendCommitMap.classificationForCommit(commit)) {
                            "OFFICIAL" -> BackendBuildClass.OFFICIAL
                            "RC" -> BackendBuildClass.RC
                            "DEV" -> BackendBuildClass.DEV
                            else -> BackendBuildClass.UNKNOWN
                        },
                        commitDate = BackendCommitMap.dateForCommit(commit),
                    )
                }
            }
            if (resolved != null) {
                Diag.i(
                    "BackendVersion",
                    attrs = mapOf(
                        "resolvedVia" to "buildInfo.commit",
                        "commit" to (buildInfo.commitShort ?: commit),
                        "classification" to resolved.classification.name,
                        "commitDate" to (resolved.commitDate ?: "unknown"),
                        "version" to resolved.version,
                    ),
                ) { "backend version resolved from build commit" }
                return resolved
            }
        }
        config?.version?.trimStart('v', 'V')?.takeIf { it.isNotBlank() }?.let {
            return DetectedBackend(version = it)
        }
        // The build-date fallback reads BackendCommitMap too, which a config without a commit has
        // not parsed yet: keep that first parse off the caller thread as well.
        val unmapped = withContext(dispatcher) {
            UnmappedBuildDetection.detect(branch = buildInfo?.branch, buildDate = buildInfo?.buildDate)
        }
        if (unmapped != null) {
            Diag.i(
                "BackendVersion",
                attrs = mapOf(
                    "resolvedVia" to if (unmapped.classification == BackendBuildClass.DEV) "buildInfo.buildDate" else "buildInfo.branch",
                    "commit" to (buildInfo?.commitShort ?: commit ?: "none"),
                    "classification" to unmapped.classification.name,
                    "version" to unmapped.version,
                ),
            ) { "backend version placed from an unmapped build" }
        }
        return unmapped
    }

    override suspend fun getCategories(): Result<List<Category>> = safeApiCall {
        configApi.getCategories()
    }

    private companion object {
        const val CONFIG_PATH = "/api/config"

        /** Enough for http → https → www. */
        const val MAX_SERVER_REDIRECTS = 3
        const val NOT_LIBRECHAT_MESSAGE = "This doesn't appear to be a LibreChat server"
        val ACTIONABLE_KINDS = setOf(FailureKind.AccessGateway, FailureKind.Tls)
    }
}
