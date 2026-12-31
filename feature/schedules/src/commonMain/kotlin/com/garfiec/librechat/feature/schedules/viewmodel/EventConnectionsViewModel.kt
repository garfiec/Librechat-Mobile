package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.getOrNull
import com.garfiec.librechat.core.data.acl.AclController
import com.garfiec.librechat.core.data.acl.AclPolicy
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.EventAutomationRepository
import com.garfiec.librechat.core.data.repository.EventSetupRepository
import com.garfiec.librechat.core.data.repository.IntegrationsRepository
import com.garfiec.librechat.core.data.repository.PermissionsRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.model.events.AGENT_EVENTS_NOT_SUPPORTED
import com.garfiec.librechat.core.model.events.EventProviders
import com.garfiec.librechat.core.model.events.EventSetupConnection
import com.garfiec.librechat.core.model.events.EventSource
import com.garfiec.librechat.core.model.events.EventSourceSecret
import com.garfiec.librechat.core.model.events.runsAgentEvents
import com.garfiec.librechat.core.model.integration.IntegrationAccount
import com.garfiec.librechat.core.model.integration.IntegrationAccountStatuses
import com.garfiec.librechat.core.model.integration.IntegrationFeatures
import com.garfiec.librechat.core.model.integration.IntegrationList
import com.garfiec.librechat.core.model.integration.IntegrationProviders
import com.garfiec.librechat.core.model.mcp.McpOAuthOutcome
import com.garfiec.librechat.core.ui.components.acl.AclSharingActions
import com.garfiec.librechat.feature.schedules.viewmodel.EventSetupNotice.Kind
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Event connections: GitHub and Linear apps (installed in the browser, where the web app finishes
 * them), the user's own GitHub accounts, and webhook sources. [access] edits who may use one.
 */
@Suppress("TooManyFunctions")
class EventConnectionsViewModel(
    private val repository: EventSetupRepository,
    private val automations: EventAutomationRepository,
    private val integrations: IntegrationsRepository,
    private val userRepository: UserRepository,
    private val configRepository: ConfigRepository,
    permissionsRepository: PermissionsRepository,
    roleRepository: RoleRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(EventConnectionsUiState())
    val uiState: StateFlow<EventConnectionsUiState> = _uiState.asStateFlow()

    private val manages = MutableStateFlow(false)
    val access =
        AclController(AclPolicy.EventConnection, permissionsRepository, roleRepository, viewModelScope, manages)
    val accessActions = AclSharingActions(
        onPublicChange = access::setPublic,
        onPublicRoleChange = access::setPublicRole,
        onSearchQueryChange = access::onSearchQueryChange,
        onGrant = access::grant,
        onRevoke = access::revoke,
        onRoleChange = access::setRole,
        onGrantRoleChange = access::setGrantRole,
        onRetry = access::retry,
    )

    /** One read at a time, so one begun before a write can't land after the read that follows it. */
    private val loading = Mutex()

    /** The server runs events at all; without them its routes aren't there to ask. */
    private var runsEvents = false

    /** The connections there were when the browser was opened: another one came from it. */
    private var known: Set<String> = emptySet()

    /** A removed personal account stays listed, as suspended, until the server has taken its webhooks down. */
    private var removed: Set<String> = emptySet()

    init {
        viewModelScope.launch {
            configRepository.startupConfig.filterNotNull()
                .map { it.runsAgentEvents() }
                .distinctUntilChanged()
                .onEach { runsEvents = it }
                .collect { on -> if (on) load() else _uiState.update { it.copy(isLoaded = true, notOffered = true) } }
        }
        viewModelScope.launch {
            val server = configRepository.serverUrl.first().trimEnd('/')
            _uiState.update { it.copy(server = server) }
        }
    }

    /** On every return to the screen, the one from the browser among them. */
    fun refresh() {
        if (runsEvents && !loading.isLocked) viewModelScope.launch { load() }
    }

    /** Asks for the provider's page; [installed] connects an app that is on the account already. */
    fun connect(provider: String, installed: Boolean) = work {
        when (val result = repository.install(provider)) {
            is Result.Success -> openInBrowser(provider, if (installed) result.data.authorize else result.data.url)
            is Result.Error -> say(result.setupNotice(provider))
            is Result.Loading -> Unit
        }
    }

    fun consumeUrl() = _uiState.update { it.copy(openUrl = null) }

    /** No browser took the page, so nothing will arrive from it. */
    fun onBrowserFailed() = _uiState.update { it.copy(awaiting = null, notice = EventSetupNotice(Kind.FAILED)) }

    fun stopAwaiting() = _uiState.update { it.copy(awaiting = null) }

    fun dismissArrived() = _uiState.update { it.copy(arrived = null) }

    /** [token] is sent once and kept nowhere; [onAdded] closes the form. */
    fun addToken(token: String, name: String, onAdded: () -> Unit) = work {
        when (val result = repository.addToken(token.trim(), name.trim().ifEmpty { null })) {
            is Result.Success -> {
                onAdded()
                added(result.data)
            }
            is Result.Error -> _uiState.update { it.copy(formError = result.setupNotice(EventProviders.GITHUB)) }
            is Result.Loading -> Unit
        }
    }

    fun clearFormError() = _uiState.update { it.copy(formError = null) }

    /** Signs in to GitHub, on the server's own page for it where it has one. */
    fun signIn() {
        val page = _uiState.value.setup?.tokenSignIn
        if (page != null) {
            openInBrowser(EventProviders.GITHUB, page)
            return
        }
        work {
            when (val result = integrations.connect(IntegrationProviders.GITHUB, GITHUB, listOf(IntegrationFeatures.EVENTS))) {
                is Result.Success -> _uiState.update { it.copy(signIn = result.data) }
                is Result.Error -> say(EventSetupNotice(Kind.FAILED))
                is Result.Loading -> Unit
            }
        }
    }

    /** The sign-in page ended. An account it added is used at once, as on the web. */
    fun onSignInOutcome(outcome: McpOAuthOutcome) {
        val before = _uiState.value.unusedAccounts.map { it.id }.toSet()
        _uiState.update { it.copy(signIn = null) }
        integrations.onSignInEnded()
        if (outcome is McpOAuthOutcome.Error) say(EventSetupNotice(Kind.FAILED))
        viewModelScope.launch {
            load()
            _uiState.value.unusedAccounts.firstOrNull { it.id !in before }?.let(::useAccount)
        }
    }

    fun useAccount(account: GitHubAccount) = work {
        when (val result = repository.addAccount(account.id)) {
            is Result.Success -> added(result.data)
            is Result.Error -> {
                say(result.setupNotice(EventProviders.GITHUB))
                load()
            }
            is Result.Loading -> Unit
        }
    }

    fun setSuspended(connection: EventSetupConnection, suspended: Boolean) =
        write(connection.id, connection.provider) { repository.setSuspended(connection.id, suspended) }

    fun askToRemove(connection: EventSetupConnection) = askToRemove(EventRemoval(connection = connection))

    fun askToRemove(source: EventSource) = askToRemove(EventRemoval(source = source))

    private fun askToRemove(removal: EventRemoval) {
        _uiState.update { it.copy(removal = removal) }
        viewModelScope.launch {
            val usage = repository.usage(removal.id)
            _uiState.update { state ->
                val open = state.removal?.takeIf { it.id == removal.id } ?: return@update state
                state.copy(removal = open.copy(usage = usage.getOrNull(), usageFailed = usage is Result.Error))
            }
        }
    }

    fun cancelRemoval() = _uiState.update { it.copy(removal = null) }

    fun confirmRemoval() {
        val removal = _uiState.value.removal ?: return
        cancelRemoval()
        write(removal.id, removal.connection?.provider ?: EventProviders.WEBHOOK) {
            val result = removal.connection?.let { repository.remove(it) } ?: repository.removeSource(removal.id)
            if (result is Result.Success) removed = removed + removal.id
            result
        }
    }

    /** [onAdded] closes the form: the new source's secret takes its place. */
    fun addSource(name: String, onAdded: () -> Unit) = work {
        mint(
            result = repository.addSource(name.trim()),
            onRefused = { notice -> _uiState.update { it.copy(formError = notice) } },
            onMinted = onAdded,
        )
    }

    /** [onAnswered] closes the question, which keeps the page open until then: leaving it would lose the secret. */
    fun rotateSecret(source: EventSource, onAnswered: () -> Unit) = work {
        val result = repository.rotateSecret(source.id)
        onAnswered()
        mint(result, onRefused = ::say, unconfirmed = Kind.ROTATION_UNCONFIRMED)
    }

    fun retireSecret(source: EventSource) = write(source.id, EventProviders.WEBHOOK) { repository.retireSecret(source.id) }

    fun onSecretSaved() = _uiState.update { it.copy(secret = null) }

    fun openAccess(resourceId: String) {
        dismissArrived()
        access.open(resourceId)
    }

    /** A share changes who owns a connection, and what this user may do with it. */
    fun closeAccess() {
        access.close()
        refresh()
    }

    fun consumeNotice() = _uiState.update { it.copy(notice = null) }

    private fun say(notice: EventSetupNotice) = _uiState.update { it.copy(notice = notice) }

    private suspend fun added(connection: EventSetupConnection) {
        // One added here isn't the one the browser is out for.
        known = known + connection.id
        say(EventSetupNotice(Kind.ADDED, connection.displayName))
        load()
    }

    private suspend fun mint(
        result: Result<EventSourceSecret>,
        onRefused: (EventSetupNotice) -> Unit,
        onMinted: () -> Unit = {},
        unconfirmed: Kind = Kind.SECRET_UNCONFIRMED,
    ) {
        when (result) {
            is Result.Success -> {
                onMinted()
                _uiState.update { it.copy(secret = result.data) }
            }
            is Result.Error -> onRefused(
                // Without an answer the secret may exist, unseen.
                if (result.exception is ApiException) result.setupNotice(EventProviders.WEBHOOK) else EventSetupNotice(unconfirmed),
            )
            is Result.Loading -> Unit
        }
        load()
    }

    private fun openInBrowser(provider: String, url: String) {
        if (!url.startsWith("https://", ignoreCase = true)) {
            say(EventSetupNotice(Kind.FAILED))
            return
        }
        known = _uiState.value.setup?.connections.orEmpty().map { it.id }.toSet()
        _uiState.update { it.copy(openUrl = url, awaiting = provider, arrived = null) }
    }

    private fun work(block: suspend () -> Unit) {
        if (_uiState.value.isWorking) return
        _uiState.update { it.copy(isWorking = true, formError = null) }
        viewModelScope.launch {
            block()
            _uiState.update { it.copy(isWorking = false) }
        }
    }

    private fun write(id: String, provider: String, block: suspend () -> Result<*>) {
        if (id in _uiState.value.busyIds) return
        _uiState.update { it.copy(busyIds = it.busyIds + id) }
        viewModelScope.launch {
            val result = block()
            // Either way: a refused write leaves the server's copy authoritative.
            load()
            _uiState.update {
                it.copy(busyIds = it.busyIds - id, notice = (result as? Result.Error)?.setupNotice(provider) ?: it.notice)
            }
        }
    }

    private suspend fun load() = loading.withLock { readAll() }

    private suspend fun readAll() = coroutineScope {
        val granted = when (val result = repository.access()) {
            is Result.Success -> result.data
            is Result.Error -> {
                val clustered = result.eventErrorCode == AGENT_EVENTS_NOT_SUPPORTED
                _uiState.update { it.copy(isLoaded = true, notOffered = clustered, loadFailed = !clustered) }
                return@coroutineScope
            }
            is Result.Loading -> return@coroutineScope
        }
        manages.value = granted.manage
        if (!granted.canList) {
            _uiState.update { it.copy(access = granted, isLoaded = true, notOffered = true) }
            return@coroutineScope
        }
        val sources = async { repository.sources() }
        val own = if (granted.use == true) async { automations.list() } else null
        val dead = if (granted.read) async { repository.deadLetters(limit = 1, offset = 0) } else null
        val user = if (_uiState.value.userId == null) async { userRepository.getUser() } else null
        val accounts = async { integrations.list() }
        val connections = repository.connections()
        val listed = connections.getOrNull()?.let { read -> read.copy(connections = read.connections.filter { it.id !in removed }) }
        val github = accounts.await().getOrNull()
        val sourcesRead = sources.await()
        val usedBy = own?.await()?.getOrNull()?.subscriptions?.groupingBy { it.connection }?.eachCount()
        val deadLetters = dead?.await()?.getOrNull()?.total
        val signedIn = user?.await()?.getOrNull()
        _uiState.update { state ->
            val setup = listed ?: state.setup
            val arrived = listed?.connections?.firstOrNull { it.provider == state.awaiting && it.id !in known }
            state.copy(
                access = granted,
                isLoaded = true,
                notOffered = false,
                loadFailed = false,
                setup = setup,
                connectionsFailed = connections is Result.Error,
                sources = sourcesRead.getOrNull() ?: state.sources,
                sourcesFailed = sourcesRead is Result.Error,
                usedBy = usedBy ?: state.usedBy,
                deadLetters = deadLetters ?: state.deadLetters,
                account = signedIn?.let { it.email.ifBlank { it.username } } ?: state.account,
                userId = signedIn?.id ?: state.userId,
                canSignIn = setup?.tokens == true && (setup.tokenSignIn != null || github.offersEvents()),
                unusedAccounts = if (setup?.tokens == true) github.unused(setup.connections) else emptyList(),
                awaiting = if (arrived == null) state.awaiting else null,
                arrived = arrived?.takeUnless { it.isPersonal } ?: state.arrived,
                notice = arrived?.takeIf { it.isPersonal }?.let { EventSetupNotice(Kind.ADDED, it.displayName) } ?: state.notice,
            )
        }
    }

    private fun IntegrationList?.offersEvents(): Boolean =
        this?.providers.orEmpty().any { it.provider == IntegrationProviders.GITHUB && IntegrationFeatures.EVENTS in it.features }

    private fun IntegrationList?.unused(connections: List<EventSetupConnection>): List<GitHubAccount> {
        val used = connections.mapNotNull { it.integration }.toSet()
        return this?.accounts.orEmpty().filter { it.servesEvents && it.id !in used }.map { GitHubAccount(it.id, it.displayName) }
    }

    private val IntegrationAccount.servesEvents: Boolean
        get() = provider == IntegrationProviders.GITHUB && status == IntegrationAccountStatuses.ACTIVE &&
            features[IntegrationFeatures.EVENTS] == true

    private companion object {
        const val GITHUB = "GitHub"
    }
}
