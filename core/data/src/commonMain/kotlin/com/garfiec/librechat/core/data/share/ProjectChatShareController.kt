package com.garfiec.librechat.core.data.share

import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.suspendRunCatching
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ProjectChatShareRepository
import com.garfiec.librechat.core.data.repository.ProjectRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.model.ChatProject
import com.garfiec.librechat.core.model.ProjectChatStatus
import com.garfiec.librechat.core.model.ShareProjectChatRequest
import com.garfiec.librechat.core.model.permissions.canShareProjectChats
import com.garfiec.librechat.core.model.share.ProjectChatShareError
import com.garfiec.librechat.core.model.share.ProjectChatShareNotice
import com.garfiec.librechat.core.model.share.ProjectChatShareState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The share sheet's "Share with project" part (v0.9.0-rc1, web `ShareChat`): shares a chat
 * read-only with the project it is in, updates the shared copy, or stops sharing it.
 *
 * Shown for a chat in a project when the role has PROJECTS SHARE_CHATS, and for a chat shared
 * already whatever the role, so its author can stop it. A chat in no project is left to the web.
 * Results that land after the sheet closed or moved on are dropped.
 */
class ProjectChatShareController(
    private val repository: ProjectChatShareRepository,
    private val projectRepository: ProjectRepository,
    private val configRepository: ConfigRepository,
    roleRepository: RoleRepository,
    private val scope: CoroutineScope,
) {
    private val phase = MutableStateFlow<Phase>(Phase.Hidden)
    private var generation = 0L
    private var conversationId: String? = null
    private var target: TargetResolver? = null

    val state: StateFlow<ProjectChatShareState> = combine(phase, roleRepository.userPermissions) { phase, role ->
        render(phase, role.canShareProjectChats())
    }.stateIn(scope, SharingStarted.Eagerly, ProjectChatShareState.Hidden)

    private val supported: Boolean
        get() = BackendVersion.supportsFeature(configRepository.detectedBackend.value, MIN_VERSION, LANDED)

    fun open(conversationId: String, target: TargetResolver?) {
        this.conversationId = conversationId
        this.target = target
        val gen = ++generation
        if (!supported) {
            phase.value = Phase.Hidden
            return
        }
        phase.value = Phase.Loading
        scope.launch { load(gen, conversationId) }
    }

    fun close() {
        generation++
        conversationId = null
        target = null
        phase.value = Phase.Hidden
    }

    fun retry() {
        val id = conversationId ?: return
        if (phase.value != Phase.Failed) return
        val gen = ++generation
        phase.value = Phase.Loading
        scope.launch { load(gen, id) }
    }

    fun setIncludeFiles(include: Boolean) {
        phase.update { if (it is Phase.Ready && !it.busy) it.copy(includeFiles = include) else it }
    }

    fun share() {
        val current = phase.value as? Phase.Ready ?: return
        val id = conversationId ?: return
        val projectId = current.status.shared?.projectId ?: current.status.projectId ?: return
        if (current.busy || current.status.shared?.detached == true) return
        val gen = generation
        phase.value = current.copy(busy = true, error = null, notice = null)
        scope.launch {
            val targetId = when (val resolved = target?.let { suspendRunCatching { it.resolve() }.getOrNull() }) {
                is ShareTarget.Saved -> resolved.messageId
                ShareTarget.NotSaved -> return@launch failShare(gen, current, ProjectChatShareError.NOT_SAVED)
                ShareTarget.NoMessages -> return@launch failShare(gen, current, ProjectChatShareError.NO_MESSAGES)
                null -> null
            }
            val request = ShareProjectChatRequest(
                conversationId = id,
                targetMessageId = targetId,
                files = current.includeFiles.takeIf { current.status.canIncludeFiles },
            )
            val result = repository.share(projectId, request)
            if (gen != generation) return@launch
            when (result) {
                is Result.Success -> {
                    val notice = if (current.status.shared != null) ProjectChatShareNotice.UPDATED else ProjectChatShareNotice.SHARED
                    reload(gen, id, current.copy(busy = false), notice)
                }
                is Result.Error -> failShare(gen, current, result.shareError())
                is Result.Loading -> Unit
            }
        }
    }

    fun stop() {
        val current = phase.value as? Phase.Ready ?: return
        val id = conversationId ?: return
        val shared = current.status.shared ?: return
        if (current.busy) return
        val gen = generation
        phase.value = current.copy(busy = true, error = null, notice = null)
        scope.launch {
            val result = repository.stop(shared.projectId, shared.chatId)
            if (gen != generation) return@launch
            if (result is Result.Success) {
                reload(gen, id, current.copy(busy = false), ProjectChatShareNotice.STOPPED)
            } else {
                phase.value = current.copy(busy = false, error = ProjectChatShareError.STOP_FAILED)
            }
        }
    }

    private fun failShare(gen: Long, current: Phase.Ready, error: ProjectChatShareError) {
        if (gen == generation) phase.value = current.copy(busy = false, error = error, notice = null)
    }

    private suspend fun load(gen: Long, id: String) {
        val result = repository.getStatus(id)
        if (gen != generation) return
        phase.value = when (result) {
            is Result.Success -> ready(result.data)
            // A chat the server doesn't know, or a server without the route, has nothing to show.
            is Result.Error -> if ((result.exception as? ApiException)?.statusCode == HTTP_NOT_FOUND) Phase.Hidden else Phase.Failed
            is Result.Loading -> return
        }
    }

    /** After a change, what the server now holds; [fallback] keeps the section if that read fails. */
    private suspend fun reload(gen: Long, id: String, fallback: Phase.Ready, notice: ProjectChatShareNotice) {
        val result = repository.getStatus(id)
        if (gen != generation) return
        val next = (result as? Result.Success)?.let { ready(it.data) } ?: fallback
        phase.value = next.copy(notice = notice)
    }

    private suspend fun ready(status: ProjectChatStatus): Phase.Ready {
        val projectId = status.shared?.projectId ?: status.projectId
        val project = projectId?.takeUnless { status.shared?.detached == true }
            ?.let { (projectRepository.getProject(it) as? Result.Success)?.data }
        return Phase.Ready(status = status, project = project, includeFiles = status.shared?.files ?: true)
    }

    private fun render(phase: Phase, canShareChats: Boolean): ProjectChatShareState = when (phase) {
        Phase.Hidden -> ProjectChatShareState.Hidden
        Phase.Loading -> if (canShareChats) ProjectChatShareState.Loading else ProjectChatShareState.Hidden
        Phase.Failed -> if (canShareChats) ProjectChatShareState.Failed else ProjectChatShareState.Hidden
        is Phase.Ready -> {
            val status = phase.status
            val shared = status.shared
            val visible = shared != null || (canShareChats && !status.temporary && status.projectId != null)
            if (!visible) {
                ProjectChatShareState.Hidden
            } else {
                val canSubmit = canShareChats && shared?.detached != true
                ProjectChatShareState.Ready(
                    projectName = phase.project?.name,
                    shared = shared != null,
                    sharedAt = shared?.updatedAt,
                    newer = shared?.newer ?: 0,
                    detached = shared?.detached == true,
                    ownerOnly = shared == null && phase.project?.sharedWith == 0,
                    messages = status.messages,
                    tools = status.tools,
                    files = if (canSubmit && status.canIncludeFiles) status.files else 0,
                    includeFiles = phase.includeFiles,
                    canSubmit = canSubmit,
                    busy = phase.busy,
                    error = phase.error,
                    notice = phase.notice,
                )
            }
        }
    }

    private sealed interface Phase {
        data object Hidden : Phase
        data object Loading : Phase
        data object Failed : Phase
        data class Ready(
            val status: ProjectChatStatus,
            val project: ChatProject?,
            val includeFiles: Boolean,
            val busy: Boolean = false,
            val error: ProjectChatShareError? = null,
            val notice: ProjectChatShareNotice? = null,
        ) : Phase
    }

    private companion object {
        const val MIN_VERSION = "0.9.0-rc1"
        const val LANDED = "2026-12-20"
        const val HTTP_NOT_FOUND = 404

        /** Upstream `ShareChat` REASONS, by the refusal's `code`. */
        fun Result.Error.shareError(): ProjectChatShareError {
            val body = (exception as? ApiException)?.body
            val code = body?.let { text ->
                runCatching { Json.parseToJsonElement(text).jsonObject["code"]?.jsonPrimitive?.content }.getOrNull()
            }
            return when (code) {
                "temporary" -> ProjectChatShareError.TEMPORARY
                "changing", "target_not_found", "TARGET_MESSAGE_NOT_FOUND" -> ProjectChatShareError.NOT_SAVED
                "empty", "NO_MESSAGES" -> ProjectChatShareError.NO_MESSAGES
                else -> ProjectChatShareError.FAILED
            }
        }
    }
}
