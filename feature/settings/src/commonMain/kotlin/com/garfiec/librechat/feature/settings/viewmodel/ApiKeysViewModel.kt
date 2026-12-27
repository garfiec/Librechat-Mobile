package com.garfiec.librechat.feature.settings.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ApiKeyRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.model.ApiKey
import com.garfiec.librechat.core.model.request.CreateApiKeyRequest
import com.garfiec.librechat.core.model.schedule.ScheduleAuthorization
import com.garfiec.librechat.core.ui.grant.ConsentMessage
import com.garfiec.librechat.core.ui.grant.GrantChoice
import com.garfiec.librechat.core.ui.grant.RunGrantSheetState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Manages API key CRUD operations for the API Keys settings screen, and each key's per-agent MCP
 * grants while the server limits key runs to them (`grants: true`).
 *
 * After creation, the key value is shown once via [ApiKeysUiState.createdKey]
 * and cannot be retrieved again from the server.
 */
@Suppress("TooManyFunctions") // one per sheet action
class ApiKeysViewModel(
    private val apiKeyRepository: ApiKeyRepository,
    private val configRepository: ConfigRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ApiKeysUiState())
    val uiState: StateFlow<ApiKeysUiState> = _uiState.asStateFlow()

    init {
        loadKeys()
        observeOwnChatsGate()
    }

    /**
     * Offers "own chats only" where the server is known to apply it. An older server ignores the
     * field and creates a key that reaches every chat, so an unknown version hides the option.
     */
    private fun observeOwnChatsGate() {
        viewModelScope.launch {
            configRepository.detectedBackendVersion.collect { version ->
                val supported = version != null && BackendVersion.isCompatibleOrNewer(version, OWN_CHATS_MIN_VERSION)
                _uiState.update { it.copy(canLimitToOwnChats = supported) }
            }
        }
    }

    fun loadKeys() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null, loadFailure = null)
            when (val result = apiKeyRepository.listApiKeys()) {
                is Result.Success -> {
                    _uiState.value = _uiState.value.copy(
                        keys = result.data.keys,
                        mcpGrantsRequired = result.data.grants,
                        isLoading = false,
                    )
                }
                is Result.Error -> {
                    val notFound = (result.exception as? ApiException)?.statusCode == HTTP_NOT_FOUND
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        loadFailure = if (notFound) {
                            ApiKeysLoadFailure.NotSupported
                        } else {
                            ApiKeysLoadFailure.Failed(result.message)
                        },
                    )
                }
                is Result.Loading -> { /* no-op */ }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isRefreshing = true)
            when (val result = apiKeyRepository.listApiKeys()) {
                is Result.Success -> {
                    _uiState.value = _uiState.value.copy(
                        keys = result.data.keys,
                        mcpGrantsRequired = result.data.grants,
                        isRefreshing = false,
                    )
                }
                is Result.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isRefreshing = false,
                        error = result.message ?: "Failed to refresh API keys",
                    )
                }
                is Result.Loading -> { /* no-op */ }
            }
        }
    }

    fun showCreateDialog() {
        _uiState.value = _uiState.value.copy(showCreateDialog = true)
    }

    fun dismissCreateDialog() {
        _uiState.value = _uiState.value.copy(
            showCreateDialog = false,
            createdKey = null,
        )
    }

    fun createKey(name: String, ownChatsOnly: Boolean) {
        val request = CreateApiKeyRequest(
            name = name,
            ownChatsOnly = if (ownChatsOnly && _uiState.value.canLimitToOwnChats) true else null,
        )
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isCreating = true)
            when (val result = apiKeyRepository.createApiKey(request)) {
                is Result.Success -> {
                    _uiState.value = _uiState.value.copy(
                        isCreating = false,
                        createdKey = result.data,
                    )
                    loadKeys()
                }
                is Result.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isCreating = false,
                        error = result.message ?: "Failed to create API key",
                    )
                }
                is Result.Loading -> { /* no-op */ }
            }
        }
    }

    fun deleteKey(id: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(deletingKeyId = id)
            when (val result = apiKeyRepository.deleteApiKey(id)) {
                is Result.Success -> {
                    _uiState.value = _uiState.value.copy(
                        keys = _uiState.value.keys.filter { it.id != id },
                        deletingKeyId = null,
                    )
                }
                is Result.Error -> {
                    _uiState.value = _uiState.value.copy(
                        deletingKeyId = null,
                        error = result.message ?: "Failed to delete API key",
                    )
                }
                is Result.Loading -> { /* no-op */ }
            }
        }
    }

    fun dismissError() {
        _uiState.value = _uiState.value.copy(error = null)
    }

    // MCP access (0.9.0-rc1, web `KeyGrant.tsx`). Nothing is toggled locally: every write re-reads
    // the grant, and the sheet shows only what the server reports.

    /** Opens [key]'s MCP access sheet and reads the agents it could be granted for. */
    fun openGrants(key: ApiKey) {
        val id = key.id ?: return
        if (!_uiState.value.mcpGrantsRequired) return
        _uiState.update { it.copy(grant = ApiKeyGrantUiState(keyId = id, keyName = key.name)) }
        loadGrantAgents()
    }

    fun closeGrants() {
        _uiState.update { it.copy(grant = null) }
    }

    fun loadGrantAgents() {
        val keyId = _uiState.value.grant?.keyId ?: return
        updateGrant(keyId) { it.copy(agentsLoading = true, agentsFailed = false) }
        viewModelScope.launch {
            val result = apiKeyRepository.listGrantAgents()
            updateGrant(keyId) { grant ->
                when (result) {
                    is Result.Success -> grant.copy(
                        agents = result.data.map { ApiKeyAgentOption(it.id, it.name?.takeIf(String::isNotBlank) ?: it.id) },
                        agentsLoading = false,
                    )
                    // A list already shown stays usable.
                    is Result.Error -> grant.copy(agentsLoading = false, agentsFailed = grant.agents == null)
                    is Result.Loading -> grant
                }
            }
        }
    }

    /** Picks the agent whose grant the sheet shows; choices made for another are never carried over. */
    fun selectGrantAgent(agentId: String) {
        val grant = _uiState.value.grant ?: return
        if (grant.consent?.isWriting == true) return
        val name = grant.agents?.firstOrNull { it.id == agentId }?.label ?: agentId
        updateGrant(grant.keyId) {
            it.copy(
                selectedAgentId = agentId,
                consent = RunGrantSheetState(
                    subjectId = subjectOf(grant.keyId, agentId),
                    subjectName = name,
                    canConfirm = true,
                    grantChoices = true,
                    startsAtLongest = false,
                ),
            )
        }
        loadGrant()
    }

    /** Retry after a failed read. */
    fun loadGrant() = loadGrant(keepMessage = false)

    fun onGrantHoursChanged(text: String) = updateConsent { it.copy(hoursText = text) }

    fun onGrantChoiceChanged(choice: GrantChoice) = updateConsent { it.copy(choice = choice) }

    fun confirmGrant() {
        val (keyId, agentId, consent) = openConsent() ?: return
        val view = consent.view ?: return
        val offer = view.offer ?: return
        val hours = consent.validHours ?: return
        val choice = consent.choice ?: return
        if (!consent.canSubmitConfirm) return
        val authorization = choice.applyTo(
            ScheduleAuthorization(
                offerDigest = offer.digest,
                workspaceDigest = offer.workspaceDigest,
                expectedRevision = view.revision,
                lifetimeHours = hours,
                allow = emptyMap(),
            ),
        )
        writeGrant(ConsentMessage.CONFIRMED) {
            when (val result = apiKeyRepository.confirmMcpGrant(keyId, agentId, authorization)) {
                is Result.Success -> Result.Success(Unit)
                is Result.Error -> result
                Result.Loading -> Result.Loading
            }
        }
    }

    fun revokeGrant() {
        val (keyId, agentId, consent) = openConsent() ?: return
        val revision = consent.view?.revision ?: return
        if (!consent.showsRevoke || consent.isWriting) return
        writeGrant(ConsentMessage.REVOKED) { apiKeyRepository.revokeMcpGrant(keyId, agentId, revision) }
    }

    private fun writeGrant(success: ConsentMessage, block: suspend () -> Result<Unit>) {
        val subject = _uiState.value.grant?.consent?.subjectId ?: return
        updateConsent(subject) { it.copy(isWriting = true, message = null) }
        viewModelScope.launch {
            val result = block()
            updateConsent(subject) {
                it.copy(isWriting = false, message = if (result is Result.Success) success else ConsentMessage.FAILED)
            }
            // Re-read either way: a refused write (a stale revision, a changed agent) leaves the
            // server's view authoritative, and a successful one moves its state and deadline.
            loadGrant(keepMessage = true)
        }
    }

    private fun loadGrant(keepMessage: Boolean) {
        val (keyId, agentId, _) = openConsent() ?: return
        updateConsent { it.copy(isLoading = true, loadFailed = false, message = if (keepMessage) it.message else null) }
        viewModelScope.launch {
            val result = apiKeyRepository.getMcpGrant(keyId, agentId)
            updateConsent(subjectOf(keyId, agentId)) {
                when (result) {
                    // The ticks start again from each read: after a write the stored grant is what moved.
                    is Result.Success -> it.copy(view = result.data, choice = GrantChoice.from(result.data), isLoading = false)
                    is Result.Error -> it.copy(isLoading = false, loadFailed = it.view == null)
                    is Result.Loading -> it
                }
            }
        }
    }

    private fun openConsent(): Triple<String, String, RunGrantSheetState>? {
        val grant = _uiState.value.grant ?: return null
        val agentId = grant.selectedAgentId ?: return null
        val consent = grant.consent ?: return null
        return Triple(grant.keyId, agentId, consent)
    }

    private fun updateGrant(keyId: String, transform: (ApiKeyGrantUiState) -> ApiKeyGrantUiState) {
        _uiState.update { state ->
            val grant = state.grant?.takeIf { it.keyId == keyId } ?: return@update state
            state.copy(grant = transform(grant))
        }
    }

    /** Applies [transform] only while the grant of [subject] is the one open, so a late answer can't land in another. */
    private fun updateConsent(
        subject: String? = _uiState.value.grant?.consent?.subjectId,
        transform: (RunGrantSheetState) -> RunGrantSheetState,
    ) {
        _uiState.update { state ->
            val grant = state.grant ?: return@update state
            val consent = grant.consent?.takeIf { it.subjectId == subject } ?: return@update state
            state.copy(grant = grant.copy(consent = transform(consent)))
        }
    }

    private fun subjectOf(keyId: String, agentId: String) = "$keyId/$agentId"
}

private const val HTTP_NOT_FOUND = 404
private const val OWN_CHATS_MIN_VERSION = "0.9.0-rc1"
