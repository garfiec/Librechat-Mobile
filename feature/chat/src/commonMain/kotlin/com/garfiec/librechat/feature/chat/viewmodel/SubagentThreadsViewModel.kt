package com.garfiec.librechat.feature.chat.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.SubagentRepository
import com.garfiec.librechat.core.model.subagent.SubagentSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Read-only viewing of the child threads a conversation spawned (v0.8.8-rc2).
 *
 * **Everything is fetched lazily, on the user opening the sheet.** The index is the only place a
 * `threadId` exists, so nothing can be shown without it — and a conversation that never spawned a
 * child should cost no request at all.
 */
class SubagentThreadsViewModel(
    private val subagentRepository: SubagentRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SubagentThreadsUiState())
    val uiState: StateFlow<SubagentThreadsUiState> = _uiState.asStateFlow()

    private var loadedFor: String? = null

    /**
     * The tool call the LATEST [openFor] asked to focus.
     *
     * Read back when the index lands rather than captured by the launch: the sheet can be
     * dismissed and reopened on a different card while the first read is still out, and the
     * launching call's parameter then names the tap the user abandoned.
     */
    private var requestedFocus: String? = null

    /** A thread a card named directly; see [focusChild]. Moves with every request, like [requestedFocus]. */
    private var requestedThread: String? = null

    /** The screen can show a child's whole thread beside or over the chat; see [openThread]. */
    private var followsInPanel: Boolean = false

    /**
     * Reads the conversation's children on every open: each turn can spawn children and move
     * their status, so an index read earlier would miss them.
     *
     * Skipped entirely on a server KNOWN to predate the routes; an unplaceable one is asked,
     * because it is the population most likely to have them.
     */
    fun openFor(
        parentConversationId: String,
        focusParentToolCallId: String?,
        focusThreadId: String? = null,
        followsInPanel: Boolean = false,
    ) {
        this.followsInPanel = followsInPanel
        if (subagentRepository.isRuledOutForServer()) {
            _uiState.value = SubagentThreadsUiState(hasNoChildView = true)
            return
        }
        requestedFocus = focusParentToolCallId
        requestedThread = focusThreadId
        // A card that names its thread needs no index to open it whole.
        if (focusThreadId != null && followsInPanel && subagentRepository.supportsThreadMessages()) {
            _uiState.value = SubagentThreadsUiState(
                followed = FollowedSubagentThread(parentConversationId, focusThreadId, title = ""),
            )
            return
        }
        // Still reading this conversation's index: there is nothing to focus against yet, and
        // restarting would throw away a request already in flight. The read lands on
        // `requestedFocus`, which the line above has just moved to this tap.
        if (loadedFor == parentConversationId && _uiState.value.isLoadingIndex) return
        loadedFor = parentConversationId
        _uiState.value = SubagentThreadsUiState(isLoadingIndex = true)
        viewModelScope.launch {
            val result = subagentRepository.getChildren(parentConversationId)
            // The sheet moved to another conversation while this was in flight. Landing A's
            // children under B's header would leave focusChild fetching A's threadIds against B —
            // and on the failure arm, A's 404 would clear the state B is loading under.
            if (loadedFor != parentConversationId) return@launch
            when (result) {
                is Result.Success -> {
                    _uiState.value = _uiState.value.copy(
                        children = result.data.children,
                        childrenTruncated = result.data.childrenTruncated,
                        isLoadingIndex = false,
                    )
                    // The latest request's focus, not this launch's: a reopen on another card
                    // while the read was out has already moved it.
                    focusChild(parentConversationId, requestedFocus, requestedThread)
                }
                is Result.Error -> {
                    // NOTHING here is remembered. A 404 is per-conversation — missing, not yours,
                    // or itself a child thread — and never a verdict about the server, so caching
                    // it would let one conversation's answer suppress every other. A transient
                    // failure is not remembered either: pinning it would leave the sheet broken
                    // for this conversation until the nav entry is recreated.
                    loadedFor = null
                    _uiState.value = _uiState.value.copy(
                        isLoadingIndex = false,
                        hasNoChildView = result.isNotFound(),
                        error = result.message.takeUnless { _ -> result.isNotFound() },
                    )
                }
                is Result.Loading -> Unit
            }
        }
    }

    /**
     * Opens [threadId] when a card named one (a background subagent task's `subagent_thread_id`,
     * v0.8.9-rc1), else the child spawned by [parentToolCallId] when the index names one. A named
     * thread opens even when the bounded index left it out. A card whose child a whole index lacks
     * opens the panel on its "no longer available" state, not on the list.
     */
    private fun focusChild(parentConversationId: String, parentToolCallId: String?, threadId: String? = null) {
        val state = _uiState.value
        val target = threadId
            ?: parentToolCallId
                ?.let { id -> state.children.firstOrNull { it.parentToolCallId == id } }
                ?.threadId
        if (target != null) {
            openThread(parentConversationId, target)
        } else if (parentToolCallId != null && !state.childrenTruncated && followsInPanel &&
            subagentRepository.supportsThreadMessages()
        ) {
            _uiState.value = state.copy(followed = FollowedSubagentThread(parentConversationId, threadId = null, title = ""))
        }
    }

    /**
     * Opens [threadId]: its whole thread in the screen's panel where the server pages a child's
     * messages (v0.8.10-rc1), else the bounded thread view in this sheet.
     */
    fun openThread(parentConversationId: String, threadId: String) {
        if (followsInPanel && subagentRepository.supportsThreadMessages()) {
            val title = _uiState.value.children.firstOrNull { it.threadId == threadId }?.let { child ->
                child.title.ifBlank { child.subagentType }
            }.orEmpty()
            _uiState.value = _uiState.value.copy(
                followed = FollowedSubagentThread(parentConversationId, threadId, title),
                error = null,
            )
            return
        }
        _uiState.value = _uiState.value.copy(
            openThreadId = threadId,
            openThread = null,
            isLoadingThread = true,
            error = null,
        )
        viewModelScope.launch {
            val result = subagentRepository.getThread(parentConversationId, threadId)
            // The selection moved on while this was in flight — the user went back to the list, or
            // opened a different child. Landing this page anyway would re-open a thread nobody
            // asked for, under the wrong header.
            if (_uiState.value.openThreadId != threadId) return@launch
            when (result) {
                is Result.Success -> _uiState.value = _uiState.value.copy(
                    openThread = result.data,
                    isLoadingThread = false,
                )
                // The thread never opened, so the id has to go with the spinner. Left set, the
                // sheet falls past every thread arm of its `when` and draws the child list again
                // — under a back arrow (gated on [SubagentThreadsUiState.isShowingThread]) that
                // returns to the list the user is already looking at. The tap reads as a no-op.
                is Result.Error -> _uiState.value = _uiState.value.copy(
                    openThreadId = null,
                    isLoadingThread = false,
                    error = result.message,
                )
                is Result.Loading -> Unit
            }
        }
    }

    /**
     * Replaces the view with the page older than the current one.
     *
     * The server refuses `taskId` and `cursor` together, so paging is always a plain cursor read.
     */
    fun loadOlder(parentConversationId: String) {
        val state = _uiState.value
        val cursor = state.openThread?.nextCursor ?: return
        val threadId = state.openThreadId ?: return
        if (state.isLoadingOlder) return
        _uiState.value = state.copy(isLoadingOlder = true, error = null)
        viewModelScope.launch {
            val result = subagentRepository.getOlderPage(parentConversationId, threadId, cursor)
            // Same rule as the thread read: a page for a thread that is no longer open would
            // re-open it.
            if (_uiState.value.openThreadId != threadId) return@launch
            when (result) {
                is Result.Success -> _uiState.value = _uiState.value.copy(
                    openThread = result.data,
                    isLoadingOlder = false,
                )
                is Result.Error -> _uiState.value = _uiState.value.copy(
                    isLoadingOlder = false,
                    error = result.message,
                )
                is Result.Loading -> Unit
            }
        }
    }

    /**
     * Returns to the child list, including from the spinner a thread load puts up.
     *
     * [SubagentThreadsUiState.isLoadingThread] has to be cleared too: the sheet renders the
     * spinner ahead of everything else, so leaving it set strands the user on a spinner with the
     * back arrow — gated on [SubagentThreadsUiState.isShowingThread] — already gone. The in-flight
     * read is left to finish and discards itself, since [openThreadId] no longer names it.
     */
    fun backToList() {
        _uiState.value = _uiState.value.copy(
            openThread = null,
            openThreadId = null,
            isLoadingThread = false,
            isLoadingOlder = false,
            error = null,
        )
    }

    /** The screen opened [SubagentThreadsUiState.followed] in its panel. */
    fun onFollowedHandled() {
        _uiState.value = _uiState.value.copy(followed = null)
    }

    fun clearError() {
        _uiState.value = _uiState.value.copy(error = null)
    }

    private fun Result.Error.isNotFound(): Boolean =
        (exception as? ApiException)?.statusCode == HTTP_NOT_FOUND

    private companion object {
        const val HTTP_NOT_FOUND = 404
    }
}

/**
 * This thread with its author: the agent the index says ran it, named and drawn as the chat names
 * that agent ([agentNames], [agentAvatars]). An agent the reader's list lacks leaves the rows as stored.
 */
internal fun FollowedSubagentThread.withAuthor(
    children: List<SubagentSummary>,
    agentNames: Map<String, String>,
    agentAvatars: Map<String, String>,
): FollowedSubagentThread {
    val agentId = threadId?.let { id -> children.firstOrNull { it.threadId == id }?.agentId } ?: return this
    val name = agentNames[agentId] ?: return this
    return copy(authorName = name, authorAvatar = agentAvatars[agentId])
}
