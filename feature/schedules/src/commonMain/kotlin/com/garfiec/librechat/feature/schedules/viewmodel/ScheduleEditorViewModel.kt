package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.EndpointConstants
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.data.repository.ProjectRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.ScheduleRepository
import com.garfiec.librechat.core.model.ChatProject
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.permissions.canUseProjects
import com.garfiec.librechat.core.model.schedule.SCHEDULE_MCP_STRICT_LANDED
import com.garfiec.librechat.core.model.schedule.SCHEDULE_MCP_STRICT_MIN_VERSION
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleAuthorization
import com.garfiec.librechat.core.model.schedule.ScheduleErrorCode
import com.garfiec.librechat.core.model.schedule.ScheduleLimits
import com.garfiec.librechat.core.model.schedule.ScheduleTarget
import com.garfiec.librechat.core.ui.grant.GrantChoice
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

class ScheduleEditorViewModel(
    private val scheduleRepository: ScheduleRepository,
    private val agentRepository: AgentRepository,
    private val projectRepository: ProjectRepository,
    private val configRepository: ConfigRepository,
    private val roleRepository: RoleRepository,
    private val scheduleId: String?,
    private val conversationRepository: ConversationRepository,
    /** A new schedule that posts into this chat; ignored when editing. */
    private val inConversationId: String? = null,
    /** The agent a new schedule starts on; the first one where it is null or out of reach. */
    private val startingAgentId: String? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ScheduleEditorUiState(isEditing = scheduleId != null))
    val uiState: StateFlow<ScheduleEditorUiState> = _uiState.asStateFlow()

    /** The row the draft was computed from. The diff and the 409 fence are both taken from it. */
    private var original: Schedule? = null

    /**
     * Stable for the life of this editor, not per attempt.
     *
     * Creation commits the row and arms it in two writes, so a failure between them leaves this
     * client unable to tell whether anything persisted — a retry with a fresh key would then make
     * a second recurring schedule. Minted once here so a retried Save resolves to the same row.
     */
    @OptIn(ExperimentalUuidApi::class)
    private val clientRequestId: String = Uuid.random().toString()

    init {
        load()
    }

    private fun load() {
        viewModelScope.launch {
            // Three independent reads, so they go out together: the editor is blocked on a spinner
            // until all of them land, and serialising them made that wait the sum rather than the
            // slowest. The limits ride on the LIST, not on the single-schedule route, so an editor
            // opened straight from a deep link still has to read the list to know its own policy.
            val listingAsync = async { scheduleRepository.listSchedules() }
            val existingAsync = async { scheduleId?.let { scheduleRepository.getSchedule(it) } }
            val agentsAsync = async { loadAgents() }
            val conversationAsync = async {
                inConversationId?.takeIf { scheduleId == null }?.let { conversationRepository.fetchConversationUncached(it) }
            }

            val listing = listingAsync.await()
            val limits = (listing as? Result.Success)?.data?.limits ?: ScheduleLimits()
            val existing = existingAsync.await()
            val schedule = (existing as? Result.Success)?.data
            original = schedule

            val agentsResult = agentsAsync.await()
            val agents = (agentsResult as? Result.Success)?.data.orEmpty()
            // Sequenced deliberately: a pinned deployment picks its own destination, so there is
            // nothing to choose and the request is not worth making. A role without PROJECTS USE
            // would be refused it.
            val canUseProjects = roleRepository.userPermissions.value.canUseProjects()
            val projects = if (limits.projectId == null && canUseProjects) loadProjects() else emptyList()

            val conversation = (conversationAsync.await() as? Result.Success)?.data
            val inConversation = inConversationId?.takeIf { scheduleId == null }?.let {
                InConversationTarget(
                    title = conversation?.title,
                    available = limits.fixed == true && conversation?.canTakeASchedule() == true,
                )
            }
            val draft = schedule?.let(ScheduleDraft::from)
                ?: conversation?.takeIf { inConversation?.available == true }?.let {
                    ScheduleDraft(
                        timezone = TimeZone.currentSystemDefault().id,
                        agentId = it.agentId.orEmpty(),
                        chatProjectId = it.chatProjectId,
                        targetConversationId = it.conversationId,
                    )
                }
                ?: ScheduleDraft(
                    timezone = TimeZone.currentSystemDefault().id,
                    agentId = (agents.firstOrNull { it.id == startingAgentId } ?: agents.firstOrNull())?.id.orEmpty(),
                )
            _uiState.value = _uiState.value.copy(
                draft = draft,
                loadedDraft = draft,
                limits = limits,
                isFixedTarget = schedule?.target == ScheduleTarget.FIXED || draft.targetConversationId != null,
                inConversation = inConversation,
                agents = agents,
                projects = projects,
                canUseProjects = canUseProjects,
                isLoading = false,
                error = (existing as? Result.Error)?.message
                    ?: (listing as? Result.Error)?.message
                    ?: (agentsResult as? Result.Error)?.message,
                // Survives the keystroke that clears `error`, because the draft on screen is still
                // a blank form rather than the user's schedule.
                //
                // A failed AGENTS read counts too: every draft needs an agent, so without one Save
                // is dead either way — and reported here the user gets the message and the Reload
                // button instead of a silently disabled button over their real schedule.
                loadFailed = (scheduleId != null && schedule == null) || agentsResult is Result.Error,
                authorization = null,
                offersMcpStrict = BackendVersion.supportsFeature(
                    configRepository.detectedBackend.value,
                    SCHEDULE_MCP_STRICT_MIN_VERSION,
                    SCHEDULE_MCP_STRICT_LANDED,
                ),
            )
            val choosesTools = BackendVersion.supportsFeature(
                configRepository.detectedBackend.value,
                RUN_GRANT_MIN_VERSION,
                RUN_GRANT_LANDED,
            )
            if (limits.mcpConsent == true && choosesTools) loadAuthorization(draft.agentId)
        }
    }

    /**
     * Reads what a schedule of [agentId] could be allowed: the stored schedule's own offer while it
     * keeps its agent, so the choice starts from its grant, else the offer for the agent alone.
     */
    private fun loadAuthorization(agentId: String) {
        val stored = original?.takeIf { it.agentId == agentId }
        if (agentId.isBlank()) {
            _uiState.value = _uiState.value.copy(authorization = null)
            return
        }
        _uiState.value = _uiState.value.copy(
            authorization = EditorAuthorization(agentId = agentId, forStoredSchedule = stored != null),
        )
        viewModelScope.launch {
            val result = if (stored != null) scheduleRepository.getMcpConsent(stored.id) else scheduleRepository.getMcpOffer(agentId)
            val current = _uiState.value.authorization?.takeIf { it.agentId == agentId } ?: return@launch
            _uiState.value = _uiState.value.copy(
                authorization = when (result) {
                    is Result.Success -> current.copy(view = result.data, choice = GrantChoice.from(result.data), isLoading = false)
                    is Result.Error -> current.copy(isLoading = false, loadFailed = true)
                    is Result.Loading -> current
                },
            )
        }
    }

    fun onAuthorizationChoiceChanged(choice: GrantChoice) {
        val current = _uiState.value.authorization ?: return
        _uiState.value = _uiState.value.copy(authorization = current.copy(choice = choice))
    }

    fun onAuthorizationHoursChanged(text: String) {
        val current = _uiState.value.authorization ?: return
        _uiState.value = _uiState.value.copy(authorization = current.copy(hoursText = text))
    }

    fun retryAuthorization() {
        val current = _uiState.value.authorization ?: return
        loadAuthorization(current.agentId)
    }

    /**
     * The agent list, or the error that stopped it arriving.
     *
     * Reported rather than swallowed: an empty list is also what a deployment with no agents
     * looks like, and the two need different words. Swallowed, a failed read renders as
     * [ScheduleDraftProblem.NO_AGENTS] — Save disabled, no message, and no Reload, because the
     * two notices are gated on `hasConflict` / `loadFailed` and neither was set.
     */
    private suspend fun loadAgents(): Result<List<AgentChoice>> =
        when (val result = agentRepository.getAgents()) {
            is Result.Success -> Result.Success(result.data.map { AgentChoice(it.id, it.name ?: it.id) })
            is Result.Error -> result
            is Result.Loading -> Result.Success(emptyList())
        }

    private suspend fun loadProjects(): List<ChatProject> =
        when (val result = projectRepository.listProjects()) {
            is Result.Success -> result.data.projects
            else -> emptyList()
        }

    fun update(transform: (ScheduleDraft) -> ScheduleDraft) {
        val draft = transform(_uiState.value.draft)
        _uiState.value = _uiState.value.copy(draft = draft, error = null)
        // A choice made for one agent is never carried to the next.
        val authorization = _uiState.value.authorization
        if (authorization != null && authorization.agentId != draft.agentId) loadAuthorization(draft.agentId)
    }

    fun save() {
        val state = _uiState.value
        if (!state.canSave) return
        // Sink guard as well as the affordance one. `canSave` already covers this, but a create
        // fired from an editor that is supposed to be editing leaves a SECOND recurring automation
        // on the server, which is the one outcome here a user cannot undo from this screen.
        if (state.isEditing && original == null) {
            _uiState.value = state.copy(loadFailed = true)
            return
        }
        _uiState.value = state.copy(isSaving = true, error = null)
        viewModelScope.launch {
            val existing = original
            val authorization = state.authorization?.request()
            val result: Result<String> = if (existing == null) {
                scheduleRepository.createSchedule(
                    state.draft.toCreateRequest(clientRequestId).copy(authorization = authorization),
                ).savedId()
            } else {
                saveEdit(existing, state, authorization)
            }
            when (result) {
                is Result.Success -> _uiState.value = _uiState.value.copy(
                    isSaving = false,
                    savedScheduleId = result.data,
                )
                is Result.Error -> _uiState.value = when {
                    result.isClusteredRefusal -> {
                        scheduleRepository.noteWritesRefused()
                        _uiState.value.copy(isSaving = false, notice = ScheduleEditorNotice.CLUSTERED)
                    }
                    result.code() == ScheduleErrorCode.FIXED_TARGET_UNAVAILABLE ||
                        result.code() == ScheduleErrorCode.FIXED_DISABLED ->
                        _uiState.value.copy(isSaving = false, notice = ScheduleEditorNotice.TARGET_UNAVAILABLE)
                    result.needsBackgroundSignIn ->
                        _uiState.value.copy(isSaving = false, notice = ScheduleEditorNotice.SIGN_IN_REQUIRED)
                    result.code() == FIXED_TARGET_IMMUTABLE ->
                        _uiState.value.copy(isSaving = false, notice = ScheduleEditorNotice.FIXED_TARGET)
                    // Nothing was written: the offer is read again, keeping the form as it is.
                    result.code()?.startsWith(ScheduleErrorCode.CONSENT_PREFIX) == true -> {
                        _uiState.value.authorization?.let { loadAuthorization(it.agentId) }
                        _uiState.value.copy(isSaving = false, notice = ScheduleEditorNotice.AUTHORIZATION_CHANGED)
                    }
                    else -> _uiState.value.copy(
                        isSaving = false,
                        error = result.message,
                        // A concurrent edit elsewhere. Retrying would send the same stale revision
                        // again, and the payload carries a whole cadence — so the form is frozen
                        // until it is reloaded rather than offering a Save that cannot succeed.
                        //
                        // Edit mode ONLY. A create's 409 is a different event: the route resolves a
                        // replay of the SAME key with the SAME content to the original row and
                        // answers 200, so a 409 means `clientRequestId` was reused for content that
                        // has since CHANGED — the earlier version committed, and the one on screen
                        // never will while it carries that key. Reload is the wrong recovery for it
                        // twice over: the copy names a conflict that did not happen, and it blanks
                        // the draft. But nothing else is offered either, and `clientRequestId` is
                        // minted once per ViewModel, so Save stays enabled and every retry re-sends
                        // the same spent key. Re-minting on this arm is the fix; it is deferred
                        // because it makes the next Save a second schedule, which is a product call.
                        hasConflict = existing != null && result.isConcurrentEdit(),
                    )
                }
                is Result.Loading -> Unit
            }
        }
    }

    /**
     * An edit carries the owner's choice with it. A choice alone is not an edit (the route refuses a
     * field-less PATCH), so when no field changed it goes through the consent route instead, and
     * only when it differs from the grant in force.
     */
    private suspend fun saveEdit(
        existing: Schedule,
        state: ScheduleEditorUiState,
        authorization: ScheduleAuthorization?,
    ): Result<String> {
        val diff = state.draft.diffAgainst(existing)
        if (diff.isEmpty && authorization != null && state.authorization?.unsaved == true) {
            return scheduleRepository.confirmMcpGrant(existing.id, authorization).let { result ->
                if (result is Result.Error) result else Result.Success(existing.id)
            }
        }
        return scheduleRepository.updateSchedule(existing.id, diff.copy(authorization = authorization)).savedId()
    }

    private fun Result<Schedule>.savedId(): Result<String> = when (this) {
        is Result.Success -> Result.Success(data.id)
        is Result.Error -> this
        is Result.Loading -> Result.Loading
    }

    /**
     * Discards the local edit and re-reads the server's copy.
     *
     * The recovery for both states that freeze Save — a 409 that must not be retried with a stale
     * revision, and a read that never landed. Both need the server's copy, not another attempt at
     * sending what is on screen.
     */
    fun reload() {
        _uiState.value = _uiState.value.copy(
            hasConflict = false,
            loadFailed = false,
            isLoading = true,
            error = null,
        )
        load()
    }

    fun onBackRequested() {
        // A save navigates when it lands; leaving first would let it pop the screen behind this one.
        if (_uiState.value.isSaving) return
        _uiState.value = if (_uiState.value.hasUnsavedChanges) {
            _uiState.value.copy(showDiscardConfirm = true)
        } else {
            _uiState.value.copy(exitRequested = true)
        }
    }

    fun discardChanges() {
        _uiState.value = _uiState.value.copy(showDiscardConfirm = false, exitRequested = true)
    }

    fun dismissDiscardConfirmation() {
        _uiState.value = _uiState.value.copy(showDiscardConfirm = false)
    }

    fun clearError() {
        _uiState.value = _uiState.value.copy(error = null, notice = null)
    }

    /** The server leaves a schedule it paused for a background sign-in off once the user signs in. */
    val staysPausedAfterSignIn: Boolean
        get() = original?.pausedForSignIn == true && !_uiState.value.draft.enabled

    private fun Result.Error.isConcurrentEdit(): Boolean =
        (exception as? ApiException)?.statusCode == HTTP_CONFLICT

    private fun Result.Error.code(): String? = ServerErrorCode.generationCodeOf((exception as? ApiException)?.body)

    /** Web's destination picker and the server's `fixed.available`: a saved agents chat that won't expire. */
    private fun Conversation.canTakeASchedule(): Boolean =
        endpoint == EndpointConstants.AGENTS && !agentId.isNullOrBlank() && isTemporary != true && expiredAt == null

    private companion object {
        const val HTTP_CONFLICT = 409
        const val FIXED_TARGET_IMMUTABLE = "fixed_schedule_target_immutable"

        /** Create and edit carry the owner's choice; without it they leave MCP tools refused. */
        const val RUN_GRANT_MIN_VERSION = "0.9.0-rc1"
        const val RUN_GRANT_LANDED = "2026-11-19"
    }
}
