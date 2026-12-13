package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.MessageRepository
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.playground.PlaygroundInsertRequest
import com.garfiec.librechat.core.model.playground.PlaygroundRole
import com.garfiec.librechat.core.model.playground.PlaygroundSelection
import com.garfiec.librechat.core.model.playground.REASON_AGENT_LOCKED
import com.garfiec.librechat.core.model.playground.REASON_ASSISTANTS_LOCKED
import com.garfiec.librechat.core.model.playground.REASON_BUSY
import com.garfiec.librechat.core.model.playground.REASON_COMPACTED
import com.garfiec.librechat.core.model.playground.REASON_STALE
import com.garfiec.librechat.feature.chat.viewmodel.ChatNotice
import com.garfiec.librechat.feature.chat.viewmodel.InsertRole
import com.garfiec.librechat.feature.chat.viewmodel.PlaygroundHandle
import com.garfiec.librechat.feature.chat.viewmodel.PlaygroundInsert
import com.garfiec.librechat.feature.chat.viewmodel.canInsertInHistory
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * The composer's insert mode (Playground, 0.8.10-rc1; web's `Playground/Gap.tsx`). [start] stashes
 * the composer's text and asks the server whether the history can be written; Send then calls
 * [submit], which writes the composer's text below the anchor as a user or assistant turn and reads
 * the thread back. Nothing here starts a reply or touches the stream. Leaving the mode, by [cancel] or
 * a saved write, puts the stashed text back.
 *
 * A refused write keeps the draft. `playground_stale` re-reads the revision and takes a new request
 * id, so the next Send goes against the history as it now stands.
 */
@OptIn(ExperimentalUuidApi::class)
class PlaygroundDelegate(
    private val handle: PlaygroundHandle,
    private val messageRepository: MessageRepository,
    /** Reads the thread back from the server (network-first, temporary chats in memory). */
    private val reloadThread: (conversationId: String) -> Unit,
) {
    private var stashedText: String = ""
    private var revision: String? = null
    private var requestId: String = ""
    private var conversationId: String? = null

    /** The open insert's history read; a late answer must not end or ready a later one. */
    private var readJob: Job? = null

    fun start(messageId: String) {
        val state = handle.state
        if (!state.canInsertInHistory) return
        val cid = state.conversationId ?: return
        val anchor = state.messages.find { it.messageId == messageId } ?: return
        conversationId = cid
        stashedText = state.composer.inputText
        requestId = Uuid.random().toString()
        handle.update {
            playgroundInsert = PlaygroundInsert(
                anchorMessageId = anchor.messageId,
                anchorSnippet = anchorSnippet(anchor),
                // Web's default: the turn that would answer the anchor.
                role = if (anchor.isCreatedByUser) InsertRole.ASSISTANT else InsertRole.USER,
            )
            inputText = ""
        }
        readJob?.cancel()
        readJob = handle.scope.launch { readState(cid, anchor.messageId) }
    }

    fun setRole(role: InsertRole) {
        handle.update {
            playgroundInsert = playgroundInsert?.let { if (it.saving) it else it.copy(role = role) }
        }
    }

    /** Leaves insert mode and puts the stashed text back. Not while a write is out. */
    fun cancel() {
        val insert = handle.state.history.playgroundInsert ?: return
        if (insert.saving) return
        end()
    }

    fun submit() {
        val state = handle.state
        val insert = state.history.playgroundInsert ?: return
        val cid = conversationId ?: return
        val text = state.composer.inputText.trim()
        if (!insert.ready || insert.saving || text.isEmpty() || state.isStreaming) return
        val request = PlaygroundInsertRequest(
            requestId = requestId,
            revision = revision,
            role = if (insert.role == InsertRole.ASSISTANT) PlaygroundRole.ASSISTANT else PlaygroundRole.USER,
            text = text,
            parentMessageId = insert.anchorMessageId,
            selection = selectionOf(state.selectedEndpoint, state.selectedModel, state.selectedSpec)
                .takeIf { insert.role == InsertRole.ASSISTANT },
        )
        handle.update { playgroundInsert = playgroundInsert?.copy(saving = true) }
        // Don't commit a deletion still waiting on its Undo first: a DELETE writes a new history
        // revision, so this request would come back playground_stale.
        handle.scope.launch {
            when (val result = messageRepository.insertPlayground(cid, request)) {
                is Result.Success -> {
                    val written = result.data
                    handle.update {
                        // The anchor's replies now hang under the written turn: keep the branch the reader had.
                        activeBranches[insert.anchorMessageId]?.let { picked ->
                            activeBranches = activeBranches - insert.anchorMessageId + (written to picked)
                        }
                    }
                    end()
                    reloadThread(cid)
                }
                is Result.Error -> onRefused(cid, result)
                is Result.Loading -> Unit
            }
        }
    }

    private suspend fun readState(cid: String, anchorId: String) {
        when (val result = messageRepository.getPlayground(cid)) {
            is Result.Success -> {
                val playground = result.data
                val refusal = when {
                    playground.reason != null -> playground.reason
                    anchorId in playground.covered -> REASON_COMPACTED
                    else -> null
                }
                if (refusal != null) {
                    end(notice = noticeFor(refusal))
                    return
                }
                revision = playground.revision
                handle.update { playgroundInsert = playgroundInsert?.copy(ready = true) }
            }
            is Result.Error -> end(notice = ChatNotice.PLAYGROUND_FAILED)
            is Result.Loading -> Unit
        }
    }

    private suspend fun onRefused(cid: String, error: Result.Error) {
        val code = ServerErrorCode.generationCodeOf((error.exception as? ApiException)?.body)
        if (code == REASON_STALE) {
            // The history moved: the next Send goes against the revision it has now.
            (messageRepository.getPlayground(cid) as? Result.Success)?.data?.let { revision = it.revision }
            requestId = Uuid.random().toString()
        }
        handle.update {
            playgroundInsert = playgroundInsert?.copy(saving = false)
            this.error = noticeFor(code).marker()
        }
    }

    private fun end(notice: ChatNotice? = null) {
        readJob?.cancel()
        readJob = null
        val restored = stashedText
        stashedText = ""
        handle.update {
            playgroundInsert = null
            inputText = restored
            if (notice != null) error = notice.marker()
        }
    }

    private fun noticeFor(code: String?): ChatNotice = when (code) {
        REASON_BUSY -> ChatNotice.PLAYGROUND_BUSY
        REASON_STALE -> ChatNotice.PLAYGROUND_STALE
        REASON_COMPACTED -> ChatNotice.PLAYGROUND_COMPACTED
        REASON_AGENT_LOCKED -> ChatNotice.MESSAGE_DELETE_AGENT_THREAD
        REASON_ASSISTANTS_LOCKED -> ChatNotice.MESSAGE_DELETE_READ_ONLY
        else -> ChatNotice.PLAYGROUND_FAILED
    }
}

/**
 * Who an assistant turn is credited to: the chat's endpoint, its model (an agents chat's "model" is
 * its agent id, as web sends `agent_id`), and its spec.
 */
internal fun selectionOf(endpoint: String, model: String?, spec: String?): PlaygroundSelection? {
    val target = model?.takeIf { it.isNotEmpty() } ?: return null
    if (endpoint.isEmpty()) return null
    return PlaygroundSelection(endpoint = endpoint, model = target, spec = spec?.takeIf { it.isNotEmpty() })
}

/** One line of [message] for the insert header: its text, else its text parts, whitespace folded. */
internal fun anchorSnippet(message: Message): String {
    val raw = message.text.ifBlank {
        message.content.orEmpty().filter { it.type == ContentType.TEXT }.joinToString(" ") { it.text.orEmpty() }
    }
    val folded = raw.trim().replace(WHITESPACE, " ")
    return if (folded.length > SNIPPET_MAX) folded.take(SNIPPET_MAX).trimEnd() + "…" else folded
}

private val WHITESPACE = Regex("\\s+")
private const val SNIPPET_MAX = 80
