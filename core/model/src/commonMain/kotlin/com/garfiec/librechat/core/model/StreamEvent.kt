package com.garfiec.librechat.core.model

import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.model.queuedturn.PromotedSteer
import com.garfiec.librechat.core.model.usage.ContextUsage
import com.garfiec.librechat.core.model.usage.TokenUsage
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

sealed interface StreamEvent {
    data class ContentDelta(
        val chunk: String,
        val messageId: String? = null,
        val agentId: String? = null,
        val groupId: Int? = null,
    ) : StreamEvent

    data class ToolCallStart(
        val toolCallId: String,
        val toolName: String,
        val input: String,
        val agentId: String? = null,
        val groupId: Int? = null,
        /** The call's `on_tool_preparation` arrived before this run step announced it. */
        val preparing: Boolean = false,
    ) : StreamEvent

    data class ToolCallComplete(
        val toolCallId: String,
        val output: String,
        /**
         * The call's arguments as the completion reports them (`result.tool_call.args`). The
         * announcing run step carries empty args, so this is the first place they are whole; the
         * web client replaces the whole tool call with this one. Null when the completion omitted
         * them, which keeps whatever [ToolCallStart.input] held.
         */
        val input: String? = null,
        /**
         * The server rejected the call's arguments against the tool's schema
         * (`result.tool_call.inputValidationError`), so the tool never ran and [output] is the
         * validation error text, not a result.
         */
        val inputValidationError: Boolean = false,
        /**
         * Server-stamped provenance (`result.tool_call.executor`): `attached_workspace` for a
         * `bash_tool` that ran on the user's attached machine, whose [output] ends in the exit
         * trailer. Null for every other call.
         */
        val executor: String? = null,
        /** The skill edit was only suggested (`result.tool_call.skillLearning`), so the file did not change. */
        val suggestedChange: Boolean = false,
        val attachments: List<Attachment>? = null,
        val agentId: String? = null,
        val groupId: Int? = null,
    ) : StreamEvent

    /**
     * A run step reached a terminal state (`on_run_step_closed`, v0.8.8-rc2).
     *
     * **Not a replacement for [ToolCallComplete]** — upstream keeps its own progress heuristic for
     * parts saved before the event existed and for endpoints that never emit it. What it adds is
     * the only signal that separates a STOPPED step from one still in flight: steps swept at
     * end-of-run because the caller aborted close with `cancelled`, and without that an aborted
     * run leaves its tool cards spinning forever.
     *
     * [durationMs] is present only when the event carried both timestamps and they agree in order,
     * so its absence means "not derivable", never "instant".
     */
    data class ToolCallClosed(
        val toolCallId: String,
        val status: RunStepStatus,
        val durationMs: Long? = null,
        val agentId: String? = null,
        val groupId: Int? = null,
    ) : StreamEvent

    /**
     * A code-session tool call is waiting on its sandbox to start (`on_sandbox_starting`). Sent
     * once per such call, between its run step and its completion; carries no state of its own.
     */
    data class SandboxStarting(
        val toolCallId: String,
        val runId: String? = null,
    ) : StreamEvent

    /**
     * One tool call a programmatic tool-calling program made from inside the sandbox
     * (`on_ptc_tool_call`, v0.8.9-rc1): sent once as `running` and again as `success` or `error`
     * with the same [callId]. Those inner calls open no run step and are never saved on the
     * message, so this live trace is all a client ever learns of them. [toolCallId] is the code
     * card's own call; like [SandboxStarting] it carries no agent.
     */
    data class PtcToolCall(
        val toolCallId: String,
        val callId: String,
        /** Inner tool id, e.g. `search_code_mcp_github`. */
        val name: String,
        /** `running`, `success` or `error`; a String so an unknown value still decodes. */
        val status: String,
        /** `key=value` preview of the call's input; start event only. */
        val args: String? = null,
        /** Truncated failure message; `error` only. */
        val error: String? = null,
        val durationMs: Long? = null,
    ) : StreamEvent {
        companion object {
            const val STATUS_RUNNING = "running"
            const val STATUS_SUCCESS = "success"
            const val STATUS_ERROR = "error"
        }
    }

    /**
     * The run is waiting on the user to sign in to an MCP server or an agent action's OAuth provider:
     * an `on_run_step_delta` whose delta carries `auth` (the provider's authorization URL) and
     * `expires_at`. Sent at turn start, or on the first tool call of a server configured with
     * `oauthPrompt: on_use`. The run resumes by itself once the callback lands; the step then
     * completes like any tool call.
     *
     * [expiresAt] is the server's epoch milliseconds, carried for display only: compared against
     * the device clock, skew would expire a two-minute prompt early. The server is the judge.
     */
    data class ToolCallAuthRequired(
        val toolCallId: String,
        val authUrl: String,
        val serverName: String?,
        val expiresAt: Long? = null,
        val agentId: String? = null,
        val groupId: Int? = null,
        /** The agent action the prompt signs in to, when it is an action's rather than an MCP server's. */
        val actionId: String? = null,
    ) : StreamEvent

    /**
     * Where a tool call is between its run step and its result (v0.8.9-rc1, upstream #16619):
     * `on_tool_preparation` (the model has started writing the call's arguments) or
     * `on_tool_calls_dispatched` ([dispatched]: the SDK handed the calls to execution). Lets a live
     * card say "Preparing …" while the arguments stream instead of "Running". Like
     * [SandboxStarting] it carries no agent, and the ids are unique across comparison panes.
     */
    data class ToolCallPreparation(
        val toolCallIds: List<String>,
        val dispatched: Boolean,
    ) : StreamEvent

    /**
     * A `subagent` call's arguments, whole, assembled from its `on_run_step_delta` chunks before
     * the call completes: their card reads the brief and agent from the arguments while the child
     * runs. A `create_artifact` call gets one with only its title, as far as that has streamed.
     */
    data class ToolCallArgs(
        val toolCallId: String,
        val input: String,
    ) : StreamEvent

    data class ThinkingDelta(
        val chunk: String,
        val agentId: String? = null,
        val groupId: Int? = null,
    ) : StreamEvent

    /**
     * A file (or a structured payload) a tool produced. [fileId] and [type] are null on a
     * code-output download fallback — the record the server sends when it could not store the
     * file, which has only [filename], [filepath] and [expiresAt] — so nothing may key on them
     * alone.
     */
    data class AttachmentCreated(
        val fileId: String?,
        val filename: String,
        val type: String?,
        val filepath: String? = null,
        val toolCallId: String? = null,
        val messageId: String? = null,
        val conversationId: String? = null,
        /** The agent whose tool call produced the file. */
        val agentId: String? = null,
        /** The run step whose tool call produced it (`ui_resources` and memory attachments carry it
         *  from v0.8.9-rc1). With [agentId] it tells apart calls that share a provider tool-call id. */
        val stepId: String? = null,
        /** Epoch millis; only a download fallback sets it (see [Attachment.expiresAt]). */
        val expiresAt: Long? = null,
        val bytes: Long? = null,
        /** Set when a stateful code session created or updated this path. */
        val workspaceChange: WorkspaceChange? = null,
        val width: Int? = null,
        val height: Int? = null,
        /** Deferred office-doc preview lifecycle (v0.8.6): `pending`/`ready`/`failed`.
         *  The same attachment is emitted twice (pending → ready/failed); the chat
         *  layer upserts by [fileId]. Null for ordinary attachments. */
        val status: String? = null,
        val text: String? = null,
        val textFormat: String? = null,
        val previewError: String? = null,
        /** Web-search sources when this is a `web_search` attachment (no file). */
        val webSearch: WebSearchData? = null,
        /** Retrieval citations when this is a `file_search` attachment (no file). */
        val fileSearch: FileSearchData? = null,
        /** The memory write when this is a `memory` attachment (no file). */
        val memory: MemoryArtifactData? = null,
        /** MCP UI resources when this is a `ui_resources` attachment (no file). */
        val uiResources: UiResources? = null,
    ) : StreamEvent

    data class Final(
        val message: Message? = null,
        val conversation: Conversation? = null,
        val requestMessage: Message? = null,
        val responseMessage: Message? = null,
        val parseErrors: List<String> = emptyList(),
        /**
         * The turn ended because it was aborted (user Stop), not because the model finished.
         * The server emits this frame over the SSE stream on abort — the abort POST itself only
         * acks — so it also covers a stop issued from another client on the same conversation.
         *
         * An aborted frame is deliberately poorer than a completed one: it carries `content`
         * parts but no `text`, a stub `conversation`, and a hardcoded `New Chat` title. Callers
         * that persist or apply those fields must special-case it.
         */
        val aborted: Boolean = false,
        /**
         * Aborted before the `created` milestone, so the server saved nothing at all —
         * [responseMessage] and [conversation] are both null. The turn never existed
         * server-side; there is nothing to reconcile against on a later load.
         */
        val earlyAbort: Boolean = false,
        /**
         * Steers the run accepted but never injected, handed back exactly once so the client can
         * re-home them as follow-ups instead of dropping the user's words. The server clears its
         * own copy when it writes this, so a frame that carries them and is ignored loses them.
         */
        val pendingSteers: List<PendingSteer> = emptyList(),
        /**
         * Unapplied steers the server already made durable queued turns (v0.8.9). They are
         * not in [pendingSteers] and must never be re-homed locally: the server runs them.
         */
        val promotedSteers: List<PromotedSteer> = emptyList(),
        /** The frame settles a failed turn (`final` and `error` both true). */
        val settledError: Boolean = false,
    ) : StreamEvent {
        val hasParseErrors: Boolean get() = parseErrors.isNotEmpty()

        /**
         * A settled error the server never saved: it stamps [Conversation.lastResponseAt] only after
         * saving the error turn (upstream `isUnsavedSettledError`), so nothing here is on the server.
         */
        val isUnsavedError: Boolean get() = settledError && conversation?.lastResponseAt == null
    }

    data class Sync(
        val aggregatedContent: List<MessageContentPart>,
        /**
         * The id the run's reply will be saved under (`resumeState.responseMessageId`). A client that
         * drops its stream makes the server save the reply so far under it, `unfinished`, so the
         * client that resumes may read that partial back from the messages route while the run goes on.
         */
        val responseMessageId: String? = null,
    ) : StreamEvent

    /**
     * The run stopped and is waiting on the user: a tool batch needs approval, or the agent
     * asked a clarifying question. Carried live by the `on_pending_action` SSE event and, for a
     * client that reconnects into an already-paused run, by `resumeState.pendingAction` on the
     * sync frame.
     *
     * A paused run is still *active* server-side — no `final` frame is coming until the user
     * decides — so the stream stays open and the chat surface must render resolve controls
     * rather than a live cursor. Resolving posts to `/api/agents/chat/resume`; the continuation
     * arrives on this same stream.
     */
    data class PendingActionRequested(
        val pendingAction: PendingAction,
    ) : StreamEvent

    /**
     * A call of the run saved a version of a library artifact and waits up to `displayWaitMs` to
     * learn how it displays (0.9.0-rc1 `on_artifact_version`). A client that does not show that
     * version answers at once with a decline naming [ask]. [inspect]: the version is not new.
     */
    data class ArtifactVersion(
        val artifactId: String,
        val version: Int,
        val kind: String,
        val title: String,
        val ask: String,
        val toolCallId: String? = null,
        val messageId: String? = null,
        val inspect: Boolean = false,
    ) : StreamEvent

    /**
     * A queued steer reached a tool-batch boundary and went into the run (v0.8.8
     * `on_steer_applied`). The steer is now a `steer` content part of the reply being produced,
     * so the client's own pending chip for [steerId] has served its purpose and should go.
     *
     * Ordering is not guaranteed against the steer's own HTTP 202: this event can arrive first,
     * naming a [steerId] the client has not yet learned. A consumer must therefore record the id
     * as applied rather than only removing a chip that may not exist yet.
     */
    data class SteerApplied(
        val steerId: String,
        /** Absolute index of the injected part within the reply's content. */
        val index: Int? = null,
        /** The steer's text as injected, for a client that never saw its own 202. */
        val text: String? = null,
        /** This client's own id, when the server echoed it back. */
        val clientSteerId: String? = null,
        /**
         * Quotes carried by the INJECTED part (v0.8.8-rc2).
         *
         * Empty is load-bearing: it proves a pre-quotes server injected the words bare, leaving
         * the local record as the only copy of the user's excerpts. That is the moment they are
         * actually lost, and the moment they are re-staged.
         */
        val quotes: List<String> = emptyList(),
        val responseMessageId: String? = null,
        val conversationId: String? = null,
    ) : StreamEvent

    /**
     * The server's still-queued steers, replayed on the resume `sync` frame
     * (`resumeState.pendingSteers`) so a client that reconnected mid-run — or opened the
     * conversation on another device — sees the same pending chips as the one that sent them.
     *
     * This is a full snapshot of what is still queued, not a delta: steers injected while the
     * client was away are absent because they are already part of the reply's content.
     */
    data class PendingSteersSynced(
        val pendingSteers: List<PendingSteer>,
    ) : StreamEvent

    data class Error(
        val message: String,
        /** See [StreamErrorCodes]. Null for an ordinary, untyped stream error. */
        val code: String? = null,
        val isNetworkError: Boolean = false,
        /**
         * The read stamps of the failed reply the server saved (0.9.0-rc1): `conversationId`,
         * `lastResponseAt`, `lastResponseMessageId`. Null on other errors and older servers.
         */
        val conversation: Conversation? = null,
    ) : StreamEvent

    data class Retrying(
        val attempt: Int,
        val maxAttempts: Int,
    ) : StreamEvent

    data class Step(
        val stepType: String,
        val stepData: String,
    ) : StreamEvent

    data class Created(
        val conversationId: String,
        val messageId: String,
        val parentMessageId: String,
        /**
         * The generation epoch from the start POST's envelope (v0.8.8-rc1), echoed back on
         * `POST /chat/resume` to fence a stale resume. Null from the SSE `created` frame and on
         * older servers — the resume is then sent unfenced, which stays legal.
         */
        val generationCreatedAt: Long? = null,
        /**
         * The user turn's redaction revision (v0.8.9-rc1): the server hid private details from
         * the model. The live turn shows it as its own message already shows the original text.
         */
        val privacyRevision: String? = null,
        /**
         * The skills the server resolved for the user turn (v0.8.9), always-applied ones
         * included. Null when the frame names none: older servers echo only the request's lists.
         */
        val manualSkills: List<String>? = null,
        val alwaysAppliedSkills: List<String>? = null,
        /** How the turn relates to what the conversation holds (0.9.0-rc1); null on older servers. */
        val turn: CreatedTurn? = null,
    ) : StreamEvent

    /**
     * Mid-stream conversation title, emitted by the server (v0.8.7) as an
     * `{event:'title', data:{conversationId, title}}` SSE frame when the interface
     * `titleTiming` is `"immediate"`. Lets the title reveal eagerly during the
     * stream; the post-stream title refetch remains the fallback for servers that
     * don't emit it.
     */
    data class TitleUpdate(
        val conversationId: String,
        val title: String,
    ) : StreamEvent

    /**
     * Provider-reported usage for a completed model call (v0.8.7 `on_token_usage`).
     * Powers the cost portion of the context gauge.
     */
    data class TokenUsageUpdate(
        val usage: TokenUsage,
    ) : StreamEvent

    /**
     * Context-window usage snapshot dispatched before each model call (v0.8.7
     * `on_context_usage`). Powers the context gauge (tokens used vs. window).
     */
    data class ContextUsageUpdate(
        val usage: ContextUsage,
    ) : StreamEvent

    /**
     * The run's usage so far, carried on a resume `sync` frame (`resumeState.collectedUsage`): a
     * client attaching mid-run missed the live `on_token_usage` events these stand for. Folded
     * like them, deduplicated by run and sequence, so an event seen live is not counted twice.
     */
    data class UsageBackfill(
        val usages: List<TokenUsage>,
    ) : StreamEvent

    /**
     * Emitted when the server compacts earlier turns of a long agent chat into
     * a summary. The final summarized text is carried here; the chat UI surfaces
     * it as a "Summarized earlier messages" affordance rather than a normal
     * assistant message.
     *
     * Derived from the `Agents.SummarizeCompleteEvent` LangGraph event introduced
     * with context compaction in v0.8.5.
     */
    data class ContextSummary(
        val summary: String,
        val agentId: String? = null,
        val groupId: Int? = null,
    ) : StreamEvent

    /**
     * Summary text a compaction streams as it is written (`on_summarize_delta`). [reset] replaces
     * what streamed so far instead of extending it: the attempt that wrote it was abandoned (a
     * retry, a fallback provider), and a reset with no text empties the summary.
     */
    data class SummaryDelta(
        val text: String,
        val reset: Boolean = false,
    ) : StreamEvent

    /**
     * A live progress envelope forwarded by the server's `on_subagent_update`
     * SSE event (v0.8.6 subagents). Each envelope reports one [phase] of a child
     * agent's run, correlated to the parent's `subagent` tool_call via
     * [parentToolCallId] (or [subagentRunId] when the parent id hasn't surfaced
     * yet — mirrors the web client's claim-by-run-id then oldest-unclaimed logic).
     *
     * Content-bearing phases (`message_delta`, `reasoning_delta`, `run_step`,
     * `run_step_completed`) carry their payload pre-mapped in [inner] as the
     * equivalent flat [StreamEvent] (e.g. [ContentDelta], [ThinkingDelta],
     * [ToolCallStart], [ToolCallComplete]) — the inner `data` of a subagent
     * phase is structurally identical to the matching top-level LangGraph event,
     * so the chat reducer folds it with the same logic. Lifecycle phases
     * (`start`, `stop`, `error`) carry [inner] = null and only advance the ticker.
     *
     * The persisted counterpart (after the run finishes) is
     * `AgentToolCall.subagentContent`, attached to the parent tool_call so a
     * reload still shows the trace.
     */
    data class SubagentUpdate(
        val phase: String,
        val parentToolCallId: String? = null,
        val subagentRunId: String? = null,
        val subagentType: String? = null,
        val subagentAgentId: String? = null,
        val label: String? = null,
        /** The phase's content pre-mapped to a flat event, or null for lifecycle phases. */
        val inner: StreamEvent? = null,
        /**
         * Updates the host folded away before this one while the live stream was unavailable
         * (`activityDroppedCount`, v0.8.9-rc1). The trace is short by that many; the persisted
         * transcript is not.
         */
        val activityDroppedCount: Int? = null,
    ) : StreamEvent
}

/**
 * Codes this client assigns to a [StreamEvent.Error] for terminal conditions the wire cannot type.
 *
 * These are not server codes. The generation routes carry typed codes on their HTTP responses but
 * not on their SSE error frames, so a condition that must be told apart from a genuine failure is
 * recognized at the mapper and named here.
 */
object StreamErrorCodes {
    /**
     * The turn ended in a server-side reconciliation rather than a failure: the generation was
     * replaced or had already terminalized, the durable assistant reply exists, and a refetch
     * loads it. Recognized in `SseEventMapper` — see `GENERATION_RECONCILE_MESSAGE` there for why
     * the message text is the only signal available to a protocol-v1 client.
     */
    const val GENERATION_RECONCILE = "generation_reconcile"

    /**
     * Client-side, never on the wire: `SseClient` ran out of retries on connections that kept
     * dropping (I/O errors, or bodies that closed without the run's end). That says nothing about
     * the run itself — with no keepalive (before v0.8.9-rc1, or switched off), a live run behind an idle-timing proxy looks
     * exactly like this while the device is online — so the consumer asks `/chat/status` rather
     * than reporting a network failure: resume if active, refetch if not. Mirrors upstream's
     * retry-ceiling adjudication (`useResumableSSE.ts`, "Max reconnect attempts reached").
     */
    const val RETRY_EXHAUSTED = "retry_exhausted"

    /**
     * Client-side, like [RETRY_EXHAUSTED]: the retries ran out on an HTTP status the loop has no
     * special meaning for (a proxy's 502 on every resume). Adjudicated the same way — the run may
     * well be live behind a flapping proxy — except that when the status read fails too, what the
     * user is shown is this status error, not a network one: something did answer.
     */
    const val STATUS_RETRY_EXHAUSTED = "status_retry_exhausted"
}

/**
 * The `created` frame's `turn` (0.9.0-rc1): what a client that did not start the turn needs to
 * place its reply. A plain new turn carries only [responseMessageId].
 */
@Serializable
data class CreatedTurn(
    val responseMessageId: String? = null,
    /** A new answer to an already-answered message, drawn beside the earlier one. */
    val isRegenerate: Boolean? = null,
    /** No user turn was made: the frame's message is the leaf a compaction summarizes up to. */
    val compact: Boolean? = null,
    /** The saved reply a continued or edited turn starts from. */
    val sourceMessageId: String? = null,
    /** The reply named by [sourceMessageId] is carried on from where it stopped, under its own id. */
    val isContinued: Boolean? = null,
    /** Set when the reply named by [sourceMessageId] is rerun after an edit to one of its parts. */
    val editedContent: JsonElement? = null,
) {
    /** The saved reply the live one replaces on screen while it streams. */
    val liveReplyId: String?
        get() = if (isContinued == true || editedContent != null) sourceMessageId ?: responseMessageId else responseMessageId
}
