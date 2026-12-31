package com.garfiec.librechat.feature.agents.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.acl.AclController
import com.garfiec.librechat.core.data.acl.AclPolicy
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.PermissionsRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.model.PermissionBits
import com.garfiec.librechat.core.model.Principal
import com.garfiec.librechat.core.model.PrincipalType
import com.garfiec.librechat.core.model.ResourceType
import com.garfiec.librechat.core.model.permissions.PermissionType
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.core.model.permissions.shareScopes
import com.garfiec.librechat.core.model.skills.SkillViewer
import com.garfiec.librechat.core.model.skills.toSkillViewer
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The agent editor's sharing: whether the viewer may share the agent, and [access], who can use it. */
class AgentAclViewModel(
    private val permissionsRepository: PermissionsRepository,
    private val roleRepository: RoleRepository,
    private val userRepository: UserRepository,
    private val agentRepository: AgentRepository,
    configRepository: ConfigRepository,
) : ViewModel() {

    val access = AclController(AclPolicy.Agent, permissionsRepository, roleRepository, viewModelScope)

    private val _uiState = MutableStateFlow(AgentAclUiState())
    val uiState: StateFlow<AgentAclUiState> = _uiState.asStateFlow()

    /** Whether anyone but an administrator can read Insights here, so giving access to it does something. */
    val insightsShared: StateFlow<Boolean> = configRepository.startupConfig
        .map { it?.insightsEnabled == true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** The agent's database `_id`: the permissions routes look the ACL up by it, not by `agent_…`. */
    private var currentAgentId: String? = null
    private var authorId: String? = null

    // Inputs to [recomputeShare]. Each arrives on its own; nothing is offered until all have answered.
    private var role: UserRolePermissions? = null
    private var roleKnown = false
    private var viewer: SkillViewer? = null
    private var viewerKnown = false
    private var viewerJob: Job? = null
    private var agentBits = 0
    private var bitsKnown = false
    private var bitsFailed = false
    private var bitsJob: Job? = null

    /** A Retry of a failed share check is on its way: the failure stays shown until it answers. */
    private var shareRetryPending = false

    init {
        viewModelScope.launch {
            roleRepository.userPermissions.collect { role ->
                this@AgentAclViewModel.role = role
                roleKnown = true
                recomputeShare()
            }
        }
    }

    /** Checks whether the viewer may share the agent whose database `_id` is [agentDbId], written by [authorId]. */
    fun load(agentDbId: String, authorId: String?) {
        if (agentDbId != currentAgentId) {
            agentBits = 0
            bitsKnown = false
            bitsFailed = false
            access.close()
        }
        currentAgentId = agentDbId
        this.authorId = authorId
        loadViewer()
        loadBits(agentDbId)
        recomputeShare()
    }

    fun open() {
        val agentId = currentAgentId ?: return
        if (_uiState.value.canShare) access.open(agentId)
    }

    fun setPublic(enabled: Boolean) = access.setPublic(enabled, onLanded = ::dropCachedAgents)

    fun setRole(principal: Principal, accessRoleId: String) = access.setRole(principal, accessRoleId, whenOwn(principal))

    fun revoke(principal: Principal) = access.revoke(principal, whenOwn(principal))

    /** The agent's page and the model picker show whether it is public and what the viewer may do. */
    private fun dropCachedAgents() {
        viewModelScope.launch { agentRepository.invalidateAgents() }
    }

    /** With less access the viewer may no longer share the agent, or see it at all. */
    private fun whenOwn(principal: Principal): () -> Unit {
        val isOwn = principal.type == PrincipalType.USER && principal.id != null && principal.id == viewer?.userId
        return {
            if (isOwn) {
                access.close()
                dropCachedAgents()
                currentAgentId?.let(::loadBits)
            }
        }
    }

    /** The signed-in user, for the author and admin branches. Fetched until it succeeds once; a failure grants neither. */
    private fun loadViewer() {
        if (viewer?.userId != null || viewerJob?.isActive == true) return
        viewerKnown = false
        viewerJob = viewModelScope.launch {
            val result = userRepository.getUser()
            if (result is Result.Success) viewer = result.data.toSkillViewer()
            viewerKnown = true
            recomputeShare()
        }
    }

    /**
     * The viewer's ACL bits on the agent. A failure counts as answered, so the gate resolves;
     * [retryShareCheck] fetches them again.
     */
    private fun loadBits(agentDbId: String) {
        bitsJob?.cancel()
        bitsJob = viewModelScope.launch {
            val result = permissionsRepository.getAllEffectivePermissions(ResourceType.AGENT)
            if (result is Result.Success) agentBits = result.data[agentDbId] ?: 0
            bitsFailed = result !is Result.Success
            bitsKnown = true
            recomputeShare()
        }
    }

    /** The section's Retry after [AgentAclUiState.shareCheckFailed]: refetches whichever check failed. */
    fun retryShareCheck() {
        val agentId = currentAgentId ?: return
        if (!_uiState.value.shareCheckFailed || shareRetryPending) return
        shareRetryPending = true
        if (viewer?.userId == null) loadViewer()
        if (bitsFailed) {
            bitsKnown = false
            loadBits(agentId)
        }
        recomputeShare()
    }

    private fun recomputeShare() {
        val state = _uiState.value
        val answered = roleKnown && viewerKnown && bitsKnown && currentAgentId != null
        val canShare = answered && resolveAgentCanShare(role, viewer, authorId, agentBits.takeUnless { bitsFailed })
        // Only a failure that could be hiding a yes: without the user, they may be the author or an
        // admin; without the bits, they may hold SHARE on it.
        val viewerFailed = viewerKnown && viewer?.userId == null
        val couldShareWithBits = resolveAgentCanShare(role, viewer, authorId, PermissionBits.SHARE)
        if (answered) shareRetryPending = false
        _uiState.value = AgentAclUiState(
            canShare = canShare,
            shareCheckFailed = if (shareRetryPending) {
                state.shareCheckFailed
            } else {
                !canShare && answered && (viewerFailed || (bitsFailed && couldShareWithBits))
            },
            isCheckingShare = shareRetryPending,
            viewerId = viewer?.userId,
        )
        if (state.canShare && !canShare) access.close()
    }
}

/**
 * Whether the viewer may share the agent, as web's AgentFooter decides it at e8f3be0:
 * `(author === user.id || isAdmin || hasPermission(SHARE)) && (hasAccessToShareAgents || isAdmin)`,
 * except that the author counts only while [agentBits] is null (the read failed): the server asks for
 * SHARE, which an author can give up. [viewer] null (the user failed to load) grants neither the author nor
 * the admin branch.
 */
internal fun resolveAgentCanShare(
    role: UserRolePermissions?,
    viewer: SkillViewer?,
    authorId: String?,
    agentBits: Int?,
): Boolean {
    val isAdmin = viewer?.isAdmin == true
    val isAuthor = !authorId.isNullOrBlank() && authorId == viewer?.userId
    val roleAllows = isAdmin || role.shareScopes(PermissionType.AGENTS).canShare
    val mayShareThis = agentBits?.let { PermissionBits.has(it, PermissionBits.SHARE) } ?: isAuthor
    return roleAllows && (isAdmin || mayShareThis)
}
