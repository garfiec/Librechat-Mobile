package com.garfiec.librechat.feature.chat.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.config.CurrencyConfig
import com.garfiec.librechat.core.model.usage.UsageAmount

/**
 * What the chat reads about its saved history beyond the thread itself. Written by the delegates
 * that own each field; in memory only.
 */
@Immutable
data class ChatHistoryState(
    /** Non-null while the composer writes a turn into the history instead of sending one. */
    val playgroundInsert: PlaygroundInsert? = null,
    /** File ids the conversation leaves out of later turns (0.8.10-rc1); null until read. */
    val excludedFiles: Set<String>? = null,
    /** An exclusion change from the recovery card is being saved; its buttons wait. */
    val fileExclusionSaving: Boolean = false,
    /** The open "Conversation info" sheet, computed once when it opened; null while closed. */
    val conversationInfo: ConversationInfo? = null,
    /** The open "Turn usage" sheet; null while closed. */
    val turnUsage: TurnUsageView? = null,
    /** The pull requests this chat follows (agent events); empty where none or not allowed. */
    val watches: EventWatchesUiState = EventWatchesUiState(),
)

/**
 * The Watching banner (web's `Chat/Watching.tsx`). [loadFailed]: the list could not be read and
 * none is known, so the banner says so rather than look like a chat that follows nothing.
 */
@Immutable
data class EventWatchesUiState(
    val watches: List<EventWatchView> = emptyList(),
    val loadFailed: Boolean = false,
    /** Watches whose Stop is out. */
    val stopping: Set<String> = emptySet(),
    val stopFailed: Boolean = false,
)

/** One followed pull request. [url] is an http(s) page or null; [pause] says why nothing arrives. */
@Immutable
data class EventWatchView(
    val id: String,
    val label: String,
    val url: String?,
    val pause: WatchPause?,
)

enum class WatchPause { SUBSCRIPTION_OFF, WATCHING_OFF, UNBOUND }

/**
 * What "Conversation info" shows (web's `Chat/Info.tsx`), read from the messages already held and
 * the cached conversation when the sheet opens. Dates are ISO strings, formatted where shown.
 * [usage] is null where the server turns context usage off; [UsageAmount.EMPTY] means none recorded.
 */
@Immutable
data class ConversationInfo(
    val conversationId: String,
    val title: String?,
    val createdAt: String?,
    val updatedAt: String?,
    val messages: Int,
    val responses: Int,
    val endpoint: String?,
    val model: String?,
    val agentId: String?,
    val spec: String?,
    val contextLimit: Int?,
    val maxOutputTokens: Int?,
    val temperature: Double?,
    val topP: Double?,
    val usage: UsageAmount?,
    /** All branches' cost, only where `interface.contextCost` is on and every part had one. */
    val cost: Double?,
    val subagentTokens: Int,
    val currency: CurrencyConfig?,
)

/** One reply's provider usage, from its saved `metadata.usage`; [usage] null reads "not available". */
@Immutable
data class TurnUsageView(
    val messageId: String,
    val usage: UsageAmount?,
    val cost: Double?,
    val currency: CurrencyConfig?,
)

/** The composer writes a turn into the history ([PlaygroundInsert]) rather than sending one. */
val ChatUiState.isInsertingInHistory: Boolean get() = history.playgroundInsert != null

/**
 * "Insert below" is offered (web's `canOfferPlayground`): `interface.playground`, a saved chat the
 * user can write to, nothing running, and the composer free for it.
 */
val ChatUiState.canInsertInHistory: Boolean
    get() = gates.playgroundEnabled && conversation.conversationId != null && !isStreaming &&
        !isConversationReadOnly && !conversation.endpointRetired && !comparisonState.isEnabled &&
        !isEditingQueued && history.playgroundInsert == null

/** Who a turn written into the history speaks as. */
enum class InsertRole { USER, ASSISTANT }

/**
 * The composer's insert mode (Playground, 0.8.10-rc1): Send writes [role]'s turn below
 * [anchorMessageId] instead of starting a reply. [ready] once the server said the history can be
 * written; [saving] while the write is out.
 */
@Immutable
data class PlaygroundInsert(
    val anchorMessageId: String,
    /** A one-line excerpt of the anchor, for the header. */
    val anchorSnippet: String,
    val role: InsertRole,
    val ready: Boolean = false,
    val saving: Boolean = false,
)
