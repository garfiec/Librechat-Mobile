package com.garfiec.librechat.feature.auth.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.extensions.serverHostLabel
import com.garfiec.librechat.core.common.identity.cleanServerUrl
import com.garfiec.librechat.core.common.identity.serverOrigin
import com.garfiec.librechat.core.common.result.AccessGatewayException
import com.garfiec.librechat.core.common.result.CertificateProblem
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.certificateProblem
import com.garfiec.librechat.core.common.result.suspendRunCatching
import com.garfiec.librechat.core.data.datastore.AccountEntry
import com.garfiec.librechat.core.data.datastore.AccountRoster
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.gate.GateAccess
import com.garfiec.librechat.core.data.gate.GateSignInResult
import com.garfiec.librechat.core.data.repository.AccountSwitcher
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.HeaderWriteResult
import com.garfiec.librechat.core.data.repository.ServerProbeFailure
import com.garfiec.librechat.core.data.repository.ServerRepository
import com.garfiec.librechat.core.data.repository.ServerResolution
import com.garfiec.librechat.core.model.auth.DEFAULT_GATE_CLIENT_ID
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.server.ClientCertificateImportError
import com.garfiec.librechat.core.network.client.CertificateTrustRegistry
import com.garfiec.librechat.core.network.client.ClientCertificateStore
import com.garfiec.librechat.core.network.client.CustomHeaderRules
import com.garfiec.librechat.core.network.client.ServerTrustStore
import com.garfiec.librechat.core.ui.certificates.TrustChoice
import com.garfiec.librechat.core.ui.certificates.certificateDetails
import com.garfiec.librechat.core.ui.components.CustomHeaderRow
import com.garfiec.librechat.core.ui.components.toPairs
import com.garfiec.librechat.feature.auth.screen.GatePageSession
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal fun knownServersOf(entries: List<AccountEntry>): List<KnownServer> =
    entries.groupBy { it.serverUrl }
        .entries
        .sortedByDescending { (_, accounts) -> accounts.maxOf { it.lastActiveAt } }
        .map { (url, accounts) ->
            KnownServer(
                url = url,
                label = serverLabel(url),
                host = url.serverHostLabel(),
                accountCount = accounts.size,
            )
        }

/**
 * Validates a server URL and selects it for the sign-in flow.
 *
 * The address is found before anything is stored: [ConfigRepository.resolveServer] probes the cleaned
 * address, and when that path answers but isn't LibreChat, the bare origin — so a pasted page under a
 * host-root deployment (`https://host/some/page`) still connects, while a deployment served under a
 * path (`https://host/librechat`) is kept as typed. Whichever answered is what gets stored and shown
 * in the field. Two modes for the commit:
 *
 * - **Normal** (`addAccount = false`): the pre-login screen. Sets the process-global server URL and
 *   publishes + caches the config.
 * - **Add-account** (`addAccount = true`): reached from the account switcher while another account
 *   is live. Must never touch the live account's state: the URL goes into a pending add session
 *   ([AccountSwitcher.beginAdd]) instead of the global store, and the config and typed headers ride
 *   on that session instead of being published or stored. The field starts empty; the live
 *   server is the first of [ServerUrlUiState.knownServers]. With a [reauthAccountId], the signed-out
 *   account the user picked, it connects to that account's server on its own.
 */
@Suppress("TooManyFunctions") // one entry point per user action on the screen, its headers and its gate
class ServerUrlViewModel(
    private val serverDataStore: ServerDataStore,
    private val serverRepository: ServerRepository,
    private val configRepository: ConfigRepository,
    private val accountSwitcher: AccountSwitcher,
    private val accountRoster: AccountRoster,
    private val savedStateHandle: SavedStateHandle,
    private val addAccount: Boolean = false,
    private val reauthAccountId: String? = null,
    private val cleartextBlockedForDomainNames: Boolean = platformBlocksCleartextToDomainNames,
    private val gateAccess: GateAccess? = null,
    private val certificateTrust: CertificateTrustRegistry = CertificateTrustRegistry(),
    private val trustStore: ServerTrustStore = ServerTrustStore(),
    private val clientCertStore: ClientCertificateStore = ClientCertificateStore(),
    private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ServerUrlUiState())
    val uiState: StateFlow<ServerUrlUiState> = _uiState.asStateFlow()

    /**
     * Whether the user has edited a header row. Gates the save at Connect: the editor starts empty
     * (always in add mode, and in normal mode until the store resolves), so an unconditional write
     * would mean "empty editor" == "delete this server's credential".
     */
    private var headersEdited = false

    /** Whether the user has interacted at all, which makes the async prefill stale rather than late. */
    private var userEdited = false

    private val prefill: Job

    init {
        restoreDraft()
        viewModelScope.launch {
            accountRoster.entriesFlow().collect { entries ->
                _uiState.value = _uiState.value.copy(knownServers = knownServersOf(entries))
            }
        }
        viewModelScope.launch {
            clientCertStore.configured.collect { configured ->
                val endpoint = resolveClientCertEndpoint(_uiState.value.url)
                _uiState.value = _uiState.value.copy(
                    clientCertEndpoint = endpoint,
                    clientCertificate = endpoint?.let(configured::get),
                )
            }
        }
        prefill = viewModelScope.launch {
            if (addAccount) {
                if (reauthAccountId == null) return@launch
                val account = accountRoster.snapshot().entries.firstOrNull { it.accountId == reauthAccountId }
                if (account != null && !userEdited) {
                    // Past the http warning: this address was confirmed when the account was added.
                    selectServer(account.serverUrl)
                    doValidateAndConnect(account.serverUrl)
                }
                return@launch
            }
            // awaitBaseUrl (not getBaseUrl) so a cold-start relaunch doesn't read "" before
            // ServerDataStore's async warm-up resolves, which would skip pre-filling the saved URL.
            val existingUrl = serverDataStore.awaitBaseUrl()
            if (existingUrl.isBlank()) return@launch
            val savedHeaders = serverRepository.headersForServer(existingUrl)
            // Both awaits above can outlast the first frame, and `headersForServer` adds a second
            // suspension on the header store's own warm-up. By the time they resolve the user may
            // already be typing — applying the prefill then overwrites a URL or a freshly rotated
            // token with the stale persisted set, and can collapse the section back shut.
            if (userEdited) return@launch
            val endpoint = resolveClientCertEndpoint(existingUrl)
            val savedClientCert = endpoint?.let { clientCertStore.configured.value[it] }
            _uiState.value = _uiState.value.copy(
                url = existingUrl,
                customHeaders = savedHeaders.orEmpty().map { (name, value) -> CustomHeaderRow(name, value) },
                // Auto-expand when headers or a client certificate already exist, so a saved
                // credential is never invisible — and equally when headers could not be read.
                showAdvanced = savedHeaders == null || savedHeaders.isNotEmpty() || savedClientCert != null,
                // Null is "could not read", not "none configured": an unlabelled empty editor would
                // read as the credential having been lost.
                headersLoadFailed = savedHeaders == null,
                clientCertEndpoint = endpoint,
                clientCertificate = savedClientCert,
            )
        }
    }

    /**
     * Connects to a known server in one tap, with the headers already stored for [url]. The editor is
     * reset first: rows in it belong to another server, and Connect would file them under this one.
     */
    fun connectTo(url: String) {
        selectServer(url)
        validateAndConnect()
    }

    private fun selectServer(url: String) {
        userEdited = true
        headersEdited = false
        GatePageSession.drop()
        val endpoint = resolveClientCertEndpoint(url)
        _uiState.value = _uiState.value.copy(
            url = url,
            error = null,
            showAdvanced = false,
            customHeaders = emptyList(),
            headerError = null,
            headersLoadFailed = false,
            headersSaveFailure = null,
            gate = null,
            clientCertEndpoint = endpoint,
            clientCertificate = endpoint?.let { clientCertStore.configured.value[it] },
        )
        saveDraft()
    }

    fun onUrlChanged(url: String) {
        // Deliberately does not re-key the saved headers: this fires per keystroke, and deriveServerId
        // throws on partial input. The header set is committed against the final URL on Connect.
        userEdited = true
        GatePageSession.drop()
        val endpoint = resolveClientCertEndpoint(url)
        _uiState.value = _uiState.value.copy(
            url = url,
            error = null,
            gate = null,
            clientCertEndpoint = endpoint,
            clientCertificate = endpoint?.let { clientCertStore.configured.value[it] },
        )
        saveDraft()
    }

    /**
     * What the user typed outlives the process, header values included: Android may kill it while
     * the user is in another app copying a gateway secret. Written on every edit, read once in init.
     */
    private fun saveDraft() {
        val state = _uiState.value
        val draft = ServerUrlDraft(state.url, state.customHeaders.map { SavedHeader(it.name, it.value) }, headersEdited)
        savedStateHandle[KEY_DRAFT] = Json.encodeToString(ServerUrlDraft.serializer(), draft)
    }

    private fun restoreDraft() {
        val raw = savedStateHandle.get<String>(KEY_DRAFT) ?: return
        val draft = runCatching { Json.decodeFromString(ServerUrlDraft.serializer(), raw) }.getOrNull() ?: return
        userEdited = true
        headersEdited = draft.headersEdited
        val endpoint = resolveClientCertEndpoint(draft.url)
        val savedClientCert = endpoint?.let { clientCertStore.configured.value[it] }
        _uiState.value = _uiState.value.copy(
            url = draft.url,
            customHeaders = draft.headers.map { CustomHeaderRow(it.name, it.value) },
            // Open after a removal too: Connect will clear the stored headers, which must stay visible.
            showAdvanced = draft.headersEdited || draft.headers.isNotEmpty() || savedClientCert != null,
            clientCertEndpoint = endpoint,
            clientCertificate = savedClientCert,
        )
    }

    /**
     * Retires the one-shot navigation signal once the host has acted on it.
     *
     * Without this the flag stays latched for the ViewModel's whole life, and the screen's
     * `LaunchedEffect(isValidated)` re-fires the moment the entry is re-composed. Popping BACK onto
     * this screen therefore navigated straight forward again — in add-account mode that made the
     * flow impossible to leave by any means short of killing the app, since the ViewModel survives
     * in the nav back stack. Same shape as `TermsViewModel.consumeAccepted`.
     */
    fun consumeValidated() {
        _uiState.value = _uiState.value.copy(isValidated = false)
    }

    fun toggleAdvanced() {
        _uiState.value = _uiState.value.copy(showAdvanced = !_uiState.value.showAdvanced)
    }

    fun addHeaderRow() {
        markHeadersEdited()
        _uiState.value = _uiState.value.copy(
            customHeaders = _uiState.value.customHeaders + CustomHeaderRow(),
            headerError = null,
            headersSaveFailure = null,
        )
        saveDraft()
    }

    fun removeHeaderRow(index: Int) {
        val current = _uiState.value.customHeaders
        if (index !in current.indices) return
        markHeadersEdited()
        _uiState.value = _uiState.value.copy(
            customHeaders = current.filterIndexed { i, _ -> i != index },
            headerError = null,
            headersSaveFailure = null,
        )
        saveDraft()
    }

    private fun markHeadersEdited() {
        headersEdited = true
        userEdited = true
    }

    fun onHeaderNameChanged(index: Int, name: String) = updateHeader(index) { it.copy(name = name) }

    fun onHeaderValueChanged(index: Int, value: String) = updateHeader(index) { it.copy(value = value) }

    private fun updateHeader(index: Int, transform: (CustomHeaderRow) -> CustomHeaderRow) {
        val current = _uiState.value.customHeaders
        if (index !in current.indices) return
        markHeadersEdited()
        _uiState.value = _uiState.value.copy(
            customHeaders = current.mapIndexed { i, field -> if (i == index) transform(field) else field },
            // Clear the rejection as soon as the user edits: leaving it pinned to a stale index would
            // point at the wrong row after an add/remove. The store-level failure goes for a second
            // reason — it masks the load warning, so leaving it up hides the explanation for the very
            // situation the user is typing their way out of.
            headerError = null,
            headersSaveFailure = null,
        )
        saveDraft()
    }

    /**
     * Trusts a certificate for the server whose certificate was just rejected, then connects again.
     * A file holding no certificate is reported on the error instead.
     */
    fun trustAndConnect(trust: CertificateTrust) {
        val tls = _uiState.value.error as? ServerUrlError.Tls ?: return
        val endpoint = CertificateTrustRegistry.httpsEndpointKey(cleanServerUrl(_uiState.value.url)) ?: return
        val trusted = when (trust) {
            is CertificateTrust.Presented -> trustStore.trustPresented(endpoint, trust.choice.kind, trust.choice.sha256, certificateTrust)
            is CertificateTrust.File -> trust.bytes != null && trustStore.trustFile(endpoint, trust.bytes)
            CertificateTrust.AcceptChange -> {
                trustStore.acceptChange(endpoint)
                true
            }
        }
        if (trusted) {
            validateAndConnect()
        } else {
            _uiState.value = _uiState.value.copy(error = tls.copy(fileUnreadable = trust is CertificateTrust.File))
        }
    }

    suspend fun importClientCertificate(bytes: ByteArray, password: String): ClientCertificateImportError? {
        val endpoint = resolveClientCertEndpoint(_uiState.value.url) ?: return ClientCertificateImportError.InvalidFile
        return withContext(ioDispatcher) { clientCertStore.importPkcs12(endpoint, bytes, password) }
    }

    suspend fun selectSystemClientCertificate(alias: String): ClientCertificateImportError? {
        val endpoint = resolveClientCertEndpoint(_uiState.value.url) ?: return ClientCertificateImportError.KeyChainUnavailable
        return withContext(ioDispatcher) { clientCertStore.selectSystemAlias(endpoint, alias) }
    }

    fun removeClientCertificate() {
        val endpoint = resolveClientCertEndpoint(_uiState.value.url) ?: return
        clientCertStore.remove(endpoint)
    }

    fun validateAndConnect() {
        val url = cleanServerUrl(_uiState.value.url)
        if (url.isBlank()) {
            _uiState.value = _uiState.value.copy(error = ServerUrlError.EmptyUrl)
            return
        }

        // Show warning dialog if user enters an HTTP URL
        if (url.startsWith("http://", ignoreCase = true)) {
            if (cleartextBlockedForDomainNames && hostIsQualifiedDomainName(url)) {
                _uiState.value = _uiState.value.copy(error = ServerUrlError.Cleartext)
                return
            }
            _uiState.value = _uiState.value.copy(showHttpWarning = true)
            return
        }

        // Auto-add https:// if no scheme provided
        val normalizedUrl = if (!url.startsWith("http://", ignoreCase = true) &&
            !url.startsWith("https://", ignoreCase = true)
        ) {
            "https://$url"
        } else {
            url
        }

        // Show the address that is actually being stored, so a stripped page path is not a surprise.
        _uiState.value = _uiState.value.copy(url = normalizedUrl)
        doValidateAndConnect(normalizedUrl)
    }

    fun confirmHttpConnection() {
        val url = cleanServerUrl(_uiState.value.url)
        _uiState.value = _uiState.value.copy(showHttpWarning = false, url = url)
        doValidateAndConnect(url)
    }

    fun dismissHttpWarning() {
        _uiState.value = _uiState.value.copy(showHttpWarning = false)
    }

    private fun doValidateAndConnect(url: String) {
        val headers = _uiState.value.customHeaders.toPairs()
        CustomHeaderRules.firstRejection(headers)?.let { rejection ->
            // Reject before touching the network: a gateway answers a malformed credential with a
            // redirect to its own login page, which surfaces as an opaque "could not reach the
            // server" — the user would have no way to tell a typo from a wrong URL.
            _uiState.value = _uiState.value.copy(
                headerError = HeaderFieldError(rejection.index, rejection.reason),
                showAdvanced = true,
            )
            return
        }

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isLoading = true,
                error = null,
                headerError = null,
                headersSaveFailure = null,
            )

            val typed = CustomHeaderRules.toHeaderMap(headers)
            // Add mode never writes the store: it is keyed by server and feeds every live request, and
            // the URL may be a signed-in server, so a write here would replace (or, from the editor
            // that starts empty by design, delete) a signed-in account's credential. Typed headers ride
            // the probe and the pending session, and AccountSwitcher.completeAdd stores them.
            if (addAccount) {
                val typedForAdd = headersEdited && typed.isNotEmpty()
                val probeHeaders = if (typedForAdd) typed else serverRepository.headersForServer(url).orEmpty()
                resolveAndCommit(url, probeHeaders, probedTyped = typedForAdd)
                return@launch
            }
            // Three rules here, each easy to undo:
            // - Awaited BEFORE the probe below, which is the first request to a gateway-protected
            //   server and must already carry the headers.
            // - Keyed on the normalized `url`, not the raw field text: `http://` and `https://`
            //   derive different serverIds, so the credential would be filed under a server the
            //   app never contacts.
            // - Only when a row was actually edited. An empty map means "delete this server's
            //   headers", and the editor is empty until the store resolves. Clearing is expressed by
            //   removing rows, which sets the flag.
            // Stop on a refusal rather than probing anyway: the probe would go out without the
            // credential, come back as the gateway's login page, and surface as "could not connect
            // to server" — sending the user to re-check a URL that was never the problem, with the
            // typed token silently not stored and every retry failing identically. That includes the
            // store refusing to clear a value it could not read, which this screen does not
            // second-guess: the rule lives in one place and both editors write through it.
            val wroteTyped = headersEdited
            if (wroteTyped) {
                val written = serverRepository.setHeaders(url, typed)
                if (written is HeaderWriteResult.Refused) {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        showAdvanced = true,
                        headersSaveFailure = written.reason,
                    )
                    return@launch
                }
                // A write that landed replaces whatever could not be read, so the warning is spent.
                _uiState.value = _uiState.value.copy(headersLoadFailed = false)
            }

            val probeHeaders = if (wroteTyped) typed else serverRepository.headersForServer(url).orEmpty()
            resolveAndCommit(url, probeHeaders, probedTyped = wroteTyped)
        }
    }

    private suspend fun resolveAndCommit(url: String, probeHeaders: Map<String, String>, probedTyped: Boolean) {
        val candidates = listOf(url, serverOrigin(url)).distinct()
        when (val resolution = configRepository.resolveServer(candidates, probeHeaders)) {
            is ServerResolution.Failed -> {
                GatePageSession.drop()
                // Nothing was stored for this attempt. An add session left over from an earlier,
                // abandoned attempt is dropped so no staged state outlives it.
                if (addAccount) accountSwitcher.cancelAdd()
                val gateBlock = resolution.error.exception as? AccessGatewayException
                val refusedAt = resolution.redirectedTo?.takeIf { resolution.reason == ServerProbeFailure.Tls }
                if (refusedAt != null) moveTo(refusedAt, probeHeaders)
                val serverUrlError = resolution.reason.toServerUrlError(resolution.error)
                    .withCertificate(refusedAt ?: url, certificateTrust, trustStore, clientCertStore)
                when {
                    gateBlock == null || gateAccess == null -> showError(serverUrlError)
                    // Cloudflare Access refusing the user's own Access credential (a service token)
                    // is theirs to fix in those headers; without one, the user signs in on the server.
                    gateBlock.signInAtServer && sendsAccessCredential(probeHeaders) -> showError(serverUrlError)
                    // Access's page sign-in starts at the address the probe was refused at, the server's
                    // `/api/config`, which stays valid for a later sign-in and is behind Access even when
                    // the application covers only some paths; the login URL, when the rejection named it,
                    // only says where. It has no browser sign-in to look for.
                    gateBlock.signInAtServer -> showGate(
                        url,
                        portalUrl = url.trimEnd('/') + "/api/config",
                        shownAt = gateBlock.portalUrl ?: url,
                        browserSignIn = false,
                    )
                    else -> {
                        // A refused stored token (407) names no portal; the one it was signed in at does.
                        val portal = gateBlock.portalUrl ?: gateAccess.signInDetails(url)?.portalUrl
                        if (portal != null) showGate(url, portal) else showError(serverUrlError)
                    }
                }
            }
            is ServerResolution.Resolved -> {
                val winner = resolution.url
                if (addAccount) {
                    // Headers typed, or stored under a pasted page whose origin answered, go with the
                    // session to the winner; otherwise the session reads the store under the winner.
                    val sessionHeaders = probeHeaders.takeIf { (probedTyped || winner != url) && it.isNotEmpty() }
                    commitPendingServer(winner, resolution.config, sessionHeaders)?.let {
                        showError(it)
                        return
                    }
                    _uiState.value = _uiState.value.copy(url = winner, isLoading = false, isValidated = true)
                    return
                }
                // The headers were filed under what was typed; the server the app will contact is the
                // origin, and the serverId that keys them hashes that URL. Re-keyed before anything
                // reads them under the winner.
                if (winner != url && probeHeaders.isNotEmpty()) {
                    val moved = serverRepository.setHeaders(winner, probeHeaders)
                    if (moved is HeaderWriteResult.Refused) {
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            showAdvanced = true,
                            headersSaveFailure = moved.reason,
                        )
                        return
                    }
                    // Only an entry this attempt wrote; one the user stored earlier under that address
                    // may belong to another account's server. Best-effort: a stale row is inert.
                    if (probedTyped) serverRepository.setHeaders(url, emptyMap())
                }
                // A gate page sign-in for this address filled the jar from empty: it keeps the
                // provider session the server's SSO reuses.
                val keepWebSession = GatePageSession.isKeptFor(winner)
                val prepared = suspendRunCatching { accountSwitcher.prepareForSignIn(winner, keepWebSession) }
                if (prepared.isFailure) {
                    showError(ServerUrlError.Generic)
                    return
                }
                configRepository.reloadForActiveServer()
                configRepository.publishStartupConfig(resolution.config)
                _uiState.value = _uiState.value.copy(url = winner, isLoading = false, isValidated = true)
            }
        }
    }

    /**
     * Puts the address a redirect led to in the field, with the [headers] it was probed with, so what
     * the user trusts or imports next is filed under the server that asked for it.
     */
    private fun moveTo(url: String, headers: Map<String, String>) {
        userEdited = true
        headersEdited = headers.isNotEmpty()
        val endpoint = resolveClientCertEndpoint(url)
        _uiState.value = _uiState.value.copy(
            url = url,
            customHeaders = headers.map { (name, value) -> CustomHeaderRow(name, value) },
            clientCertEndpoint = endpoint,
            clientCertificate = endpoint?.let { clientCertStore.configured.value[it] },
        )
        saveDraft()
    }

    private fun showGate(serverUrl: String, portalUrl: String, shownAt: String = portalUrl, browserSignIn: Boolean? = null) {
        val previous = _uiState.value.gate
        _uiState.value = _uiState.value.copy(
            isLoading = false,
            error = null,
            gate = GateUi(
                portalHost = shownAt.substringAfter("://").substringBefore('/').substringBefore('?')
                    .substringAfterLast('@').substringBefore(':'),
                isAuthelia = portalUrl.substringAfter('?', "").split('&').any { it.startsWith("rm=") },
                browserSignIn = browserSignIn,
                clientId = previous?.clientId.orEmpty(),
                portalUrl = portalUrl,
                serverUrl = serverUrl,
            ),
        )
        val access = gateAccess ?: return
        if (browserSignIn != null) return
        viewModelScope.launch {
            val storedClient = access.signInDetails(serverUrl)?.clientId
            val offersBrowser = access.offersBrowserSignIn(portalUrl)
            updateGate {
                it.copy(
                    browserSignIn = offersBrowser,
                    clientId = it.clientId.ifBlank { storedClient?.takeIf { id -> id != DEFAULT_GATE_CLIENT_ID }.orEmpty() },
                )
            }
        }
    }

    private fun updateGate(transform: (GateUi) -> GateUi) {
        val gate = _uiState.value.gate ?: return
        _uiState.value = _uiState.value.copy(gate = transform(gate))
    }

    fun onGateClientIdChanged(clientId: String) = updateGate { it.copy(clientId = clientId, problem = null) }

    /** The primary action while a gate is shown: the browser sign-in, or the page when that's all there is. */
    fun signInToGate() {
        val gate = _uiState.value.gate ?: return
        val access = gateAccess ?: return
        if (gate.busy || gate.browserSignIn == null) return
        if (gate.browserSignIn == false) {
            openGatePage()
            return
        }
        updateGate { it.copy(busy = true, problem = null) }
        viewModelScope.launch {
            val clientId = gate.clientId.trim().ifBlank { DEFAULT_GATE_CLIENT_ID }
            when (val result = access.signIn(gate.serverUrl, gate.portalUrl, clientId)) {
                GateSignInResult.Success -> reconnectThroughGate(gate.serverUrl)
                GateSignInResult.Cancelled -> updateGate { it.copy(busy = false) }
                GateSignInResult.NoProvider -> updateGate { it.copy(busy = false, browserSignIn = false) }
                is GateSignInResult.UnknownClient -> showGateProblem(GateProblem.UnknownClient(result.clientId))
                is GateSignInResult.RedirectNotRegistered ->
                    showGateProblem(GateProblem.RedirectNotRegistered(result.clientId))
                is GateSignInResult.Refused -> showGateProblem(GateProblem.Refused(result.description))
                is GateSignInResult.Failed -> showGateProblem(GateProblem.Failed)
            }
        }
    }

    private fun showGateProblem(problem: GateProblem) {
        val clientProblem = problem is GateProblem.UnknownClient || problem is GateProblem.RedirectNotRegistered
        updateGate { it.copy(busy = false, problem = problem) }
        // The fix for a client problem is the client id field, which lives under Advanced.
        if (clientProblem) _uiState.value = _uiState.value.copy(showAdvanced = true)
    }

    /** The gate's own sign-in page in the app, for a gate with no usable OAuth client. */
    fun openGatePage() = updateGate { it.copy(pageSignIn = true, problem = null) }

    fun dismissGatePage() = updateGate { it.copy(pageSignIn = false) }

    /** The page sign-in ended on the server with the gate's session [cookies] in the jar. */
    fun onGatePageSignedIn(cookies: String) {
        val gate = _uiState.value.gate ?: return
        val access = gateAccess ?: return
        updateGate { it.copy(pageSignIn = false, busy = true) }
        viewModelScope.launch {
            access.savePageSignIn(gate.serverUrl, gate.portalUrl, cookies)
            reconnectThroughGate(gate.serverUrl)
        }
    }

    /**
     * Connects again to the address in the field once it's known, after a sign-in screen found the
     * gate in the way, so the gate card shows. The prefill is joined first: on an expiry this
     * ViewModel is created on the way back, before the stored address has loaded.
     */
    fun reconnectForGate() {
        viewModelScope.launch {
            prefill.join()
            val url = _uiState.value.url
            if (url.isNotBlank()) reconnectThroughGate(url)
        }
    }

    private fun reconnectThroughGate(serverUrl: String) {
        _uiState.value = _uiState.value.copy(gate = null)
        doValidateAndConnect(serverUrl)
    }

    private fun showError(error: ServerUrlError) {
        GatePageSession.drop()
        _uiState.value = _uiState.value.copy(isLoading = false, error = error)
    }

    /** Starts the add session on [url] with its config and [headers] attached; the error when it can't. */
    private suspend fun commitPendingServer(
        url: String,
        config: StartupConfig,
        headers: Map<String, String>?,
    ): ServerUrlError? {
        // beginAdd requires a resolved active account; the switcher only offers "add" while one is
        // live, but a logout/expiry racing the tap must surface as an error, not a crash.
        val begun = suspendRunCatching { accountSwitcher.beginAdd(url, headers, reauthAccountId) }
        if (begun.isFailure) {
            return ServerUrlError.AddAccountFailed
        }
        accountSwitcher.attachPendingConfig(config)
        return null
    }
}

/** What the user chose to trust for a server whose certificate was rejected. */
sealed interface CertificateTrust {
    data class Presented(val choice: TrustChoice) : CertificateTrust

    class File(val bytes: ByteArray?) : CertificateTrust

    /** Accept the authority that now vouches for the server. */
    data object AcceptChange : CertificateTrust
}

/** Resolves `host:port` for a typed URL (assuming `https://` when omitted), or null for plain `http://` / blank. */
internal fun resolveClientCertEndpoint(rawUrl: String): String? {
    val cleaned = cleanServerUrl(rawUrl)
    if (cleaned.isBlank()) return null
    val hasScheme = "://" in cleaned
    if (hasScheme && !cleaned.startsWith("https://", ignoreCase = true)) return null
    val withScheme = if (hasScheme) cleaned else "https://$cleaned"
    return CertificateTrustRegistry.httpsEndpointKey(withScheme)
}

/** Adds what [certificateTrust] saw of [url]'s certificate, and what [trustStore]/[clientCertStore] hold for it, to a certificate error. */
internal fun ServerUrlError.withCertificate(
    url: String,
    certificateTrust: CertificateTrustRegistry,
    trustStore: ServerTrustStore,
    clientCertStore: ClientCertificateStore = ClientCertificateStore(),
): ServerUrlError {
    if (this !is ServerUrlError.Tls) return this
    val endpoint = CertificateTrustRegistry.httpsEndpointKey(url) ?: return this
    val seen = certificateTrust.endpoints.value[endpoint]
    val clientCert = clientCertStore.configured.value[endpoint]
    val isClientCertProblem = problem == CertificateProblem.ClientCertificateRequired ||
        problem == CertificateProblem.ClientCertificateRejected
    if (seen == null && !isClientCertProblem) return this
    val details = certificateDetails(
        endpoint = endpoint,
        certificates = seen,
        trusted = trustStore.trusted.value[endpoint].orEmpty(),
        watched = trustStore.watched.value[endpoint],
        clientCertificate = clientCert,
    )
    val instead = if (problem == CertificateProblem.WrongHost) alternateAddress(url, details.leaf?.names.orEmpty()) else null
    return copy(certificate = details, connectInstead = instead)
}

/**
 * [url] with its host replaced by the one name [names] gives other than a wildcard, or null when the
 * certificate names several (no way to tell which was meant) or only the host already tried.
 */
internal fun alternateAddress(url: String, names: List<String>): AlternateAddress? {
    val name = names.filterNot { it.startsWith("*") }.distinct().singleOrNull() ?: return null
    val host = HOST_IN_URL.find(url)?.groups?.get(2) ?: return null
    if (host.value.equals(name, ignoreCase = true)) return null
    val shown = if (':' in name) "[$name]" else name
    return AlternateAddress(name, url.replaceRange(host.range, shown))
}

private val HOST_IN_URL = Regex("""^(https://)(\[[^\]]*]|[^/:?#]+)""", RegexOption.IGNORE_CASE)

private fun ServerProbeFailure.toServerUrlError(error: Result.Error): ServerUrlError = when (this) {
    ServerProbeFailure.Unreachable -> ServerUrlError.Unreachable
    ServerProbeFailure.Timeout -> ServerUrlError.Timeout
    ServerProbeFailure.Tls -> ServerUrlError.Tls(error.exception?.certificateProblem())
    ServerProbeFailure.Cleartext -> ServerUrlError.Cleartext
    ServerProbeFailure.AccessGateway -> ServerUrlError.AccessGateway
    ServerProbeFailure.NotLibreChat -> ServerUrlError.NotLibreChat
    ServerProbeFailure.ServerError -> ServerUrlError.ServerError
    ServerProbeFailure.RedirectLoop -> ServerUrlError.RedirectLoop
    ServerProbeFailure.HttpStatus -> error.message?.let(ServerUrlError::Unlocalized) ?: ServerUrlError.Generic
}

/**
 * Whether the platform refuses plain HTTP to a dotted DNS name outside `.local`, as iOS App Transport
 * Security does. Local IPs, single-label names and `.local` names stay reachable.
 */
internal expect val platformBlocksCleartextToDomainNames: Boolean

/**
 * Whether [url]'s host is a dotted DNS name outside `.local`. IP literals are not: which addresses
 * iOS counts as external is the platform's call, and the probe reports its refusal.
 */
internal fun hostIsQualifiedDomainName(url: String): Boolean {
    val authority = serverOrigin(url).substringAfter("://").substringAfterLast('@')
    if (authority.startsWith('[')) return false
    val host = authority.substringBefore(':').trimEnd('.').lowercase()
    return '.' in host && !host.all { it.isDigit() || it == '.' } && !host.endsWith(".local")
}

private const val KEY_DRAFT = "server_url_draft"

/** Cloudflare Access's own credential headers: a service token's pair, or an Access JWT. */
private val ACCESS_CREDENTIAL_HEADERS = setOf("cf-access-client-id", "cf-access-client-secret", "cf-access-token")

private fun sendsAccessCredential(headers: Map<String, String>): Boolean =
    headers.keys.any { it.lowercase() in ACCESS_CREDENTIAL_HEADERS }

@Serializable
private data class ServerUrlDraft(val url: String, val headers: List<SavedHeader>, val headersEdited: Boolean)

@Serializable
private data class SavedHeader(val name: String, val value: String)
