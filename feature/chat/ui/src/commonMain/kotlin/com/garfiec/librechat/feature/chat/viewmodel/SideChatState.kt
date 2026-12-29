package com.garfiec.librechat.feature.chat.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.preferences.SideChatStorage
import kotlin.time.Instant

/**
 * A side chat: questions about the chat answered in a copy of it, never added to the chat.
 * Its own flow, outside [ChatUiState], so a side reply streaming recomposes only the sheet.
 */
@Immutable
data class SideChatState(
    /** The sheet is up. Kept here so the pull, the ⋮ menu and a rotation all agree on it. */
    val open: Boolean = false,
    /** Finished side turns, oldest first: each question and its reply as the server saved them. */
    val turns: List<Message> = emptyList(),
    /** The question being answered, shown until its reply settles. */
    val pendingQuestion: String? = null,
    /** The passages [pendingQuestion] was asked about. */
    val pendingQuotes: List<String> = emptyList(),
    /** Passages of the chat the next question goes out with ("Ask in side chat" on a selection). */
    val quotes: List<String> = emptyList(),
    /** The reply so far while [phase] is [SideChatPhase.ANSWERING]. */
    val streamingText: String = "",
    val runningTools: List<String> = emptyList(),
    val phase: SideChatPhase = SideChatPhase.IDLE,
    val error: SideChatError? = null,
    /** A question that couldn't be answered, for the sheet to put back in its field. */
    val failedQuestion: String? = null,
    /** The side chat shown; its turns are [turns]. */
    val currentId: Int = 0,
    /**
     * The chat has moved on (a new reply, an edit, a regenerate, another branch) since this side
     * chat's first question, so it can be read but not continued. It stays so.
     */
    val readOnly: Boolean = false,
    /** When the shown side chat last got an answer; null before its first. */
    val lastActivity: Instant? = null,
    /** This chat's other side chats, each with at least one answered question, oldest first. */
    val others: List<SideChatSummary> = emptyList(),
    /** Kept in the chat list as a chat of its own (`SideChatStorage.SAVED`), so it can be opened there. */
    val saved: Boolean = false,
    /** The type the next side chat gets; null where there is no choice, and it is a temporary one. */
    val storageChoice: SideChatStorage? = null,
) {
    val busy: Boolean get() = phase != SideChatPhase.IDLE

    /** The shown side chat's first question; null while it has none. */
    val currentTitle: String? get() = turns.firstOrNull { it.isCreatedByUser }?.text ?: pendingQuestion
}

/** A side chat the sheet can switch to, named by its first question. */
@Immutable
data class SideChatSummary(
    val id: Int,
    val title: String,
    val lastActivity: Instant? = null,
    val readOnly: Boolean = false,
    val saved: Boolean = false,
)

enum class SideChatPhase {
    IDLE,

    /** Making or refreshing the hidden copy before the first question of a side chat. */
    PREPARING,
    ANSWERING,
}

enum class SideChatError {
    /** The hidden copy couldn't be made. */
    NOT_STARTED,

    /** The server runs one reply at a time for this account and the chat's reply is running. */
    BUSY,
    FAILED,
}

/**
 * The reply a side chat sees the chat up to: the displayed branch's latest finished reply, or null
 * when there is none, or in a comparison (two lanes, no single path to copy).
 */
val ChatUiState.sideChatTipMessageId: String?
    get() = if (comparisonState.isEnabled || conversationId == null) {
        null
    } else {
        displayMessages.lastOrNull { !it.message.isCreatedByUser && !it.message.unfinished }?.message?.messageId
    }
