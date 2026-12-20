package com.garfiec.librechat.core.notifications

import com.garfiec.librechat.core.common.identity.AccountId
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What a reply in progress is doing, as its live progress names it. */
enum class LiveReplyActivity { Starting, Thinking, UsingTools, Writing, WaitingForYou }

/**
 * A reply the user started and left streaming: [title] is the chat's, [sender] the agent or model
 * writing it, [step] counts its tool calls plus the current one, [startedAtEpochMs] when it began.
 */
data class LiveReply(
    val accountId: AccountId,
    val conversationId: String,
    val title: String?,
    val sender: String?,
    val step: Int,
    val activity: LiveReplyActivity,
    val startedAtEpochMs: Long,
)

/** Keeps the app's process, and so a reply's stream, running while the app is in the background. */
interface LiveReplyKeepAlive {
    /** Whether this device can keep a reply streaming in the background and show its live progress. */
    fun available(): Boolean

    /**
     * Starts keeping the process alive for [LiveReplies.current]; call as the app leaves the foreground.
     * False when the system refused, so the caller detaches as it would without one.
     */
    fun start(): Boolean
}

/** The keep-alive of a platform that has none: a left reply detaches and the reply watcher announces it. */
object NoLiveReplyKeepAlive : LiveReplyKeepAlive {
    override fun available(): Boolean = false

    override fun start(): Boolean = false
}

/**
 * The one reply kept streaming after the user left the chat, with its live progress (Android 16+
 * Live Update). The chat publishes it and ends it; the platform's keep-alive shows it and relays Stop.
 */
class LiveReplies(
    private val keepAlive: LiveReplyKeepAlive,
    /** The app's own Replies notification switch. */
    private val replyNotificationsOn: () -> Boolean = { true },
) {
    private val _current = MutableStateFlow<LiveReply?>(null)
    val current: StateFlow<LiveReply?> = _current.asStateFlow()

    private val _stopRequests = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** Conversation ids whose reply the user stopped from the live progress. */
    val stopRequests: SharedFlow<String> = _stopRequests.asSharedFlow()

    /**
     * Shows [reply] and keeps its stream alive; false, with nothing shown, when it can't be kept.
     * Must run as the app leaves the foreground, while the platform still lets a foreground service start.
     */
    fun begin(reply: LiveReply): Boolean {
        if (!replyNotificationsOn() || !keepAlive.available()) return false
        _current.value = reply
        if (keepAlive.start()) return true
        end(reply.conversationId)
        return false
    }

    /** Updates the progress of the reply already shown; another chat's reply is ignored. */
    fun update(reply: LiveReply) {
        _current.update { shown -> if (shown?.conversationId == reply.conversationId) reply else shown }
    }

    /** Ends [conversationId]'s live progress, which lets the keep-alive stop. */
    fun end(conversationId: String) {
        _current.update { shown -> if (shown?.conversationId == conversationId) null else shown }
    }

    fun requestStop(conversationId: String) {
        _stopRequests.tryEmit(conversationId)
    }
}
