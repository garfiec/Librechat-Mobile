package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.notifications.LiveReplies
import com.garfiec.librechat.core.notifications.LiveReply
import com.garfiec.librechat.core.notifications.LiveReplyActivity
import com.garfiec.librechat.feature.chat.screen.replySenderName
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Keeps the reply streaming when the user leaves the chat, where the platform can (Android 16+), and
 * publishes its progress to [LiveReplies] until it ends or the user comes back. Stop from the live
 * progress stops the run here, through the chat's own Stop.
 */
internal class LiveProgressDelegate(
    private val state: StateFlow<ChatUiState>,
    private val scope: CoroutineScope,
    private val liveReplies: LiveReplies?,
    private val accounts: ActiveAccountProvider,
    private val clock: Clock,
    private val onStop: () -> Unit,
) {
    private var startedAt: Instant? = null
    private var shown: Job? = null
    private var shownId: String? = null

    init {
        if (liveReplies != null) {
            scope.launch {
                state.map { it.isStreaming }.distinctUntilChanged().collect { streaming ->
                    startedAt = if (streaming) clock.now() else null
                }
            }
        }
    }

    /**
     * Called as the app leaves the foreground, while the platform still lets a foreground service
     * start. True when the reply stays attached under the live progress; false, and the caller detaches it.
     */
    fun keepStreaming(): Boolean {
        val replies = liveReplies ?: return false
        if (shown != null) return true
        val current = state.value
        if (!current.isStreaming || current.isTemporaryChat) return false
        val conversationId = current.conversationId ?: return false
        val account = accounts.currentAccountId() ?: return false
        val started = (startedAt ?: clock.now()).toEpochMilliseconds()
        if (!replies.begin(current.liveReply(account, conversationId, started))) return false
        shownId = conversationId
        shown = scope.launch {
            launch { replies.stopRequests.filter { it == conversationId }.collect { onStop() } }
            state.takeWhile { it.isStreaming && it.conversationId == conversationId }
                .map { it.liveReply(account, conversationId, started) }
                .distinctUntilChanged()
                .collect(replies::update)
            release()
        }
        return true
    }

    /** The user is back, the reply ended or the chat closed: the live progress goes. */
    fun release() {
        val job = shown
        shown = null
        shownId?.let { liveReplies?.end(it) }
        shownId = null
        job?.cancel()
    }
}

internal fun ChatUiState.liveReply(accountId: AccountId, conversationId: String, startedAtEpochMs: Long): LiveReply {
    val calls = activeToolCalls
    val running = calls.any { !it.isComplete && it.closedStatus == null }
    val activity = when {
        pendingAction != null -> LiveReplyActivity.WaitingForYou
        running -> LiveReplyActivity.UsingTools
        streamingContent.isNotBlank() -> LiveReplyActivity.Writing
        streamingThinking.isNotBlank() -> LiveReplyActivity.Thinking
        else -> LiveReplyActivity.Starting
    }
    return LiveReply(
        accountId = accountId,
        conversationId = conversationId,
        title = conversationTitle,
        sender = replySenderName(fallback = "").takeIf { it.isNotBlank() },
        step = calls.count { it.isComplete || it.closedStatus != null } + 1,
        activity = activity,
        startedAtEpochMs = startedAtEpochMs,
    )
}
