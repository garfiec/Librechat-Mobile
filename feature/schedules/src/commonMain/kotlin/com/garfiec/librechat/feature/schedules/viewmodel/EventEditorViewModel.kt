package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.getOrNull
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.data.repository.CodeEnvironmentRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.EventAutomationRepository
import com.garfiec.librechat.core.data.repository.ProjectRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.model.events.EventErrorCode
import com.garfiec.librechat.core.model.events.EventProviders
import com.garfiec.librechat.core.model.events.EventSubscription
import com.garfiec.librechat.core.model.events.RenewEventGrant
import com.garfiec.librechat.core.model.permissions.canUseProjects
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentState
import com.garfiec.librechat.core.ui.grant.ConsentMessage
import com.garfiec.librechat.core.ui.grant.RunGrantActions
import com.garfiec.librechat.core.ui.grant.RunGrantController
import com.garfiec.librechat.core.ui.grant.RunGrantSheetState
import com.garfiec.librechat.core.ui.grant.RunGrantSource
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Creates an event automation, or edits one, then asks which tools it may use. */
class EventEditorViewModel(
    private val repository: EventAutomationRepository,
    private val agentRepository: AgentRepository,
    private val projectRepository: ProjectRepository,
    private val roleRepository: RoleRepository,
    configRepository: ConfigRepository,
    environments: CodeEnvironmentRepository,
    private val opening: EventEditorOpening,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        EventEditorUiState(isEditing = opening.automationId != null, provider = opening.provider),
    )
    val uiState: StateFlow<EventEditorUiState> = _uiState.asStateFlow()

    private val consent = RunGrantController(
        scope = viewModelScope,
        source = RunGrantSource(
            read = repository::grant,
            confirm = { sheet, authorization -> repository.confirmGrant(sheet.subjectId, authorization) },
            revoke = repository::revokeGrant,
            onWritten = {
                if (_uiState.value.consent?.message == ConsentMessage.CONFIRMED) finish()
            },
        ),
        sheet = { _uiState.value.consent },
        setSheet = { sheet -> if (sheet == null) finish() else _uiState.update { it.copy(consent = sheet) } },
    )
    val consentActions: RunGrantActions get() = consent.actions

    val workspacePicker =
        EventWorkspacePicker(viewModelScope, configRepository, roleRepository, environments) { workspaces ->
            _uiState.update { it.copy(workspaces = workspaces) }
        }

    init {
        load()
    }

    fun load() {
        _uiState.update { it.copy(isLoading = true, loadFailed = false) }
        viewModelScope.launch { read() }
    }

    private suspend fun read() = coroutineScope {
        val id = opening.automationId
        val connecting = async { repository.connections() }
        val agents = async { agentRepository.getAgents() }
        val granting = id?.let { async { repository.grant(it) } }
        val listed = repository.list()
        val connections = connecting.await().getOrNull()
        val listedAgents = agents.await().getOrNull()
        val named = listedAgents?.map { AgentChoice(it.id, it.name?.takeIf(String::isNotBlank) ?: it.id) }
        val grant = granting?.await()?.getOrNull()
        val answer = listed.getOrNull()
        _uiState.update { state ->
            if (answer == null || connections == null || named == null) {
                return@update state.copy(isLoading = false, loadFailed = true)
            }
            val stored = id?.let { answer.subscriptions.firstOrNull { it.id == id } }
            val offered = if (id == null) {
                connections.filter { it.provider == opening.provider }
            } else {
                connections.filter { it.id == stored?.connection }
            }
            val shape = offered.firstOrNull()?.shape
            val draft = stored?.let(EventDraft::of) ?: EventDraft(
                agentId = opening.agentId?.takeIf { id -> named.any { it.id == id } } ?: named.singleOrNull()?.id.orEmpty(),
                events = if (opening.provider == EventProviders.WEBHOOK) listOf(WEBHOOK_EVENT) else emptyList(),
                actors = firstActors(shape?.let { acceptedActors(it, answer.actors) }.orEmpty()),
            ).let { new -> offered.singleOrNull()?.let(new::on) ?: new }
            state.copy(
                provider = offered.firstOrNull()?.provider ?: state.provider,
                draft = draft,
                loadedDraft = draft,
                stored = stored,
                connections = offered,
                agents = named,
                decidedActors = answer.actors,
                insertsFields = answer.placeholders,
                conditionLimit = answer.rules,
                canUseProjects = roleRepository.userPermissions.value.canUseProjects(),
                grant = grant,
                isLoading = false,
                isGone = id != null && stored == null,
            )
        }
        val state = _uiState.value
        if (state.loadFailed || state.isGone) return@coroutineScope
        workspacePicker.load(listedAgents.orEmpty())
        showWorkspaces()
        // A connection picked later is one of these.
        if (!state.canUseProjects) {
            _uiState.update { it.copy(projects = emptyList()) }
        } else if (state.connections.any { it.shape.projectSelection } || state.offersProject) {
            val own = projectRepository.listAllProjectsInCustomOrder().getOrNull()?.projects.orEmpty()
            // The stored one can be somebody else's, which the list leaves out.
            val stored = state.draft.projectId?.takeIf { id -> own.none { it.id == id } }
                ?.let { projectRepository.getProject(it).getOrNull() }
            val projects = own + listOfNotNull(stored)
            _uiState.update { it.copy(projects = projects.map { project -> ProjectChoice(project.id, project.name) }) }
        }
    }

    private fun showWorkspaces() = with(_uiState.value) {
        workspacePicker.show(draft.agentId, draft.workspaces, supported = connection?.shape?.codeWorkspaces == true)
    }

    fun update(transform: (EventDraft) -> EventDraft) {
        val before = _uiState.value
        if (!before.canEdit) return
        val draft = transform(before.draft)
        val isOtherAgent = draft.agentId != before.draft.agentId
        // A workspace is on a machine of the agent it was picked for.
        _uiState.update {
            it.copy(draft = if (isOtherAgent) draft.copy(workspaces = emptyList()) else draft, error = null)
        }
        if (isOtherAgent || draft.connectionId != before.draft.connectionId) showWorkspaces()
    }

    fun chooseWorkspaces() = with(_uiState.value.draft) { workspacePicker.open(agentId, workspaces) }

    fun useWorkspaces() {
        val picked = workspacePicker.picked() ?: return
        update { it.copy(workspaces = picked) }
        workspacePicker.close()
    }

    /** [title] is the automation as the screen names it, for the tool access sheet. */
    fun save(title: String) {
        val state = _uiState.value
        if (!state.canSave) return
        if (state.problems.isNotEmpty()) {
            _uiState.update { it.copy(refusedSaves = it.refusedSaves + 1, error = null) }
            return
        }
        _uiState.update { it.copy(isSaving = true, error = null) }
        viewModelScope.launch {
            val stored = state.stored
            val access = state.access
            val asks = stored == null || access is EventAccessOnSave.AsksAgain
            val result = if (stored == null) {
                repository.create(state.draft.toCreateRequest(groups = !state.shape.groups.isNullOrEmpty()))
            } else {
                val renewal = state.renewal().takeIf { access is EventAccessOnSave.Kept }
                repository.update(stored, state.draft.changesTo(state.loadedDraft), renewal)
            }
            when (result) {
                is Result.Success -> saved(result.data, title, asks)
                is Result.Error -> refused(result, stored, title, asks)
                is Result.Loading -> Unit
            }
        }
    }

    private fun EventEditorUiState.renewal(): RenewEventGrant? {
        val offer = grant?.offer ?: return null
        val revision = grant?.revision ?: return null
        return RenewEventGrant(offer.digest, revision, offer.workspaceDigest)
    }

    private suspend fun saved(automation: EventSubscription, title: String, asks: Boolean) {
        val view = if (asks) repository.grant(automation.id).getOrNull() else null
        _uiState.update { it.copy(isSaving = false, savedId = automation.id) }
        if (view == null || view.shownState == ScheduleMcpConsentState.UNSUPPORTED) {
            finish()
        } else {
            consent.open(
                RunGrantSheetState(
                    subjectId = automation.id,
                    subjectName = title,
                    canConfirm = true,
                    grantChoices = true,
                    startsEmpty = true,
                ),
            )
        }
    }

    private fun finish() = _uiState.update { it.copy(consent = null, isDone = true) }

    private suspend fun refused(result: Result.Error, stored: EventSubscription?, title: String, asks: Boolean) {
        val exception = result.exception as? ApiException
        val code = result.eventErrorCode
        when {
            code == EventErrorCode.CONFLICT && stored != null -> mergeWithNewer(stored, title, asks)
            code == EventErrorCode.NOT_FOUND -> _uiState.update { it.copy(isSaving = false, isGone = true) }
            code == EventErrorCode.GRANT_CHANGED && stored != null -> {
                val grant = repository.grant(stored.id).getOrNull()
                _uiState.update {
                    it.copy(isSaving = false, grant = grant, error = EventEditorError(EventEditorError.Reason.GRANT_CHANGED))
                }
            }
            else -> {
                val error =
                    eventEditorError(code, exception?.body, answered = exception != null, creating = stored == null)
                _uiState.update { it.copy(isSaving = false, error = error) }
            }
        }
    }

    /** The save was made from an older version: reads the newer one and puts the edits back on it. */
    private suspend fun mergeWithNewer(stored: EventSubscription, title: String, asks: Boolean) {
        val listed = repository.list().getOrNull()
        if (listed == null) {
            _uiState.update { it.copy(isSaving = false, error = EventEditorError(EventEditorError.Reason.FAILED)) }
            return
        }
        val newer = listed.subscriptions.firstOrNull { it.id == stored.id }
        if (newer == null) {
            _uiState.update { it.copy(isSaving = false, isGone = true) }
            return
        }
        val grant = repository.grant(stored.id).getOrNull()
        _uiState.update { state ->
            val merge = EventMerge.of(base = state.loadedDraft, mine = state.draft, theirs = EventDraft.of(newer))
            state.copy(
                stored = newer,
                loadedDraft = merge.theirs,
                draft = merge.draft,
                merge = merge.takeIf { it.clashes.isNotEmpty() },
                grant = grant,
                isSaving = false,
            ).withMergeNotice()
        }
        // The newer version already holds these edits, as after a save whose answer was lost.
        if (_uiState.value.run { merge == null && !hasUnsavedChanges }) saved(newer, title, asks)
    }

    /** Settles what both sides changed; [theirs] are the parts to take from the newer version. */
    fun resolveMerge(theirs: Set<EventDraftPart>) = _uiState.update { state ->
        val merge = state.merge ?: return@update state
        state.copy(
            draft = theirs.fold(state.draft) { draft, part -> draft.with(part, merge.theirs) },
            merge = null,
        ).withMergeNotice()
    }

    /** Asks for another save, unless nothing of mine is left to save. */
    private fun EventEditorUiState.withMergeNotice() =
        copy(notice = EventEditorNotice.MERGED.takeIf { merge == null && hasUnsavedChanges })

    fun consumeNotice() = _uiState.update { it.copy(notice = null) }

    fun onBackRequested() {
        // A save closes the screen when it lands; leaving first would close the one behind it.
        if (_uiState.value.isSaving) return
        _uiState.update { if (it.hasUnsavedChanges) it.copy(showDiscardConfirm = true) else it.copy(exitRequested = true) }
    }

    fun discardChanges() = _uiState.update { it.copy(showDiscardConfirm = false, exitRequested = true) }

    fun dismissDiscardConfirmation() = _uiState.update { it.copy(showDiscardConfirm = false) }

    private companion object {
        /** The only event a webhook sends (upstream `WEBHOOK_EVENT_TYPE`). */
        const val WEBHOOK_EVENT = "webhook.received"
    }
}
