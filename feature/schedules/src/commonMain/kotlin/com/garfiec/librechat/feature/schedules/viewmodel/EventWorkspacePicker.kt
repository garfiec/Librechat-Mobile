package com.garfiec.librechat.feature.schedules.viewmodel

import com.garfiec.librechat.core.common.EndpointConstants
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.CodeEnvironmentRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.code.CodeEnvironmentMode
import com.garfiec.librechat.core.model.code.CodeWorkspaceResolver
import com.garfiec.librechat.core.model.code.CodeWorkspaceResolver.StatusResult
import com.garfiec.librechat.core.model.code.CodeWorkspaceRouting
import com.garfiec.librechat.core.model.code.CodeWorkspaceSelection
import com.garfiec.librechat.core.model.permissions.Permission
import com.garfiec.librechat.core.model.permissions.PermissionType
import com.garfiec.librechat.core.model.permissions.hasAccessOrPermissive
import com.garfiec.librechat.feature.chat.util.codeWorkspaceUiState
import com.garfiec.librechat.feature.chat.util.wire
import com.garfiec.librechat.feature.chat.viewmodel.CodeCheckoutMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Picks the code workspaces an automation's new chats start with, by the rules of a chat that is not
 * sent yet (web `Events/Workspaces.tsx`). [onChange] gets every new state.
 */
class EventWorkspacePicker(
    private val scope: CoroutineScope,
    private val configRepository: ConfigRepository,
    private val roleRepository: RoleRepository,
    private val environments: CodeEnvironmentRepository,
    private val onChange: (EventWorkspaces) -> Unit,
) {
    private data class Draft(val agentId: String, val selections: List<CodeWorkspaceSelection>, val browsing: String? = null)

    private var agents: Map<String, Agent> = emptyMap()
    private val statuses = mutableMapOf<String, StatusResult>()
    private var offered = false
    private var draft: Draft? = null

    suspend fun load(agents: List<Agent>) {
        this.agents = agents.associateBy { it.id }
        if (configRepository.endpointConfigs.value.isEmpty()) configRepository.fetchEndpoints()
    }

    /** Which machines [agentId] could use decides whether there is anything to pick. */
    fun show(agentId: String, chosen: List<CodeWorkspaceSelection>, supported: Boolean) {
        val machines = if (supported) resolve(Draft(agentId, emptyList())).environments else emptyList()
        offered = supported && (chosen.isNotEmpty() || machines.isNotEmpty())
        emit()
        // A stored choice holds only ids; the machines know the names.
        if (offered) read(chosen.map { it.environmentId }.toSet(), again = false)
    }

    fun open(agentId: String, chosen: List<CodeWorkspaceSelection>) = change(Draft(agentId, chosen))

    fun close() {
        draft = null
        emit()
    }

    /** Null while a machine still needs its workspace. */
    fun picked(): List<CodeWorkspaceSelection>? = draft?.let(::resolve)?.readySelections

    /** Shows a machine the choice doesn't use yet, to pick a workspace on it. */
    fun browse(machineId: String) = change(draft?.copy(browsing = machineId))

    fun select(environmentId: String, workspaceId: String) = pick(CodeWorkspaceSelection(environmentId, workspaceId))

    fun setCheckout(environmentId: String, mode: CodeCheckoutMode) {
        val current = selectedOn(environmentId) ?: return
        pick(current.copy(agentIds = null, checkout = mode.wire()), checkout = mode.wire())
    }

    /** One more workspace on the machine, beside the one its chats start in. */
    fun setAdditional(environmentId: String, workspaceId: String, on: Boolean) {
        val current = draft ?: return
        val selections = resolve(current).selections ?: return
        change(
            current.copy(
                selections = selections.map {
                    if (it.environmentId != environmentId) return@map it
                    val others = it.additionalWorkspaceIds.orEmpty()
                    it.copy(additionalWorkspaceIds = (if (on) others + workspaceId else others - workspaceId).ifEmpty { null })
                },
            ),
        )
    }

    fun refresh() = draft?.let { read(machinesOf(it), again = true) } ?: Unit

    private fun pick(selection: CodeWorkspaceSelection, checkout: String? = selectedOn(selection.environmentId)?.checkout) {
        val current = draft ?: return
        val next = CodeWorkspaceResolver.selectWorkspace(resolve(current), current.selections.ifEmpty { null }, selection)
            .map { if (it.environmentId == selection.environmentId) it.copy(checkout = checkout) else it }
        change(current.copy(selections = next, browsing = null))
    }

    private fun selectedOn(environmentId: String): CodeWorkspaceSelection? =
        draft?.let(::resolve)?.environments?.firstOrNull { it.environment.id == environmentId }?.selected

    private fun change(next: Draft?) {
        draft = next
        emit()
        next?.let { read(machinesOf(it), again = false) }
    }

    private fun machinesOf(draft: Draft): Set<String> =
        resolve(draft).environments.map { it.environment.id }.toSet() + setOfNotNull(draft.browsing)

    private fun read(ids: Set<String>, again: Boolean) {
        val due = ids.filter { again || it !in statuses }
        if (due.isEmpty()) return
        due.forEach { statuses[it] = StatusResult.Loading }
        emit()
        scope.launch {
            val answers = coroutineScope { due.map { id -> async { id to environments.status(id) } }.awaitAll() }
            answers.forEach { (id, result) ->
                statuses[id] = when (result) {
                    is Result.Success -> StatusResult.Loaded(result.data)
                    is Result.Error ->
                        if ((result.exception as? ApiException)?.statusCode == HTTP_NOT_FOUND) StatusResult.Gone else StatusResult.Failed
                    is Result.Loading -> StatusResult.Loading
                }
            }
            emit()
        }
    }

    private fun resolve(draft: Draft): CodeWorkspaceResolver.Resolution {
        val config = configRepository.startupConfig.value
        val endpoint = configRepository.endpointConfigs.value[EndpointConstants.AGENTS]
        return CodeWorkspaceResolver.resolve(
            capabilities = CodeWorkspaceResolver.Capabilities(
                canRunCode = roleRepository.userPermissions.value.hasAccessOrPermissive(PermissionType.RUN_CODE, Permission.USE),
                agentsCapabilities = endpoint?.capabilities.orEmpty(),
                statefulCodeSessions = endpoint?.statefulCodeSessions,
                decisionVersion = config?.codeEnvironmentDecisionVersion,
                inheritanceVersion = config?.codeWorkspaceInheritanceVersion,
            ),
            chat = CodeWorkspaceResolver.Chat(
                isAgentsConversation = true,
                isNewChat = true,
                agentId = draft.agentId,
                mode = CodeEnvironmentMode.ATTACHED.takeIf { draft.selections.isNotEmpty() },
                selections = draft.selections.ifEmpty { null },
                holdsSavedDecision = false,
            ),
            agentsById = agents,
            statuses = statuses.toMap(),
        )
    }

    private val CodeWorkspaceResolver.Resolution.readySelections: List<CodeWorkspaceSelection>?
        get() = selections?.takeIf { required && it.isNotEmpty() && mode != CodeEnvironmentMode.WITHOUT_ATTACHED }

    private fun emit() = onChange(
        EventWorkspaces(
            isOffered = offered,
            names = statuses.values.filterIsInstance<StatusResult.Loaded>().flatMap { (status) ->
                status.workspaces.orEmpty().map { EventWorkspaces.key(status.environmentId, it.id) to it.displayName }
            }.toMap(),
            sheet = draft?.let(::sheetOf),
        ),
    )

    private fun sheetOf(draft: Draft): EventWorkspacesSheet {
        val resolution = resolve(draft)
        val view = codeWorkspaceUiState(
            resolution = resolution,
            draftMode = resolution.mode,
            browsingMachineId = draft.browsing,
            browsingStatus = draft.browsing?.let(statuses::get),
            sheetOpen = true,
            attention = false,
        )
        return EventWorkspacesSheet(
            machines = view.machine?.choices.orEmpty(),
            sections = view.sheet.sections.map { section ->
                EventWorkspaceSection(
                    // Shown as the boxes below instead.
                    machine = section.copy(additional = emptyList()),
                    additional = additionalOn(section.id, resolution),
                )
            },
            canApply = resolution.readySelections != null,
        )
    }

    private fun additionalOn(environmentId: String, resolution: CodeWorkspaceResolver.Resolution): List<EventAdditionalWorkspace> {
        val machine = resolution.environments.firstOrNull { it.environment.id == environmentId } ?: return emptyList()
        val selection = machine.selected.takeIf { resolution.selections != null } ?: return emptyList()
        val allowed = machine.environment.configSchema?.workspaces?.allowAdditionalWorkspaces == true
        if (!allowed || machine.state != CodeWorkspaceResolver.State.READY) return emptyList()
        val others = selection.additionalWorkspaceIds.orEmpty()
        return machine.workspaces.filter { it.id != selection.workspaceId }.map { workspace ->
            val isOn = workspace.id in others
            EventAdditionalWorkspace(
                id = workspace.id,
                name = workspace.displayName,
                isOn = isOn,
                canChange = isOn || (
                    others.size < MAX_ADDITIONAL &&
                        CodeWorkspaceRouting.isCheckoutAvailable(selection, workspace, machine.allowCheckoutSelection)
                    ),
            )
        }
    }

    private companion object {
        const val HTTP_NOT_FOUND = 404

        /** Upstream `MAX_ADDITIONAL_CODE_WORKSPACES` (scripts/mirrors.json: code-additional-workspaces-max). */
        const val MAX_ADDITIONAL = 8
    }
}
