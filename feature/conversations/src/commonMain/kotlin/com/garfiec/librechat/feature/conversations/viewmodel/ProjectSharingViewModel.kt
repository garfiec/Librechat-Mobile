package com.garfiec.librechat.feature.conversations.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.acl.AclController
import com.garfiec.librechat.core.data.acl.AclPolicy
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.PermissionsRepository
import com.garfiec.librechat.core.data.repository.ProjectChatShareRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.model.ChatProject
import com.garfiec.librechat.core.model.ProjectChatListItem
import com.garfiec.librechat.core.model.permissions.PermissionType
import com.garfiec.librechat.core.model.permissions.canShareProjectChats
import com.garfiec.librechat.core.model.permissions.shareScopes
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * A project's sharing (v0.8.10-rc1): the chats members share with it, read-only, and its owner's
 * Share dialog over the project's ACL ([access]). The project page hands each loaded [ChatProject]
 * to [bind]; who may share it and whether the section shows follow from it, as on the web.
 */
class ProjectSharingViewModel(
    private val projectId: String,
    private val repository: ProjectChatShareRepository,
    private val configRepository: ConfigRepository,
    private val roleRepository: RoleRepository,
    permissionsRepository: PermissionsRepository,
) : ViewModel() {

    /** The owner's Share dialog: who can open the project, as viewer or editor. */
    val access = AclController(AclPolicy.Project, permissionsRepository, roleRepository, viewModelScope)

    private val project = MutableStateFlow<ChatProject?>(null)
    private val page = MutableStateFlow(Page())
    private var loadJob: Job? = null

    val sharedChats: StateFlow<ProjectSharedChatsUi> = combine(project, page, roleRepository.userPermissions) { project, page, role ->
        render(project, page, role.canShareProjectChats())
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ProjectSharedChatsUi())

    /** Share shows for a project the user may share (SHARE on it) with a role that can share somehow. */
    val canShareProject: StateFlow<Boolean> = combine(project, roleRepository.userPermissions) { project, role ->
        project?.rights()?.canShare == true && role.shareScopes(PermissionType.PROJECTS).canShare
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val supported: Boolean
        get() = BackendVersion.supportsFeature(configRepository.detectedBackend.value, MIN_VERSION, LANDED)

    fun bind(loaded: ChatProject?) {
        val first = project.value == null
        project.value = loaded
        if (loaded != null && first) load()
    }

    fun load() {
        if (!supported) return
        loadJob?.cancel()
        page.update { it.copy(isLoading = true, loadFailed = false) }
        loadJob = viewModelScope.launch {
            when (val result = repository.listChats(projectId)) {
                is Result.Success -> page.value = Page(
                    loaded = true,
                    chats = result.data.chats,
                    nextCursor = result.data.nextCursor,
                )
                is Result.Error -> page.update { it.copy(isLoading = false, loadFailed = true) }
                is Result.Loading -> Unit
            }
        }
    }

    fun loadMore() {
        val current = page.value
        val cursor = current.nextCursor ?: return
        if (current.isLoading || current.isLoadingMore) return
        page.update { it.copy(isLoadingMore = true) }
        viewModelScope.launch {
            when (val result = repository.listChats(projectId, cursor)) {
                is Result.Success -> page.update { now ->
                    val known = now.chats.mapTo(HashSet()) { it.chatId }
                    now.copy(
                        chats = now.chats + result.data.chats.filterNot { it.chatId in known },
                        nextCursor = result.data.nextCursor,
                        isLoadingMore = false,
                    )
                }
                is Result.Error -> page.update { it.copy(isLoadingMore = false, loadFailed = true) }
                is Result.Loading -> Unit
            }
        }
    }

    fun stop(chatId: String) {
        viewModelScope.launch {
            when (repository.stop(projectId, chatId)) {
                is Result.Success -> page.update { now -> now.copy(chats = now.chats.filterNot { it.chatId == chatId }) }
                else -> page.update { it.copy(stopFailed = true) }
            }
        }
    }

    fun consumeStopFailure() {
        page.update { it.copy(stopFailed = false) }
    }

    fun openShare() {
        if (canShareProject.value) access.open(projectId)
    }

    fun closeShare() {
        access.close()
    }

    private fun render(project: ChatProject?, page: Page, canShareChats: Boolean): ProjectSharedChatsUi {
        if (project == null || !supported) return ProjectSharedChatsUi()
        val isOwner = project.rights().canDelete
        val hasMembers = project.owner != null || (project.sharedWith ?: 0) > 0
        val pending = !page.loaded && !page.loadFailed
        val visible = page.chats.isNotEmpty() || page.loadFailed || (hasMembers && (pending || canShareChats))
        return ProjectSharedChatsUi(
            visible = visible,
            rows = page.chats.map {
                ProjectSharedChatRow(
                    chatId = it.chatId,
                    title = it.title,
                    author = it.author,
                    mine = it.mine,
                    updatedAt = it.updatedAt,
                    canStop = it.mine || isOwner,
                )
            },
            isLoading = page.isLoading && page.chats.isEmpty(),
            loadFailed = page.loadFailed && page.chats.isEmpty(),
            hasMore = page.nextCursor != null,
            isLoadingMore = page.isLoadingMore,
            stopFailed = page.stopFailed,
        )
    }

    private data class Page(
        val loaded: Boolean = false,
        val chats: List<ProjectChatListItem> = emptyList(),
        val nextCursor: String? = null,
        val isLoading: Boolean = false,
        val isLoadingMore: Boolean = false,
        val loadFailed: Boolean = false,
        val stopFailed: Boolean = false,
    )

    private companion object {
        const val MIN_VERSION = "0.8.10-rc1"
        const val LANDED = "2026-12-20"
    }
}
