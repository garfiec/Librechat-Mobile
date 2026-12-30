package com.garfiec.librechat.feature.chat.prompts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.acl.AclController
import com.garfiec.librechat.core.data.acl.AclPolicy
import com.garfiec.librechat.core.data.repository.PermissionsRepository
import com.garfiec.librechat.core.data.repository.PromptRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.model.PermissionBits
import com.garfiec.librechat.core.model.Principal
import com.garfiec.librechat.core.model.PrincipalType
import com.garfiec.librechat.core.model.ResourceType
import com.garfiec.librechat.core.model.permissions.PermissionType
import com.garfiec.librechat.core.model.permissions.shareScopes
import com.garfiec.librechat.core.model.skills.toSkillViewer
import com.garfiec.librechat.core.ui.components.acl.AclSharingActions
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The prompt library's sharing: which prompts the viewer may share, and [access], who can use the open one. */
class PromptShareViewModel(
    private val permissionsRepository: PermissionsRepository,
    roleRepository: RoleRepository,
    private val userRepository: UserRepository,
    private val promptRepository: PromptRepository,
) : ViewModel() {

    val access = AclController(AclPolicy.PromptGroup, permissionsRepository, roleRepository, viewModelScope)

    val actions = AclSharingActions(
        onPublicChange = access::setPublic,
        onPublicRoleChange = access::setPublicRole,
        onSearchQueryChange = access::onSearchQueryChange,
        onGrant = access::grant,
        onRevoke = { access.revoke(it, whenOwn(it)) },
        onRoleChange = { principal, roleId -> access.setRole(principal, roleId, whenOwn(principal)) },
        onGrantRoleChange = access::setGrantRole,
        onRetry = access::retry,
    )

    private val _uiState = MutableStateFlow(PromptShareUiState())
    val uiState: StateFlow<PromptShareUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            roleRepository.userPermissions.collect { role ->
                _uiState.update { it.copy(roleCanShare = role.shareScopes(PermissionType.PROMPTS).canShare) }
            }
        }
    }

    /** Reads who the viewer is and what they may share. A failed read keeps what is known. */
    fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (_uiState.value.viewerId == null) {
                val user = userRepository.getUser()
                if (user is Result.Success) {
                    val viewer = user.data.toSkillViewer()
                    _uiState.update { it.copy(viewerId = viewer.userId, isAdmin = viewer.isAdmin) }
                }
            }
            val bits = permissionsRepository.getAllEffectivePermissions(ResourceType.PROMPT_GROUP)
            if (bits is Result.Success) {
                val shareable = bits.data.filterValues { PermissionBits.has(it, PermissionBits.SHARE) }.keys
                _uiState.update { it.copy(shareableGroupIds = shareable) }
            }
        }
    }

    /** With less access the viewer may no longer share the prompt, or see it: the library reloads, and [load] with it. */
    private fun whenOwn(principal: Principal): () -> Unit {
        val isOwn = principal.type == PrincipalType.USER && principal.id != null && principal.id == _uiState.value.viewerId
        return {
            if (isOwn) {
                access.close()
                promptRepository.invalidatePrompts()
            }
        }
    }
}
