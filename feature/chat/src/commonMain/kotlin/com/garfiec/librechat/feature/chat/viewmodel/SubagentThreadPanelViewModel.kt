package com.garfiec.librechat.feature.chat.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.EndpointConstants
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.FileRepository
import com.garfiec.librechat.core.data.repository.SubagentRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.content.AgentToolCall
import com.garfiec.librechat.core.model.media.IconSource
import com.garfiec.librechat.core.network.client.ServerUrlProvider
import com.garfiec.librechat.core.ui.media.MediaItem
import com.garfiec.librechat.core.ui.media.MediaPreviewState
import com.garfiec.librechat.feature.chat.util.MessageNode
import com.garfiec.librechat.feature.chat.util.ToolPartKey
import com.garfiec.librechat.feature.chat.util.ToolPartStatus
import com.garfiec.librechat.feature.chat.util.buildActiveMessagePath
import com.garfiec.librechat.feature.chat.util.extractBranchMedia
import com.garfiec.librechat.feature.chat.util.withAttachmentSources
import com.garfiec.librechat.feature.chat.util.withHydratedToolParts
import com.garfiec.librechat.feature.chat.util.withReplyAvatars
import com.garfiec.librechat.feature.chat.viewmodel.delegate.locate
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * One child thread read whole in the screen's panel (v0.8.10-rc1): its newest page on open, older
 * pages on request, a previewed tool call's full part when its card opens. Read-only; the server is
 * the only copy (nothing is cached).
 *
 * Rows are merged by id, so a refresh that re-reads the newest page keeps the older pages loaded.
 */
class SubagentThreadPanelViewModel(
    private val subagentRepository: SubagentRepository,
    private val fileRepository: FileRepository,
    private val userRepository: UserRepository,
    serverUrlProvider: ServerUrlProvider,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SubagentThreadPanelUiState(baseUrl = serverUrlProvider.getBaseUrl()))
    val uiState: StateFlow<SubagentThreadPanelUiState> = _uiState.asStateFlow()

    private val _toolStatuses = MutableStateFlow<Map<ToolPartKey, ToolPartStatus>>(emptyMap())
    val toolStatuses: StateFlow<Map<ToolPartKey, ToolPartStatus>> = _toolStatuses.asStateFlow()

    private var thread: FollowedSubagentThread? = null
    private var rows: List<Message> = emptyList()

    /** The cursor of the page before the oldest one loaded; null once the first row is in. */
    private var earlier: String? = null
    private var loadedParts: Map<ToolPartKey, AgentToolCall> = emptyMap()
    private var newestJob: Job? = null
    private var cachedUserId: String? = null

    fun open(target: FollowedSubagentThread) {
        if (thread == target) return
        thread = target
        rows = emptyList()
        earlier = null
        loadedParts = emptyMap()
        _toolStatuses.value = emptyMap()
        if (target.threadId == null) {
            _uiState.update {
                SubagentThreadPanelUiState(baseUrl = it.baseUrl, isLoading = false, error = SubagentThreadPanelError.NOT_FOUND)
            }
            return
        }
        _uiState.update { SubagentThreadPanelUiState(baseUrl = it.baseUrl) }
        readNewest(target)
    }

    /** Re-reads the newest page, for what the child wrote since. */
    fun refresh() {
        val target = thread?.takeIf { it.threadId != null } ?: return
        if (newestJob?.isActive == true) return
        _uiState.update { it.copy(isRefreshing = it.error == null, isLoading = it.error != null, error = null) }
        readNewest(target)
    }

    private fun readNewest(target: FollowedSubagentThread) {
        val threadId = target.threadId ?: return
        newestJob = viewModelScope.launch {
            val result = subagentRepository.getThreadMessages(target.parentConversationId, threadId, cursor = null)
            if (thread != target) return@launch
            when (result) {
                is Result.Success -> {
                    // The first read sets where paging back starts; later reads leave older pages be.
                    if (rows.isEmpty()) earlier = result.data.earlier
                    rows = merged(rows, result.data.messages)
                    publish { it.copy(isLoading = false, isRefreshing = false, error = null) }
                }
                is Result.Error -> _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        // A failed refresh leaves what is on screen; only an empty panel says why.
                        error = if (rows.isEmpty()) result.toPanelError() else null,
                    )
                }
                is Result.Loading -> Unit
            }
        }
    }

    fun loadEarlier() {
        val target = thread ?: return
        val threadId = target.threadId ?: return
        val cursor = earlier ?: return
        if (_uiState.value.isLoadingEarlier) return
        _uiState.update { it.copy(isLoadingEarlier = true, earlierFailed = false) }
        viewModelScope.launch {
            val result = subagentRepository.getThreadMessages(target.parentConversationId, threadId, cursor)
            if (thread != target) return@launch
            when (result) {
                is Result.Success -> {
                    earlier = result.data.earlier
                    rows = merged(result.data.messages, rows)
                    publish { it.copy(isLoadingEarlier = false) }
                }
                is Result.Error -> _uiState.update { it.copy(isLoadingEarlier = false, earlierFailed = true) }
                is Result.Loading -> Unit
            }
        }
    }

    /** Loads [key]'s full part unless it is loading or loaded; from a failure it retries. */
    fun requestToolPart(key: ToolPartKey) {
        val target = thread ?: return
        val threadId = target.threadId ?: return
        if (key in loadedParts || _toolStatuses.value[key] == ToolPartStatus.LOADING) return
        val located = locate(rows, key) ?: run {
            _toolStatuses.update { it + (key to ToolPartStatus.FAILED) }
            return
        }
        _toolStatuses.update { it + (key to ToolPartStatus.LOADING) }
        viewModelScope.launch {
            val result = subagentRepository.getThreadToolCallPart(
                parentConversationId = target.parentConversationId,
                threadId = threadId,
                messageId = located.message.messageId,
                partIndex = located.index,
                toolCallId = key.identity.toolCallId,
                stepId = key.identity.stepId,
                agentId = key.identity.agentId,
            )
            if (thread != target) return@launch
            when (result) {
                is Result.Success -> {
                    loadedParts = loadedParts + (key to result.data)
                    _toolStatuses.update { it - key }
                    publish { it }
                }
                is Result.Error -> {
                    Logger.w(result.exception) { "Child thread tool call failed to load (${key.identity.toolCallId})" }
                    _toolStatuses.update { it + (key to ToolPartStatus.FAILED) }
                }
                is Result.Loading -> Unit
            }
        }
    }

    fun openMedia(url: String) {
        if (url.isBlank()) return
        val state = _uiState.value
        val items = extractBranchMedia(state.displayMessages, emptyList(), emptyList(), state.baseUrl)
        val index = items.indexOfFirst { it.url == url }
        val shown = if (index >= 0) items else listOf(MediaItem(url = url, contentDescription = ""))
        val attachments = state.displayMessages.flatMap { it.message.attachments.orEmpty() }
        _uiState.update {
            it.copy(
                mediaPreview = MediaPreviewState(
                    items = withAttachmentSources(shown, attachments, state.baseUrl),
                    initialIndex = index.coerceAtLeast(0),
                ),
            )
        }
    }

    fun closeMedia() {
        _uiState.update { it.copy(mediaPreview = null) }
    }

    suspend fun downloadAttachment(attachment: Attachment): ByteArray? {
        val userId = cachedUserId
            ?: (userRepository.getUser() as? Result.Success)?.data?.id?.also { cachedUserId = it }
        return (fileRepository.downloadAttachment(attachment, userId) as? Result.Success)?.data
    }

    private fun publish(transform: (SubagentThreadPanelUiState) -> SubagentThreadPanelUiState) {
        val display = buildActiveMessagePath(rows)
            .withReplyAvatars(fallbackEndpoint = null, serverUrl = _uiState.value.baseUrl, endpointConfigs = null)
            .withChildAuthor(thread?.authorName, thread?.authorAvatar)
            .withHydratedToolParts(loadedParts)
        _uiState.update { transform(it).copy(displayMessages = display, canLoadEarlier = earlier != null) }
    }

    private fun Result.Error.toPanelError(): SubagentThreadPanelError =
        if ((exception as? ApiException)?.statusCode == HTTP_NOT_FOUND) {
            SubagentThreadPanelError.NOT_FOUND
        } else {
            SubagentThreadPanelError.FAILED
        }

    private companion object {
        const val HTTP_NOT_FOUND = 404
    }
}

/**
 * Every reply in a child thread is the thread's agent, as web's panel writes one author for every
 * child turn: the row's stored sender is an agent id, not a name.
 */
internal fun List<MessageNode>.withChildAuthor(name: String?, avatar: String?): List<MessageNode> {
    if (name == null) return this
    val icon = IconSource(EndpointConstants.AGENTS, avatar)
    return map { node ->
        if (node.message.isCreatedByUser) node else node.copy(message = node.message.copy(sender = name), avatar = icon)
    }
}

/** [older] then [newer], oldest first; a row in both takes [newer]'s copy at [older]'s place. */
internal fun merged(older: List<Message>, newer: List<Message>): List<Message> {
    if (older.isEmpty()) return newer
    val newerById = newer.associateBy { it.messageId }
    val kept = older.map { newerById[it.messageId] ?: it }
    val keptIds = kept.mapTo(HashSet()) { it.messageId }
    return kept + newer.filter { it.messageId !in keptIds }
}
