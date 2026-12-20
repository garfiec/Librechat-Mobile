package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.data.repository.ChatRepository
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.TitleStreamEvent
import com.garfiec.librechat.feature.chat.viewmodel.StreamingHandle
import com.garfiec.librechat.feature.chat.viewmodel.isRealTitle
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Follows a new chat's pending title over the title stream (0.8.10-rc1) while its first reply
 * streams on screen, so the top bar names the chat before the reply ends. One connection at a time,
 * closed with the run or when the app leaves the front; the Final's title read covers anything later.
 */
internal class TitleFollower(
    private val handle: StreamingHandle,
    private val chatRepository: ChatRepository,
    private val host: StreamingHost,
    private val liveReply: LiveReplyDelegate,
) {
    private var job: Job? = null

    /** A new chat on screen, still unnamed, on a server with the title stream. */
    private val wanted: Boolean
        get() = handle.state.let { state ->
            state.gates.titleStreamSupported && !state.isTemporaryChat &&
                (host.isNewConversation || host.isHandedOffNewChat) && !isRealTitle(state.conversationTitle)
        }

    fun follow(conversationId: String) {
        if (job != null || !wanted) return
        job = handle.scope.launch {
            chatRepository.followTitle(conversationId).collect { event ->
                if (event is TitleStreamEvent.Title) liveReply.apply(StreamEvent.TitleUpdate(conversationId, event.title))
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }
}
