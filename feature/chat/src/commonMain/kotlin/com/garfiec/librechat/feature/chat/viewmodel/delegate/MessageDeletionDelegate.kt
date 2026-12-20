package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.MessageRepository
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.feature.chat.util.buildActiveMessagePath
import com.garfiec.librechat.feature.chat.util.childrenOf
import com.garfiec.librechat.feature.chat.util.withDeletionUndone
import com.garfiec.librechat.feature.chat.util.withoutDeletedMessage
import com.garfiec.librechat.feature.chat.viewmodel.ChatNotice
import com.garfiec.librechat.feature.chat.viewmodel.MessageDeletionHandle
import com.garfiec.librechat.feature.chat.viewmodel.MessagesState
import com.garfiec.librechat.feature.chat.viewmodel.PendingMessageDeletion
import com.garfiec.librechat.feature.chat.viewmodel.canDeleteMessages
import com.garfiec.librechat.feature.chat.viewmodel.pendingMessageDeletion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Message delete with Undo (v0.8.10-rc1, where the server re-parents the deleted message's
 * children). [delete] takes the row off screen at once, as the server will leave the thread; the
 * DELETE goes out only when its Undo lapses or the chat is left ([commit]), and the thread is then
 * read back so the tree is the server's, never re-parented here for good. A refusal puts the row
 * back with the server's reason.
 *
 * Pending rows live in [MessagesState.pendingDeletions], which the message observer applies to
 * every read, so a Room emission before the read-back can't bring a row back.
 */
class MessageDeletionDelegate(
    private val handle: MessageDeletionHandle,
    private val messageRepository: MessageRepository,
    private val activeAccountProvider: ActiveAccountProvider,
    /** Outlives the ViewModel: leaving the chat sends a waiting DELETE instead of dropping it. */
    private val commitScope: CoroutineScope,
    /** Reads a temporary chat back into memory; a saved chat's Room rows re-emit by themselves. */
    private val reloadTemporaryChat: (conversationId: String, onSettled: () -> Unit) -> Unit,
) {
    private class Origin(val account: AccountId?, val temporary: Boolean)

    private val origins = mutableMapOf<Long, Origin>()
    private var nextId = 0L

    val hasPending: Boolean get() = handle.state.content.pendingDeletions.isNotEmpty()

    fun delete(messageId: String) {
        val state = handle.state
        if (!state.canDeleteMessages) return
        val conversationId = state.conversationId ?: return
        val messages = state.content.messages
        val index = messages.indexOfFirst { it.messageId == messageId }
        if (index < 0) return
        // Only the newest deletion has an Undo; an earlier one waiting goes out now.
        state.pendingMessageDeletion?.let { commit(it.id) }
        val removed = messages[index]
        val pending = PendingMessageDeletion(
            id = ++nextId,
            conversationId = conversationId,
            removed = removed,
            index = index,
            promoted = messages.childrenOf(removed),
        )
        origins[pending.id] = Origin(activeAccountProvider.currentAccountId(), state.isTemporaryChat)
        handle.update {
            val rest = content.messages.withoutDeletedMessage(removed)
            content = content.copy(
                messages = rest,
                displayMessages = buildActiveMessagePath(rest, content.activeBranches),
                pendingDeletions = content.pendingDeletions + pending,
            )
        }
    }

    fun undo(id: Long) {
        val pending = handle.state.content.pendingDeletions.find { it.id == id && !it.committing } ?: return
        origins.remove(id)
        restore(pending)
    }

    /** Sends the DELETE for [id]; a no-op once it is out. */
    fun commit(id: Long) {
        val pending = handle.state.content.pendingDeletions.find { it.id == id && !it.committing } ?: return
        val origin = origins.remove(id) ?: Origin(activeAccountProvider.currentAccountId(), handle.state.isTemporaryChat)
        handle.update {
            content = content.copy(
                pendingDeletions = content.pendingDeletions.map { if (it.id == id) it.copy(committing = true) else it },
            )
        }
        commitScope.launch {
            val cid = pending.conversationId
            when (val result = messageRepository.deleteMessage(cid, pending.removed.messageId, origin.account)) {
                is Result.Success -> if (origin.temporary) {
                    // The load runs on the chat's own (main) scope: this one is a background dispatcher.
                    handle.scope.launch { reloadTemporaryChat(cid) { settle(id) } }
                } else {
                    messageRepository.refreshMessages(cid, origin.account, toolPreviews = true)
                    settle(id)
                }
                is Result.Error -> {
                    restore(pending)
                    val notice = noticeFor(result)
                    handle.update {
                        error = notice.marker()
                        if (notice == ChatNotice.MESSAGE_DELETE_AGENT_THREAD) messageDeletionLocked = true
                    }
                }
                is Result.Loading -> Unit
            }
        }
    }

    /** Every waiting deletion goes out, then waits (bounded) for the thread to be read back. */
    suspend fun commitAllAndAwait() {
        handle.state.content.pendingDeletions.forEach { commit(it.id) }
        withTimeoutOrNull(SETTLE_WAIT_MS) {
            handle.stateFlow.first { it.content.pendingDeletions.isEmpty() }
        }
    }

    /** The chat is going away: whatever is still waiting goes out. */
    fun commitAll() {
        handle.state.content.pendingDeletions.forEach { commit(it.id) }
    }

    private fun settle(id: Long) {
        handle.update {
            content = content.copy(pendingDeletions = content.pendingDeletions.filterNot { it.id == id })
        }
    }

    private fun restore(pending: PendingMessageDeletion) {
        handle.update {
            val rows = content.messages.withDeletionUndone(pending)
            content = content.copy(
                messages = rows,
                // A run that started meanwhile owns the path (its anchor); the next rebuild shows the row.
                displayMessages = if (content.isStreaming) {
                    content.displayMessages
                } else {
                    buildActiveMessagePath(rows, content.activeBranches)
                },
                pendingDeletions = content.pendingDeletions.filterNot { it.id == pending.id },
            )
        }
    }

    private fun noticeFor(error: Result.Error): ChatNotice =
        when (ServerErrorCode.generationCodeOf((error.exception as? ApiException)?.body)) {
            "conversation_busy" -> ChatNotice.MESSAGE_DELETE_BUSY
            "agent_history_locked" -> ChatNotice.MESSAGE_DELETE_AGENT_THREAD
            "compaction_history_locked" -> ChatNotice.MESSAGE_DELETE_COMPACTED
            "assistants_history_locked", "CONVERSATION_ENDPOINT_RETIRED" -> ChatNotice.MESSAGE_DELETE_READ_ONLY
            else -> ChatNotice.MESSAGE_DELETE_FAILED
        }

    private companion object {
        const val SETTLE_WAIT_MS = 15_000L
    }
}
