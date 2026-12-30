package com.garfiec.librechat.feature.chat.viewmodel

import com.garfiec.librechat.core.model.error.StreamErrorType

/**
 * App-authored messages for the shared error channel (`ChatUiState.error`), carried as a marker and
 * localized where the channel is rendered (`localizedStreamError`), like
 * [com.garfiec.librechat.core.model.error.StreamErrorType]. Delegates cannot resolve compose
 * resources themselves: `getString` reads `Resources.getSystem()`, which is null under this
 * module's plain-JVM unit tests.
 *
 * Unlike a stream error a notice can carry arguments (a filename, a size), appended to the marker
 * after [ARG_SEPARATOR]. A marker that fails to parse renders as its raw text rather than nothing.
 */
enum class ChatNotice(val wire: String) {
    RENAME_FAILED("rename_failed"),

    /** 409 `conversation_title_ownership_not_ready`: the title is still being generated, or a run is going. */
    RENAME_NOT_READY("rename_not_ready"),

    /** 404 `conversation_not_found`. */
    RENAME_NOT_FOUND("rename_not_found"),
    DELETE_FAILED("delete_failed"),
    ARCHIVE_FAILED("archive_failed"),
    DUPLICATE_FAILED("duplicate_failed"),
    PRESET_SAVE_FAILED("preset_save_failed"),
    PRESET_DELETE_FAILED("preset_delete_failed"),
    PRESET_UPDATE_FAILED("preset_update_failed"),

    /** An external (Langfuse) prompt picked from `/` whose live text could not be read. */
    PROMPT_RESOLVE_FAILED("prompt_resolve_failed"),

    /** 404 `not_found` for an external prompt: Langfuse no longer has it. */
    PROMPT_NOT_FOUND("prompt_not_found"),

    /** 404 `not_available`: the admin turned Langfuse prompts off. */
    PROMPT_SOURCE_OFF("prompt_source_off"),

    /** `source_changed`, `not_configured` or `unauthorized`: only an admin can restore the Langfuse connection. */
    PROMPT_SOURCE_CHANGED("prompt_source_changed"),
    CONTINUE_RESPONSE_FAILED("continue_response_failed"),

    /** A message edit the server refused, when it gave no reason of its own. */
    MESSAGE_SAVE_FAILED("message_save_failed"),

    /** A message delete failed for a reason the server didn't name; the row is back. */
    MESSAGE_DELETE_FAILED("message_delete_failed"),

    /** 409 `conversation_busy`: a reply or another history change holds the conversation. */
    MESSAGE_DELETE_BUSY("message_delete_busy"),

    /** 409 `agent_history_locked`: an agent's execution history, read-only. */
    MESSAGE_DELETE_AGENT_THREAD("message_delete_agent_thread"),

    /** 409 `compaction_history_locked`: a saved summary includes the message. */
    MESSAGE_DELETE_COMPACTED("message_delete_compacted"),

    /** 409 `assistants_history_locked` or `CONVERSATION_ENDPOINT_RETIRED`. */
    MESSAGE_DELETE_READ_ONLY("message_delete_read_only"),

    /** 409 `conversation_busy` on a Playground read or write: a reply holds the history. */
    PLAYGROUND_BUSY("playground_busy"),

    /** 409 `playground_stale`: the history moved since the insert began; the draft stays. */
    PLAYGROUND_STALE("playground_stale"),

    /** The anchor is inside a saved summary (`covered`, or 409 `compaction_history_locked`). */
    PLAYGROUND_COMPACTED("playground_compacted"),

    /** A Playground read or write failed for a reason the server didn't name. */
    PLAYGROUND_FAILED("playground_failed"),

    /** "Retry without older files": the files could not be left out, so nothing was sent. */
    RETRY_OLDER_FILES_FAILED("retry_older_files_failed"),

    /** 409 `limit_exceeded`: the conversation already leaves out as many files as the server allows. */
    FILE_EXCLUSION_LIMIT("file_exclusion_limit"),

    /** Arg: the favorites limit. */
    FAVORITES_LIMIT("favorites_limit"),
    FAVORITES_UPDATE_FAILED("favorites_update_failed"),

    /** The chat's bookmarks couldn't be read, so the checklist closed. */
    BOOKMARKS_LOAD_FAILED("bookmarks_load_failed"),

    /** A checklist tick didn't save and was put back. */
    BOOKMARK_UPDATE_FAILED("bookmark_update_failed"),
    BOOKMARK_CREATE_FAILED("bookmark_create_failed"),

    /** Args: the filename, then the reason (server or exception text, shown as is). */
    UPLOAD_FAILED("upload_failed"),

    /** Arg: the filename. For a failure that came with no reason. */
    UPLOAD_FAILED_UNKNOWN("upload_failed_unknown"),

    /** Arg: the filename. */
    UPLOAD_UNREADABLE("upload_unreadable"),

    /** Args: the filename, then the server's size limit, already formatted. */
    UPLOAD_TOO_LARGE("upload_too_large"),

    /** Arg: the filename. The upload's `warning` keys: no fallback text for a turn without a reading tool. */
    UPLOAD_EXTRACTION_EMPTY("upload_extraction_empty"),
    UPLOAD_EXTRACTION_FAILED("upload_extraction_failed"),
    UPLOAD_EXTRACTION_PARSER_LIMIT("upload_extraction_parser_limit"),
    UPLOAD_EXTRACTION_POLICY("upload_extraction_policy"),
    UPLOAD_EXTRACTION_STORAGE_LIMIT("upload_extraction_storage_limit"),
    SPEECH_PERMISSION_DENIED("speech_permission_denied"),
    SPEECH_UNAVAILABLE("speech_unavailable"),

    /** A hands-free chat listened and heard nothing, so it stopped. */
    HANDS_FREE_HEARD_NOTHING("hands_free_heard_nothing"),

    /** The server's middleware refused a send with a code this build does not recognize. */
    SEND_REFUSED("send_refused"),

    /** The server's content filter blocked a send and gave no sentence of its own to show. */
    CONTENT_BLOCKED("content_blocked"),

    /** A send or queue left skill chips this chat can't run staged in the composer. */
    SKILLS_NOT_SENT("skills_not_sent"),

    /** Saving a queued edit removed skill chips this chat can't run from the queued message. */
    SKILLS_REMOVED_FROM_QUEUED("skills_removed_from_queued"),

    /**
     * Arg: whole seconds until the server's message limit lets a send through again. Rendered as a
     * plural in the largest unit that fits (see `localizedStreamError`).
     */
    MESSAGE_LIMIT_RETRY("message_limit_retry"),

    /**
     * The resume route's 403 "Decision not permitted for one or more tools": the policy no longer
     * allows a decision the user picked. Not the fingerprint 403; another decision can succeed.
     */
    TOOL_DECISION_NOT_PERMITTED("tool_decision_not_permitted"),

    /** The resume route's retryable 503 `resume_context_unavailable`; the pause stays answerable. */
    RESUME_CONTEXT_UNAVAILABLE("resume_context_unavailable"),

    /** A fork the server refused, or one that failed in transit. */
    FORK_FAILED("fork_failed"),

    /** Run Code on a reply's fenced block failed: refused (403/404/429) or the sandbox failed. */
    RUN_CODE_FAILED("run_code_failed"),

    /** A fork the server's rate limiter refused (429). */
    FORK_RATE_LIMITED("fork_rate_limited"),

    /**
     * "Branch without files" made a copy that still has its files: the server predates
     * `excludeFiles` and ignored it. The original conversation is unchanged.
     */
    BRANCH_WITHOUT_FILES_UNSUPPORTED("branch_without_files_unsupported"),

    /**
     * A send went out as "No workspace" because its coding agent's machine had nothing to pick
     * (offline, or a worker too old for workspaces): the chat is now sealed without files or commands.
     */
    CODE_WORKSPACE_SENT_WITHOUT("code_workspace_sent_without"),

    /** A workspace move/attach/detach refused as `locked`: the chat's decision changed elsewhere. */
    CODE_WORKSPACE_MOVE_STALE("code_workspace_move_stale"),

    /** A workspace change refused while a response is still running (409 without a `code`). */
    CODE_WORKSPACE_MOVE_BUSY("code_workspace_move_busy"),

    /** A workspace change that failed for any other reason. */
    CODE_WORKSPACE_MOVE_FAILED("code_workspace_move_failed"),

    /** A code approval mode pick the server didn't store; it applies from the next message. */
    CODE_APPROVAL_MODE_NOT_SAVED("code_approval_mode_not_saved"),

    /** The server declined to withdraw a queued message. */
    QUEUE_WITHDRAW_REFUSED("queue_withdraw_refused"),

    /** A withdrawal was refused for a queued message the server never confirmed holding. */
    QUEUE_WITHDRAW_UNCONFIRMED("queue_withdraw_unconfirmed"),

    /** A withdrawal was asked for while the previous one is still in flight. */
    QUEUE_WITHDRAW_BUSY("queue_withdraw_busy"),

    /** A queued message was sent before its edit could be saved; the edit was dropped. */
    QUEUE_EDIT_OVERTAKEN("queue_edit_overtaken"),

    /** A queued message opened for editing while the draft's files are still being attached or uploaded. */
    QUEUE_EDIT_WAITS_FOR_UPLOADS("queue_edit_waits_for_uploads"),

    /** "Send queued" while the server still holds a queued turn of this chat. */
    QUEUE_SERVER_HOLDS("queue_server_holds"),

    /** Locally queued messages left unsent were put back in the composer. */
    QUEUE_RESTORED_TO_COMPOSER("queue_restored_to_composer"),

    /** A compaction was queued into the live reply; it runs at the reply's next safe point. */
    COMPACTION_QUEUED("compaction_queued"),

    /** The server refused to queue a compaction into the live reply. */
    COMPACTION_QUEUE_FAILED("compaction_queue_failed"),

    /** The passage is on the next message already, as it is. */
    QUOTE_REPEATED("quote_repeated"),

    /** Arg: how many passages a message can hold. */
    QUOTE_LIMIT("quote_limit"),

    /** A reply to a passage was closed before it was added; quoting the passage again brings it back. */
    QUOTE_REPLY_KEPT("quote_reply_kept"),
    ;

    fun marker(vararg args: Any): String =
        (listOf("$MARKER_PREFIX$wire") + args.map { it.toString() }).joinToString(ARG_SEPARATOR)

    data class Parsed(val notice: ChatNotice, val args: List<String>)

    companion object {
        const val MARKER_PREFIX = "chat_notice:"

        /** U+001F (unit separator): a control character, so not one a filename or size will carry. */
        const val ARG_SEPARATOR = "\u001F"

        /** The notice [raw] is the marker of, or null if it is not one this build knows. */
        fun parse(raw: String): Parsed? {
            if (!raw.startsWith(MARKER_PREFIX)) return null
            val parts = raw.removePrefix(MARKER_PREFIX).split(ARG_SEPARATOR)
            val notice = entries.firstOrNull { it.wire == parts.first() } ?: return null
            return Parsed(notice, parts.drop(1))
        }

        /** [UPLOAD_FAILED] with [reason], or [UPLOAD_FAILED_UNKNOWN] when there is none. */
        fun uploadFailed(filename: String, reason: String?): String =
            if (reason.isNullOrBlank()) UPLOAD_FAILED_UNKNOWN.marker(filename) else UPLOAD_FAILED.marker(filename, reason)

        /** The notice for an upload's `warning`: a known key worded with [filename], any other text as is. */
        fun uploadWarning(filename: String, warning: String): String =
            UPLOAD_WARNINGS[warning]?.marker(filename) ?: warning

        /** Upstream `UPLOAD_WARNING_KEYS` (`useFileHandling.ts`). */
        private val UPLOAD_WARNINGS = mapOf(
            "com_ui_files_extraction_empty" to UPLOAD_EXTRACTION_EMPTY,
            "com_ui_files_extraction_failed" to UPLOAD_EXTRACTION_FAILED,
            "com_ui_files_extraction_parser_limit" to UPLOAD_EXTRACTION_PARSER_LIMIT,
            "com_ui_files_extraction_policy" to UPLOAD_EXTRACTION_POLICY,
            "com_ui_files_extraction_storage_limit" to UPLOAD_EXTRACTION_STORAGE_LIMIT,
        )
    }
}

/** Diag tag for the error channel's notices on their way to the snackbar. */
const val NOTICE_TAG = "ChatNotice"

/** A notice or stream-error marker's name for a Diag line; any other text is not logged. */
fun noticeLabel(raw: String?): String = when {
    raw == null -> "none"
    raw.startsWith(ChatNotice.MARKER_PREFIX) ->
        raw.removePrefix(ChatNotice.MARKER_PREFIX).substringBefore(ChatNotice.ARG_SEPARATOR)
    raw.startsWith(StreamErrorType.MARKER_PREFIX) ->
        raw.removePrefix(StreamErrorType.MARKER_PREFIX).substringBefore(StreamErrorType.ARG_SEPARATOR)
    else -> "text"
}
