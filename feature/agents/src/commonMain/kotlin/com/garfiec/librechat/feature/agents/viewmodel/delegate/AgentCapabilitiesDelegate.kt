package com.garfiec.librechat.feature.agents.viewmodel.delegate

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.ToolConstants
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.MemoryRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.SkillsRepository
import com.garfiec.librechat.core.model.HandoffEdge
import com.garfiec.librechat.core.model.SkillSummary
import com.garfiec.librechat.core.model.permissions.Permission
import com.garfiec.librechat.core.model.permissions.PermissionType
import com.garfiec.librechat.core.model.permissions.hasAccessOrPermissive
import com.garfiec.librechat.feature.agents.viewmodel.AGENT_MAX_SUBAGENTS
import com.garfiec.librechat.feature.agents.viewmodel.AgentEditorStateHandle
import com.garfiec.librechat.feature.agents.viewmodel.AgentInferenceEndpoint
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Owns the editor's advanced-capability sections: the server-driven gating that
 * decides which sections are shown (code interpreter / web search / skills /
 * subagents availability, plus version-gated collaborative + handoffs/ACL), and
 * the in-memory section state the user edits (skill allowlist, subagent config,
 * sequential chain, handoff graph edges).
 *
 * The availability observers are deliberately FAIL-OPEN and never auto-disable a
 * loaded agent's toggles — a late `endpointConfigs` re-emission could otherwise
 * race past applyAgentData and strip a freshly-loaded capability. Save-time
 * filtering in buildToolsList is the real gate; see the per-observer notes.
 */
class AgentCapabilitiesDelegate(
    private val stateHandle: AgentEditorStateHandle,
    private val configRepository: ConfigRepository,
    private val roleRepository: RoleRepository,
    private val skillsRepository: SkillsRepository,
    private val memoryRepository: MemoryRepository,
) {

    /** Starts every availability observer. Called once from the VM init. */
    fun observeAvailability() {
        loadCodeInterpreterAvailability()
        observeWebSearchAvailability()
        observeSkillsAvailability()
        observeSubagentsAvailability()
        observeBuiltinToolAccess()
        observeServerVersion()
        observeFileRemovalSemantics()
        observeDropParams()
        observeEndpointConfigs()
        observeMemoryAvailability()
    }

    /**
     * v0.8.8-rc4 (#16007, landed 2026-09-17) made removing an agent's file delete it when the
     * caller owns it and no other agent references it. A date gate so a dev build past that commit
     * gets the confirmation too; PRESENT only, so a server that cannot be placed keeps the removal
     * as it was rather than warning about a deletion it may not perform. See VERSION_GATES.md.
     */
    private fun observeFileRemovalSemantics() {
        stateHandle.scope.launch {
            configRepository.detectedBackend.collect { detected ->
                val deletes = BackendVersion.supportsFeature(detected, "0.8.8-rc4", "2026-09-17")
                // thinkingDisplay `updates`: the same gate as ChatViewModel's, kept in step with it;
                // see VERSION_GATES.md.
                val updates = BackendVersion.supportsFeature(detected, "0.8.8", "2026-09-29")
                // ThinkingLevel.xhigh: the same gate as ChatViewModel's; see VERSION_GATES.md.
                val xhigh = BackendVersion.supportsFeature(detected, "0.8.9", "2026-11-17")
                // text_only: see VERSION_GATES.md.
                val textOnly = BackendVersion.supportsFeature(detected, "0.9.0-rc1", "2026-11-27")
                // sdk_runtime over A2A, and the caller switches: see VERSION_GATES.md.
                val remoteRuntime = BackendVersion.supportsFeature(detected, "0.9.0-rc1", "2026-12-22")
                val callerSettings = BackendVersion.supportsFeature(detected, "0.9.0-rc1", "2026-12-23")
                stateHandle.update {
                    copy(
                        isRemoteRuntimeSupported = remoteRuntime,
                        isCallerSettingsSupported = callerSettings,
                        agentFileRemovalDeletes = deletes,
                        isThinkingDisplayUpdatesAvailable = updates,
                        isThinkingLevelXhighAvailable = xhigh,
                        isTextOnlyAvailable = textOnly,
                    )
                }
            }
        }
    }

    /** `endpointsDropParamsMap` is stripped for unauthenticated callers, so it can arrive late. */
    private fun observeDropParams() {
        stateHandle.scope.launch {
            configRepository.startupConfig.collect { config ->
                stateHandle.update {
                    copy(dropParamsMap = config?.endpointsDropParamsMap, serverDomain = config?.serverDomain.orEmpty())
                }
            }
        }
        stateHandle.scope.launch {
            configRepository.endpointConfigs.collect { configs ->
                val endpoints = configs.mapValues { (_, config) ->
                    AgentInferenceEndpoint(config.customParams?.defaultParamsEndpoint, config.customParams?.declaredKeys.orEmpty())
                }
                stateHandle.update { copy(inferenceEndpoints = endpoints) }
            }
        }
    }

    /**
     * Web's `useShowMemory`: the `memory` capability (no fail-open: the servers this shows on always
     * list theirs), the role's full write set, since the choice can grant writing, and the user's own
     * opt-out. Hiding it also keeps the choice out of the save.
     */
    private fun observeMemoryAvailability() {
        stateHandle.scope.launch { memoryRepository.refreshMemoriesPreference() }
        stateHandle.scope.launch {
            combine(
                configRepository.detectedBackend,
                configRepository.endpointConfigs,
                roleRepository.userPermissions,
                memoryRepository.memoriesEnabled,
            ) { detected, configs, role, enabled ->
                BackendVersion.supportsFeature(detected, "0.9.0-rc1", "2026-12-25") &&
                    ToolConstants.MEMORY in configs["agents"]?.capabilities.orEmpty() &&
                    MEMORY_PERMISSIONS.all { role.hasAccessOrPermissive(PermissionType.MEMORIES, it) } &&
                    enabled != false
            }.distinctUntilChanged().collect { offered ->
                stateHandle.update { copy(isMemoryOffered = offered) }
            }
        }
    }

    /** The endpoint configs pick the parameter set of an agent on a custom endpoint (`parameterProvider`). */
    private fun observeEndpointConfigs() {
        stateHandle.scope.launch {
            configRepository.endpointConfigs.collect { configs ->
                stateHandle.update { copy(endpointConfigs = configs) }
            }
        }
    }

    /**
     * Observes the detected backend version and hides the Collaborative toggle
     * on v0.8.5-rc1+ where the server no longer honors `isCollaborative`/`projectIds`.
     * See VERSION_GATES.md at the repo root.
     */
    private fun observeServerVersion() {
        stateHandle.scope.launch {
            configRepository.detectedBackendVersion.collect { version ->
                val show = version == null ||
                    !BackendVersion.isCompatibleOrNewer(version, "0.8.5-rc1")
                // Handoffs (graph edges) require v0.8.5-rc1+; on older servers the field is ignored.
                val handoffsAvailable = version != null &&
                    BackendVersion.isCompatibleOrNewer(version, "0.8.5-rc1")
                stateHandle.update {
                    copy(
                        filtersInferenceParameters = version != null &&
                            BackendVersion.isCompatibleOrNewer(version, "0.8.9-rc1"),
                        showCollaborativeToggle = show,
                        isHandoffsAvailable = handoffsAvailable,
                        isAclAvailable = handoffsAvailable,
                        isAgentFileUnlinkAvailable = version != null &&
                            BackendVersion.isCompatibleOrNewer(version, "0.8.8-rc1"),
                        isToolApprovalVersionSupported = version != null &&
                            BackendVersion.isCompatibleOrNewer(version, "0.8.9-rc1"),
                    )
                }
            }
        }
    }

    /**
     * Observes the agents endpoint config capabilities to determine
     * whether code interpreter (execute_code) is available on this server.
     */
    private fun loadCodeInterpreterAvailability() {
        stateHandle.scope.launch {
            configRepository.endpointConfigs.collect { configs ->
                val agentsCapabilities = configs["agents"]?.capabilities ?: emptyList()
                // If capabilities list is non-empty, check for the capability.
                // If empty (no config loaded yet), default to available for known-default
                // capabilities (execute_code).
                val codeAvailable = agentsCapabilities.isEmpty() || ToolConstants.EXECUTE_CODE in agentsCapabilities
                // Web gates the generic plugin list on the `tools` capability and the ask tool on
                // its OWN capability (catalog.ts buildCatalog); both fail-open on empty here per
                // the sibling gates above. Offering a row the capability forbids saves an agent
                // with a tool the server drops at runtime (ToolService checkCapability), and the
                // agent then reports that the tool does not exist.
                val genericToolsAvailable = agentsCapabilities.isEmpty() || "tools" in agentsCapabilities
                val askAvailable = agentsCapabilities.isEmpty() ||
                    ToolConstants.ASK_USER_QUESTION in agentsCapabilities
                stateHandle.update {
                    copy(
                        toolApprovalPolicy = configs["agents"]?.toolApproval,
                        isCodeInterpreterAvailable = codeAvailable,
                        // Web shows the Code section only on this capability; no fail-open here.
                        isStatefulCodeAvailable = STATEFUL_CODE_SESSIONS in agentsCapabilities,
                        // Opt-in upstream (not a default capability) and fail-closed on web.
                        isCodeBackgroundAvailable = RUN_IN_BACKGROUND in agentsCapabilities,
                        statefulCodeConfig = configs["agents"]?.statefulCodeSessions,
                        isGenericToolsAvailable = genericToolsAvailable,
                        isAskUserQuestionAvailable = askAvailable,
                    )
                }
                // NOTE: do NOT auto-disable [codeInterpreterEnabled] here.
                // endpointConfigs is a StateFlow that re-emits whenever any
                // config changes (e.g., a sibling VM calls fetchEndpoints
                // after a provider-key edit). If applyAgentData ran before
                // the second emission and set codeInterpreterEnabled=true,
                // an unrelated config refresh would silently stomp the
                // user's just-loaded capability. Availability gating is
                // applied at save time in buildToolsList instead, so
                // the in-memory toggle survives transient mismatches.
            }
        }
    }

    /**
     * Observes the agents endpoint capabilities to determine whether web
     * search is available. Inspired by upstream `useAgentCapabilities`
     * (client/src/hooks/Agents/useAgentCapabilities.ts), but with a
     * deliberate divergence in fail-open semantics.
     *
     * Upstream is FAIL-CLOSED: `capabilities?.includes(web_search) ?? false`
     * — an empty/undefined capabilities array hides the toggle. Mobile is
     * FAIL-OPEN: an empty list (or older backends that don't ship the
     * capabilities array at all) treats the feature as available. This
     * matches the heuristic [loadCodeInterpreterAvailability] uses for
     * `execute_code` and avoids hiding the toggle on legacy servers that
     * never enumerated capabilities. Admins who intentionally ship an empty
     * `agents.capabilities` to disable agent tooling will see the mobile
     * toggle remain visible — save-time tools-list filtering still applies
     * if the field is present-but-excluded.
     */
    private fun observeWebSearchAvailability() {
        stateHandle.scope.launch {
            configRepository.endpointConfigs.collect { configs ->
                val agentsCapabilities = configs["agents"]?.capabilities ?: emptyList()
                val available = agentsCapabilities.isEmpty() ||
                    ToolConstants.WEB_SEARCH in agentsCapabilities
                stateHandle.update { copy(isWebSearchAvailable = available) }
                // NOTE: do NOT auto-disable [webSearchEnabled] here. See the
                // matching note in [loadCodeInterpreterAvailability] — a
                // late-arriving endpointConfigs emission can race past
                // applyAgentData and silently strip the capability from a
                // freshly-loaded agent. Availability gating is applied at
                // save time in buildToolsList.
            }
        }
    }

    /**
     * The role grants web's catalog requires on top of a builtin's capability
     * (`Tools/items/catalog.ts` `BUILTIN_ROLE_PERMISSIONS`): RUN_CODE, WEB_SEARCH and FILE_SEARCH
     * `USE`, plus file search's own capability. They hide the row and
     * the section only: a save still writes back a tool the agent already has (`buildToolsList`
     * never reads them), as web's form keeps the flag of a row it doesn't show. Fail-open on an
     * unknown role and an empty capability list, like the sibling gates.
     */
    private fun observeBuiltinToolAccess() {
        stateHandle.scope.launch {
            combine(configRepository.endpointConfigs, roleRepository.userPermissions) { configs, role ->
                val agentsCapabilities = configs["agents"]?.capabilities ?: emptyList()
                BuiltinToolAccess(
                    fileSearchAvailable = agentsCapabilities.isEmpty() || ToolConstants.FILE_SEARCH in agentsCapabilities,
                    runCode = role.hasAccessOrPermissive(PermissionType.RUN_CODE, Permission.USE),
                    webSearch = role.hasAccessOrPermissive(PermissionType.WEB_SEARCH, Permission.USE),
                    fileSearch = role.hasAccessOrPermissive(PermissionType.FILE_SEARCH, Permission.USE),
                    artifactLibrary = ToolConstants.ARTIFACT_TOOLS in agentsCapabilities &&
                        role.hasAccessOrPermissive(PermissionType.ARTIFACTS, Permission.USE),
                )
            }.collect { access ->
                stateHandle.update {
                    copy(
                        isFileSearchAvailable = access.fileSearchAvailable,
                        canUseRunCode = access.runCode,
                        canUseWebSearch = access.webSearch,
                        canUseFileSearch = access.fileSearch,
                        isArtifactLibraryOffered = access.artifactLibrary,
                    )
                }
            }
        }
    }

    private data class BuiltinToolAccess(
        val fileSearchAvailable: Boolean,
        val runCode: Boolean,
        val webSearch: Boolean,
        val fileSearch: Boolean,
        val artifactLibrary: Boolean,
    )

    /**
     * Observes the agents endpoint `capabilities` array and the user's SKILLS
     * permission to gate the Skills section (upstream `showSkills =
     * hasSkillsAccess && skillsEnabled`, where `skillsEnabled =
     * capabilities.includes('skills')`). Both checks are FAIL-OPEN to match
     * the sibling capability gates ([observeWebSearchAvailability]): an empty
     * capabilities list or an unknown role (timeout / not yet loaded) treats
     * the feature as available. When the section first becomes visible we
     * fetch the skill catalog (for `_id → name` resolution and the picker).
     */
    private fun observeSkillsAvailability() {
        stateHandle.scope.launch {
            combine(
                configRepository.endpointConfigs,
                roleRepository.userPermissions,
            ) { configs, role ->
                val agentsCapabilities = configs["agents"]?.capabilities ?: emptyList()
                val capabilityAvailable = agentsCapabilities.isEmpty() ||
                    "skills" in agentsCapabilities
                val permissionAvailable =
                    role.hasAccessOrPermissive(PermissionType.SKILLS, Permission.USE)
                capabilityAvailable && permissionAvailable
            }.collect { available ->
                val wasAvailable = stateHandle.state.isSkillsAvailable
                stateHandle.update { copy(isSkillsAvailable = available) }
                // Lazily load the catalog the first time the section is shown.
                if (available && !wasAvailable && stateHandle.state.availableSkills.isEmpty()) {
                    loadSkills()
                }
            }
        }
    }

    /**
     * Fetches the skill catalog for the picker + chip-name resolution. Best
     * effort — a denied/empty list leaves saved ids rendering as raw chips.
     *
     * Walks the cursor to the end of the accessible catalog rather than keeping
     * the first page. Stopping at 100 truncates the picker, and — because this
     * same list resolves chip names — a skill already saved on the agent whose
     * id sits past page one renders as a raw id, which reads as data loss on a
     * configuration the user did not touch. `endpoints.agents.skills.maxCatalogSkills`
     * bounds what the model is shown, not what the picker lists, so it is no
     * mitigation. Upstream fixed the same defect in #14429.
     */
    private fun loadSkills() {
        stateHandle.scope.launch {
            // Keyed by id so overlapping pages — the catalog can change under a
            // cursor mid-walk — collapse instead of producing duplicate chips.
            val collected = LinkedHashMap<String, SkillSummary>()
            var cursor: String? = null
            var loadedAnyPage = false
            var page = 0
            while (page < MAX_SKILL_CATALOG_PAGES) {
                val result = skillsRepository.listSkills(cursor = cursor)
                if (result !is Result.Success) {
                    if (result is Result.Error) {
                        Logger.d { "AgentEditor: skills list failed: ${result.message}" }
                    }
                    // Keep the pages that did land; a partial catalog resolves
                    // more chips than none.
                    break
                }
                loadedAnyPage = true
                val body = result.data
                body.skills.forEach { collected[it.id] = it }
                val next = body.after
                // A server that reports more but hands back the same (or no)
                // cursor would otherwise spin here forever.
                if (!body.hasMore || next == null || next == cursor) break
                cursor = next
                page++
            }
            if (loadedAnyPage) {
                stateHandle.update { copy(availableSkills = collected.values.toList()) }
            }
        }
    }

    /** Master `skills_enabled` toggle. Turning off keeps [selectedSkillIds] so
     *  re-enabling restores the prior allowlist; the save path drops the
     *  allowlist from the payload when disabled. */
    fun onSkillsToggled(enabled: Boolean) {
        stateHandle.update { copy(skillsEnabled = enabled) }
    }

    fun onSkillSelectionToggled(skillId: String) {
        val current = stateHandle.state.selectedSkillIds
        val next = if (skillId in current) current - skillId else current + skillId
        stateHandle.update { copy(selectedSkillIds = next) }
    }

    fun onSkillRemoved(skillId: String) {
        stateHandle.update { copy(selectedSkillIds = selectedSkillIds - skillId) }
    }

    /**
     * Gates the Subagents section on the agents endpoint `capabilities`
     * containing "subagents" (upstream `AgentCapabilities.subagents`, same
     * source the skills/web-search gates read). Capability-only — subagents has
     * no PermissionType. Fail-open like the sibling gates (empty caps ⇒ shown).
     */
    private fun observeSubagentsAvailability() {
        stateHandle.scope.launch {
            configRepository.endpointConfigs.collect { configs ->
                val agentsCapabilities = configs["agents"]?.capabilities ?: emptyList()
                val available = agentsCapabilities.isEmpty() || "subagents" in agentsCapabilities
                val cap = configs["agents"]?.maxSubagents ?: AGENT_MAX_SUBAGENTS
                stateHandle.update { copy(isSubagentsAvailable = available, maxSubagents = cap) }
            }
        }
    }

    /** Master `subagents.enabled` toggle. Keeps [selectedSubagentIds] /
     *  [subagentAllowSelf] so re-enabling restores them; the save path sends an
     *  explicit `enabled:false` config when off. */
    fun onSubagentsToggled(enabled: Boolean) {
        stateHandle.update { copy(subagentsEnabled = enabled) }
    }

    fun onSubagentAllowSelfToggled(allow: Boolean) {
        stateHandle.update { copy(subagentAllowSelf = allow) }
    }

    fun addSubagent(agentId: String) {
        val current = stateHandle.state.selectedSubagentIds
        // Server caps subagents at `maxSubagents`; never list the agent itself.
        if (agentId != stateHandle.state.agentId &&
            agentId !in current &&
            current.size < stateHandle.state.maxSubagents
        ) {
            stateHandle.update { copy(selectedSubagentIds = current + agentId) }
        }
    }

    fun removeSubagent(agentId: String) {
        stateHandle.update { copy(selectedSubagentIds = selectedSubagentIds - agentId) }
    }

    // --- Chain (sequential multi-agent) ---

    fun clearChain() {
        stateHandle.update { copy(chainAgentIds = emptyList()) }
    }

    // --- Handoffs (graph edges) ---

    fun addHandoffEdge(edge: HandoffEdge) {
        stateHandle.update { copy(handoffEdges = handoffEdges + edge) }
    }

    fun updateHandoffEdge(index: Int, edge: HandoffEdge) {
        val list = stateHandle.state.handoffEdges.toMutableList()
        if (index in list.indices) {
            list[index] = edge
            stateHandle.update { copy(handoffEdges = list) }
        }
    }

    fun removeHandoffEdge(index: Int) {
        val list = stateHandle.state.handoffEdges.toMutableList()
        if (index in list.indices) {
            list.removeAt(index)
            stateHandle.update { copy(handoffEdges = list) }
        }
    }

    private companion object {
        /**
         * Hard stop on the catalog walk. At the repository's default page size
         * of 100 this covers 5,000 skills — far past any real deployment — and
         * exists only so a misbehaving cursor cannot loop indefinitely.
         */
        const val MAX_SKILL_CATALOG_PAGES = 50
        const val STATEFUL_CODE_SESSIONS = "stateful_code_sessions"
        const val RUN_IN_BACKGROUND = "run_in_background"
        val MEMORY_PERMISSIONS = listOf(Permission.USE, Permission.CREATE, Permission.UPDATE)
    }
}
