package com.garfiec.librechat.feature.chat.viewmodel

import androidx.compose.runtime.Immutable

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
    /** A change to [excludedFiles] is being saved; a send waits for it, as for an upload. */
    val fileExclusionSaving: Boolean = false,
)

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
