package com.garfiec.librechat.feature.chat.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.PendingAction
import com.garfiec.librechat.core.model.RunStepStatus
import com.garfiec.librechat.core.model.content.displayedToolCall
import com.garfiec.librechat.core.model.response.FilePreviewResponse
import com.garfiec.librechat.core.model.usage.ContextUsage
import com.garfiec.librechat.core.model.usage.ContextUsageTotals
import com.garfiec.librechat.core.model.usage.UsageAmount
import com.garfiec.librechat.feature.chat.util.AskAnswerDraft
import com.garfiec.librechat.feature.chat.util.AttachedRun
import com.garfiec.librechat.feature.chat.util.MessageNode
import com.garfiec.librechat.feature.chat.util.PendingUsage
import com.garfiec.librechat.feature.chat.util.PtcTrace
import com.garfiec.librechat.feature.chat.util.ToolDecisionDraft

enum class ChatScreenState { LANDING, LOADING, ACTIVE }

/**
 * The message tree + live streaming surface: persisted messages, the active display path,
 * branch selection, and everything the SSE stream mutates (streaming text, tool calls,
 * attachments, retry/refresh flags, context/token usage). All five audited atomic transactions
 * (completion flash, begin-stream, reset, applyComposer, branch switch) live within this one
 * slice so they stay single StateFlow emissions. Written by [ChatViewModel],
 * ConversationLoadDelegate (every Room emission), SendDispatchDelegate (the optimistic insert
 * that starts a turn), StreamingManagerDelegate, MessageTreeDelegate, MessageEditingDelegate,
 * ComparisonModeDelegate and AttachmentPreviewDelegate.
 */
@Immutable
data class MessagesState(
    val screenState: ChatScreenState = ChatScreenState.LANDING,
    val messages: List<Message> = emptyList(),
    val displayMessages: List<MessageNode> = emptyList(),
    /**
     * A user message the server has not saved yet, kept on screen until it persists its own copy:
     * the optimistic one handed off from the NewChat landing VM ([NewChatSelectionHandoff]), or the
     * request of an attached run this screen never sent (`attachedTo`). `loadConversation` drops it
     * once the server's copy arrives, matched by id or by content ([isServerCopyOf] — rc3+ re-mints
     * the id). Null in every other case.
     */
    val pendingResumeUserMessage: Message? = null,
    val activeBranches: Map<String, Int> = emptyMap(),
    /**
     * Pins a finalized turn made stale (its new sibling's parent keys), dropped from [activeBranches]
     * by the Room reconcile once its read holds [PendingUnpin.messageId]. Dropping them at Final
     * instead would rebuild the path from the pre-turn Room rows and hide the finished reply.
     */
    val unpinWhenCached: PendingUnpin? = null,
    /**
     * The response message that just took over from the streaming bubble, or null.
     *
     * Written in the same atomic update as the swap, so by the time the finalized message is
     * composable this already says which one it is — a UI-side derivation cannot do that, because
     * an effect body runs after the composition that registered it and the groups have already
     * chosen their initial state by then.
     *
     * Only a finalize writes it, which is what makes it a TRANSITION rather than the state "not
     * streaming" — simply opening a conversation must not mark its last message as freshly
     * settled. It is deliberately NOT cleared at the next turn boundary: a drain of a non-empty
     * queue runs `beginStreaming` inline in the same Main dispatch as the finalize (nothing on
     * that path suspends — `awaitReplySettled`'s predicate is already true), so a clear there
     * lands before Compose ever sees the flag set. Letting it persist is safe because the value
     * is a message id: it can only ever re-match the one message it named, and the next finalize
     * overwrites it.
     *
     * The one consumer is [ActivityGroup]'s auto-collapse suppression.
     */
    val justSettledMessageId: String? = null,
    /**
     * The reply a resumed stream is writing (the sync frame's `responseMessageId`), or null. The
     * server's saved `unfinished` copy of it (see `StreamEvent.Sync.responseMessageId`) is left out
     * of [displayMessages] while the stream is live (`withoutLivePartial`): the streaming bubble
     * already shows that text. Set by the sync frame, cleared when the next stream session starts.
     */
    val resumedReplyId: String? = null,
    /**
     * A start refusal the server saved no turn for, as an error marker drawn at the thread's end
     * (with its action) instead of a snackbar. Cleared when the next stream session starts.
     */
    val startRefusal: String? = null,
    val isStreaming: Boolean = false,
    /**
     * The run this screen attached to rather than started, while it streams. The server saves that
     * run's reply as an `unfinished` partial whenever its last subscriber leaves, so a reopened chat
     * reads the partial into the tree beside the live bubble. While [isStreaming], every rebuild cuts
     * the path at the message the run answers (`AttachedRun.anchorIn`), so the reply shows once.
     * Cleared when this screen starts a turn of its own.
     */
    val attachedRun: AttachedRun? = null,
    /**
     * A manual compaction this client submitted is still running (v0.8.8-rc3). Distinct from
     * [isStreaming], which a compaction also sets: the compact action needs to label ITSELF as
     * running, and a compaction produces no message deltas, so nothing else distinguishes it from
     * an ordinary turn. Retired by whichever teardown ends the run.
     */
    val isCompacting: Boolean = false,
    /** A compaction was queued into the live reply (0.9.0-rc1); retired with [isCompacting]. */
    val compactionQueued: Boolean = false,
    val streamingContent: String = "",
    /**
     * The live reply's reasoning, apart from [streamingContent] so the streaming bubble renders it
     * in a collapsed Thinking block rather than as body text. Cleared with it everywhere, including
     * in the atomic finalize, where the persisted message's THINK part takes over.
     */
    val streamingThinking: String = "",
    /**
     * The compaction summary the live run is writing (`on_summarize_delta`, then its completion),
     * shown in the streaming bubble until the saved message's SUMMARY part takes over. Cleared with
     * [activeToolCalls].
     */
    val streamingSummary: String = "",
    /**
     * Ordered live reply parts (text blocks, tool calls, applied steers) as they arrived or were
     * reported by a resume `sync`. Drives live rendering so an answer never floats above earlier
     * tool calls and applied steers stay visible until `Final` swaps in the persisted message.
     */
    val streamingSegments: List<LiveReplySegment> = emptyList(),
    val activeToolCalls: List<ActiveToolCall> = emptyList(),
    /**
     * Code-execution calls whose sandbox is still cold-booting (`on_sandbox_starting`), keyed by
     * tool_call id: the server emits one per code call in a step. Their card reads "Starting
     * sandbox environment" instead of "Analyzing" until the call completes or closes. Keyed
     * separately from [activeToolCalls] because the comparison panes keep their own copies of that
     * list, and ids are unique across both. Cleared with it everywhere.
     */
    val sandboxStartingToolCallIds: Set<String> = emptySet(),
    /**
     * Live traces of the tool calls programmatic tool-calling programs make from inside the
     * sandbox (`on_ptc_tool_call`), keyed by the code card's tool_call id. Never saved on the
     * message, so unlike [activeToolCalls] they outlive the stream: the saved card reads them too,
     * until the next turn starts (which is also what keeps a provider's reused `call_0` from
     * showing an earlier program's rows under a later card).
     */
    val ptcTraces: Map<String, PtcTrace> = emptyMap(),
    /** Attachments received during SSE streaming (e.g., tool-generated images). Cleared when
     *  streaming ends. */
    val streamingAttachments: List<Attachment> = emptyList(),
    /**
     * Deferred-preview results (`ready` / `failed`) learned after a file's attachment was recorded,
     * keyed by message and `file_id` (`previewKey`): from a poll of the preview endpoint, or from an
     * SSE update that the Final's snapshot predates. Rendering applies them over `pending` records
     * only (`withPreview`), for the streamed list and persisted messages alike. In memory only — never written to a message or to
     * Room, so it is safe to change mid-stream. Survives the finalize and the next turn; cleared
     * when the conversation changes. Written by AttachmentPreviewDelegate.
     */
    val previewOverrides: Map<String, FilePreviewResponse> = emptyMap(),
    /** SSE reconnection retry state (null when not retrying). */
    val retryInfo: RetryInfo? = null,
    /**
     * A messages fetch is in flight — a pull-to-refresh, or the background revalidate behind a
     * cache-first open. Drives `MessageList`'s pull-to-refresh indicator, which animates off this
     * boolean alone and needs no gesture. `refreshMessages` early-returns while it is set, so the
     * two paths cannot race each other's clear.
     */
    val isRefreshingMessages: Boolean = false,
    /**
     * The message fetch failed *and* the cache had nothing to fall back to. Drives the retryable
     * empty state; the `error` banner is transient and cannot carry this on its own. Cleared by
     * any load that succeeds (including an offline cache hit).
     */
    val messagesLoadFailed: Boolean = false,
    /**
     * The gauge's context-window reading: live from the stream, or, outside one, resolved by
     * `ContextProjectionDelegate` from the displayed branch.
     */
    val contextUsage: ContextUsage? = null,
    /** Where [contextUsage] came from; written together with it, null when it is null. */
    val contextUsageSource: ContextUsageSource? = null,
    /** Usage folded from the run's live `on_token_usage` events, until its reply carries its own. */
    val pendingUsage: PendingUsage = PendingUsage.EMPTY,
    /** Subagent usage committed this session (shown as "all branches"). */
    val sessionSubagentUsage: UsageAmount = UsageAmount.EMPTY,
    /** The breakdown's branch-wide figures, derived by `ContextProjectionDelegate`. */
    val contextUsageTotals: ContextUsageTotals = ContextUsageTotals(),
    /**
     * The author's original text of redacted user turns, by message id (v0.8.9-rc1), read by
     * `OwnerTextDelegate`. Memory only, for display only: never written to Room, the search
     * index, drafts, exports or share links, and never used by copy, edit, retry or read aloud.
     */
    val ownerTexts: Map<String, OwnerTextState> = emptyMap(),
    /**
     * The live human-review pause blocking this run, or null when nothing is awaiting the user
     * (v0.8.8 HITL). Set from `on_pending_action`, from `resumeState.pendingAction` on a
     * reconnect, and from `/chat/status` on a cold open; cleared when the user's decision is
     * accepted and at every stream end.
     *
     * [isStreaming] stays TRUE alongside it — the run has not finished, the SSE stream is still
     * open, and no `final` frame is coming until the pause resolves. Rendering keys off this
     * field, not off `isStreaming`, to tell "waiting on the model" from "waiting on you".
     */
    val pendingAction: PendingAction? = null,
    /**
     * Whether this chat knows if the server has a run going for it. False from opening a
     * conversation until `/chat/status` answers, since [pendingAction] and [isStreaming] only arrive
     * with that answer: a reply paused for approval is saved `unfinished`, and would otherwise read
     * as cut short meanwhile. Stays false when the check fails (offline). New chats start settled.
     */
    val runStatusSettled: Boolean = true,
    /** A decision for [pendingAction] is in flight; the resolve controls are disabled meanwhile. */
    val isResolvingPendingAction: Boolean = false,
    /**
     * A resume for [pendingAction] has failed and the pause is still up. Gates the ask panel's
     * Stop: Skip goes through the same resume, so a pause the client cannot resolve (a fingerprint
     * 403) leaves Stop as the only way out while the composer is hidden. Cleared when the pause
     * resolves, dies, or is replaced by a different one.
     */
    val pendingActionResumeFailed: Boolean = false,
    /**
     * Per-question answer drafts for an `ask_user_question` [pendingAction], keyed by the batch
     * item's id (the action id for a single question).
     *
     * Hoisted out of the panel because the panel is not the only input: a composer send during
     * the pause fills the active tab's question, and the panel has to *show* that — both so the
     * user can see what was recorded and so its Send enables once the rest are in. Cleared when
     * the pause changes or dies, and set aside across a reconnect into the same pause; see
     * `PendingActionDelegate`.
     */
    val askAnswerDrafts: Map<String, AskAnswerDraft> = emptyMap(),
    /**
     * The question tab the docked ask panel is showing, or null for the first one. Hoisted with
     * [askAnswerDrafts] because the composer's send answers the tab the user is looking at.
     */
    val askActiveQuestionId: String? = null,
    /** The docked ask panel is minimized to its header so the reply above can be read. */
    val askPanelCollapsed: Boolean = false,
    /**
     * Per-call decision drafts for a `tool_approval` [pendingAction], keyed by `tool_call_id`.
     * Hoisted for the same reasons as [askAnswerDrafts]: the docked panel swaps layouts on a fold
     * or rotation, and a reconnect into the same pause must not cost the user their decisions.
     */
    val toolDecisionDrafts: Map<String, ToolDecisionDraft> = emptyMap(),
    /** The paused call the docked tool-approval panel is showing, or null for the first one. */
    val toolActiveCallId: String? = null,
    /** The docked tool-approval panel is minimized to its header. */
    val toolPanelCollapsed: Boolean = false,
    /**
     * Messages deleted on screen whose thread hasn't been read back from the server yet
     * (v0.9.0-rc1), oldest first: each row is off [messages] and every path built from them. Only
     * the newest can still be undone; the rest are committing.
     */
    val pendingDeletions: List<PendingMessageDeletion> = emptyList(),
)

/**
 * A message the user deleted. Until the server's thread is read back, [removed] is left out of the
 * messages and its children ([promoted]) hang from its parent, as the server re-parents them.
 * [index] is its place in the messages, where an Undo puts it back.
 */
@Immutable
data class PendingMessageDeletion(
    val id: Long,
    val conversationId: String,
    val removed: Message,
    val index: Int,
    val promoted: Set<String>,
    /** The DELETE is out; Undo no longer applies. */
    val committing: Boolean = false,
)

@Immutable
data class PendingUnpin(
    val messageId: String,
    val keys: Set<String>,
)

@Immutable
data class RetryInfo(
    val attempt: Int,
    val maxAttempts: Int,
)

@Immutable
data class ActiveToolCall(
    val id: String,
    val name: String,
    val isComplete: Boolean = false,
    val output: String? = null,
    /** Raw tool-call arguments JSON from [StreamEvent.ToolCallStart]. Holds the
     *  image prompt/quality for image-gen tools so a placeholder can render mid-stream. */
    val input: String? = null,
    /**
     * The run's own terminal verdict from `on_run_step_closed` (v0.8.8-rc2), or null on a server
     * or endpoint that does not emit it — where [isComplete] alone decides, as it always did.
     * A closed step is never running, whatever else the stream did or did not send.
     */
    val closedStatus: RunStepStatus? = null,
    /**
     * How long the step ran, from the same `on_run_step_closed` (closed_at − created_at; the
     * completion carries no timing). Null when the close never came or its stamps disagreed —
     * "not known", never "instant".
     */
    val durationMs: Long? = null,
    /** The server rejected the call's arguments against the tool's schema, so it never ran. */
    val inputValidationError: Boolean = false,
    /** The reviewer rejected the call, so it never ran: the card reads "Rejected", not stopped. */
    val rejectedByReviewer: Boolean = false,
    /** `attached_workspace` when the completion says the call ran on the user's machine. */
    val executor: String? = null,
    /** The completed call only suggested its skill edit: the card says so instead of "Edited". */
    val suggestedChange: Boolean = false,
    /**
     * The run is waiting on an MCP sign-in (`on_run_step_delta` with `delta.auth`): the provider's
     * authorization URL. The card offers Sign in while the call is not complete.
     */
    val authUrl: String? = null,
    /** The MCP server [authUrl] signs in to; null when neither the URL nor the call names one. */
    val authServerName: String? = null,
    /** The agent action [authUrl] signs in to, when the prompt is an action's rather than an MCP server's. */
    val authActionId: String? = null,
    /** Server epoch ms the prompt expires at. Display only; never compared to the device clock. */
    val authExpiresAt: Long? = null,
    /**
     * Set when this is a `subagent` call surfacing a sign-in one of its child's calls is held on
     * (that call lives in the trace, not in the active list): the child call's id. Its completion
     * clears the prompt, since this parent call stays running for the rest of the subagent's run.
     */
    val authToolCallId: String? = null,
    /** The model has started writing this call's arguments (`on_tool_preparation`, v0.8.9-rc1). */
    val preparationStarted: Boolean = false,
    /** The SDK handed the call to execution (`on_tool_calls_dispatched`). */
    val dispatched: Boolean = false,
) {
    /**
     * Upstream `isToolCallPreparing`: arguments are still being written. Dispatch, a result or a
     * terminal status outranks a preparation marker, whichever order they arrived in.
     *
     * Upstream also counts incomplete arguments as preparing, for servers that emit no marker.
     * This client does not track argument deltas (the start carries the empty announcement and only
     * the completion has the whole call), so that rule would read every running call as preparing.
     */
    val isPreparing: Boolean
        get() = preparationStarted && !dispatched && !isComplete && closedStatus == null && output.isNullOrEmpty()
}

/** This call as its card shows it: a dispatcher (`call_tool`) call as the tool it ran ([displayedToolCall]). */
fun ActiveToolCall.displayed(): ActiveToolCall {
    val (shownName, shownInput) = displayedToolCall(name, input)
    return if (shownName == name) this else copy(name = shownName, input = shownInput)
}

/**
 * Whether a message's Delete is offered (web's `canDelete`): a saved chat on a server that
 * re-parents, no reply running, not read-only or an Assistants chat, and not a history the server
 * holds for an agent ([ConversationMetaState.messageDeletionLocked]).
 */
val ChatUiState.canDeleteMessages: Boolean
    get() = gates.messageDeletionSupported && conversation.conversationId != null && !isStreaming &&
        !isConversationReadOnly && quotesSupportedOnEndpoint && !conversation.messageDeletionLocked

/** The deletion the Undo snackbar offers back: the newest one not yet sent. */
val ChatUiState.pendingMessageDeletion: PendingMessageDeletion?
    get() = content.pendingDeletions.lastOrNull()?.takeUnless { it.committing }
