package com.garfiec.librechat.feature.chat.viewmodel.delegate

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.getOrNull
import com.garfiec.librechat.core.common.result.suspendRunCatching
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.data.repository.DraftRepository
import com.garfiec.librechat.core.data.repository.MessageRepository
import com.garfiec.librechat.core.logging.Diag
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.content.LegacyThinking
import com.garfiec.librechat.core.model.content.stripCitations
import com.garfiec.librechat.feature.chat.util.NEW_CHAT_DRAFT_KEY
import com.garfiec.librechat.feature.chat.util.resolvedResponseMessage
import com.garfiec.librechat.feature.chat.viewmodel.ChatNotice
import com.garfiec.librechat.feature.chat.viewmodel.NOTICE_TAG
import com.garfiec.librechat.feature.chat.viewmodel.NewChatSelectionHandoff
import com.garfiec.librechat.feature.chat.viewmodel.SendCompletionHandle
import com.garfiec.librechat.feature.chat.viewmodel.hasNotice
import com.garfiec.librechat.feature.chat.viewmodel.isRealTitle
import com.garfiec.librechat.feature.chat.viewmodel.latestNotice
import com.garfiec.librechat.feature.chat.viewmodel.noticeLabel
import com.garfiec.librechat.feature.chat.viewmodel.shouldRequestTitleGeneration
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns what happens when a chat send reaches the server: the `created` and `final`
 * SSE milestones and everything they trigger that is NOT raw stream plumbing —
 * draft migration onto the new conversation id, the new-chat selection handoff +
 * deferred navigation, persisting the final conversation (with the temp-chat
 * data-at-rest guard), title generation, and conversation-model re-derivation.
 *
 * `ChatViewModel`'s stream handler invokes [onConversationCreated] / [onFinal] with the
 * streaming-derived inputs (the new id, the completed text); the streaming-internal
 * cleanup (buffer flush, connectivity reset) stays on the caller's side.
 */
class SendCompletionDelegate(
    private val handle: SendCompletionHandle,
    private val conversationRepository: ConversationRepository,
    private val messageRepository: MessageRepository,
    private val draftRepository: DraftRepository,
    private val modelDelegate: ModelSelectionDelegate,
    private val treeDelegate: MessageTreeDelegate,
    private val tts: PlatformTts,
    private val selectionHandoff: NewChatSelectionHandoff,
    /** Reloads the conversation from the server (VM-owned Room observer). */
    private val reloadConversation: (String) -> Unit,
    private val newChatDraftKey: String = NEW_CHAT_DRAFT_KEY,
    /** `SkillsToggleDelegate.carryToCreatedConversation`: the new chat's Skills toggle moves to its id. */
    private val carrySkillsToggle: (conversationId: String, isTemporary: Boolean) -> Unit = { _, _ -> },
    /** Whether the reply being written answers a message spoken hands-free; see [HandsFreeDelegate]. */
    private val awaitsSpokenReply: () -> Boolean = { false },
    /** A library artifact is over the chat, whose Stop for a read can't be reached there. */
    private val isUnderArtifact: () -> Boolean = { false },
    /** A turn's reply ended. Gets the id it will be read aloud under, null when it won't be, or is cut short. */
    private val onReplyEnd: (readingId: String?) -> Unit = {},
) {

    private var titleGenerationRequested = false

    /** Only a server that stamps `lastResponseAt` (0.8.9-rc1+) tells a saved error turn from an unsaved one. */
    private fun isUnsavedError(event: StreamEvent.Final): Boolean =
        event.isUnsavedError &&
            handle.state.gates.backendVersion?.let { BackendVersion.isCompatibleOrNewer(it, "0.8.9-rc1") } == true

    /**
     * Handles the `created` milestone: migrates the new-chat draft onto the real
     * conversation id, stages the sent selection for the about-to-be-created Chat(id) VM,
     * arms deferred navigation, and eagerly caches the conversation so it lands in the
     * list even if the stream later fails.
     */
    fun onConversationCreated(conversationId: String, isNewConversation: Boolean, originAccount: AccountId?) {
        // SECURITY: temp-chat data-at-rest guard. Temporary chats still navigate to a
        // Chat(id) so Back returns to the landing screen (they're a real, streaming conversation
        // for the session) — but they must never be written to Room. Two Room-write paths in this
        // landing VM are gated on this flag: the draft migration below (persists the composer draft
        // keyed to the real id) and the eager cache-warm at the end (GETs + upserts the
        // conversation — the write that would otherwise surface a temp chat in history). Temp-ness reaches the
        // new Chat(id) VM via the Chat route's isTemporary flag (durable across process death), so
        // that VM starts temp-aware and skips its own loadConversation / loadConversationModel
        // upserts — see ChatViewModel.init and Navigator.navigateToChat.
        val isTemporary = handle.state.isTemporaryChat
        // The frame comes again when the stream reconnects before this landing is reset; a second
        // hand-off would replace the first without what only the navigating one carries.
        if (isNewConversation && handle.state.pendingNavigationConversationId != conversationId) {
            if (!isTemporary) {
                // NonCancellable here and in the cache warm below: a project landing leaves the back
                // stack as soon as its chat opens, clearing this ViewModel while these still run.
                handle.scope.launch {
                    withContext(NonCancellable) {
                        val existingDraft = draftRepository.getDraft(newChatDraftKey)
                        if (existingDraft != null) {
                            draftRepository.saveDraft(conversationId, existingDraft)
                            draftRepository.deleteDraft(newChatDraftKey)
                        }
                    }
                }
            }
            // Stage the selection we actually sent so the about-to-be-created Chat(id) VM can
            // apply it directly instead of re-deriving it from a GET that races the server's
            // unawaited conversation save. Keyed by id, so a deferred nav (comparison-mode
            // branch) still picks it up. See NewChatSelectionHandoff.
            val sent = handle.state
            // Hand off the optimistic user message too, so the about-to-be-created Chat(id) VM
            // can keep it on screen during the resumed stream — the server doesn't persist the
            // request message until the reply completes. See NewChatSelectionHandoff.
            val optimisticUserMessage = sent.messages.lastOrNull { it.isCreatedByUser }
            // Navigating now resets this landing, so chips still staged here move with the chat.
            // A deferred nav (comparison) keeps the landing, and its chips stay on it.
            val navigatesNow = sent.pendingNavigationConversationId == null && !sent.comparisonState.isEnabled
            val staged = if (navigatesNow) sent.pendingManualSkills else emptyList()
            selectionHandoff.put(
                conversationId,
                sent.selection.choice,
                optimisticUserMessage,
                skillsToggle = sent.skillsToggle.takeIf { !sent.specGovernsSkills },
                stagedManualSkills = staged,
                skillsNotSentNotice = staged.isNotEmpty() && sent.hasNotice(ChatNotice.SKILLS_NOT_SENT.marker()),
                sentWithoutWorkspaceNotice = navigatesNow && sent.hasNotice(ChatNotice.CODE_WORKSPACE_SENT_WITHOUT.marker()),
                modelParameters = sent.modelParameters,
                specTools = sent.selection.specTools,
                awaitsSpokenReply = navigatesNow && awaitsSpokenReply(),
            )
            Diag.d(
                tag = NOTICE_TAG,
                attrs = mapOf("navigatesNow" to navigatesNow.toString(), "notice" to noticeLabel(sent.latestNotice)),
            ) { "handoff put for $conversationId" }
            carrySkillsToggle(conversationId, isTemporary)
            if (navigatesNow) {
                handle.update {
                    conversation = conversation.copy(pendingNavigationConversationId = conversationId)
                }
            }
        }
        // Eagerly fetch and cache the conversation the server just created, so it appears in the
        // conversation list even if the stream fails later — but never for temp chats (see guard).
        // Its record can still be ahead of the run here, so an unsaved chat is not an error.
        if (!isTemporary) {
            handle.scope.launch {
                withContext(NonCancellable) { conversationRepository.refreshConversationIfSaved(conversationId, originAccount) }
            }
        }
    }

    /**
     * Handles the `final` milestone (single-stream and comparison alike): re-derives the
     * conversation model if it never resolved, persists the final conversation (unless
     * temporary), drives the display (Room reload for normal chats, in-memory finalize for
     * temp chats), kicks off title generation, and auto-reads the response.
     *
     * @param completedResponseText the streamed answer text (no reasoning deltas), for auto-read.
     * @param shouldAutoRead false for edit/regenerate/continue (no auto-TTS).
     * @param aborted true when the stream ended because the turn was stopped. The frame is a
     *   deliberately poorer final (stub `conversation`, hardcoded `New Chat` title, no `text`),
     *   so the conversation save is skipped and the title is re-read from the server rather than
     *   generated — see the call sites below.
     */
    @Suppress("LongParameterList") // debt: wide parameter list
    fun onFinal(
        event: StreamEvent.Final,
        conversationId: String?,
        completedResponseText: String,
        shouldAutoRead: Boolean,
        isNewConversation: Boolean,
        isHandedOffNewChat: Boolean,
        isComparison: Boolean,
        originAccount: AccountId?,
        aborted: Boolean = false,
        /** This turn's optimistic user message, which the frame's request replaces. */
        optimisticUserMessageId: String? = null,
    ) {
        val finalConversation = event.conversation
        // Belt-and-braces: if no handoff seeded the selection and the initial GET 404'd
        // against the created-before-save race, the conversation model is still unresolved.
        // The Final event carries the authoritative conversation, so re-derive from it here
        // rather than leaving a fallback guess on screen.
        if (!modelDelegate.conversationModelResolved && finalConversation != null) {
            val applied = modelDelegate.applyConversationModel(finalConversation)
            Diag.i(
                tag = "ModelSel",
                attrs = mapOf("applied" to applied.toString()),
            ) { "handleFinal re-derived conversation model" }
        }
        // SECURITY: do not remove — temp-chat data-at-rest guard.
        // Temporary chats are kept out of normal history — the server excludes
        // them from the conversation list, so don't cache them to Room either (it would
        // leak a temp chat into the local list the server hides).
        val isTemporary = handle.state.isTemporaryChat || finalConversation?.isTemporary == true
        // An error turn the server never saved is shown, never stored: a cached row or title
        // request would name a conversation or turn the server doesn't have.
        val unsaved = isUnsavedError(event)
        // An aborted final carries only a stub conversation — `{ conversationId }` plus a
        // hardcoded "New Chat" title — not the real record. Caching it would overwrite the good
        // row (title included) with placeholder data, which the web client never notices because
        // it has no local store. Skip the save; the title refresh below re-reads the real one.
        if (finalConversation?.conversationId != null && !isTemporary && !aborted && !unsaved) {
            // A completed frame can still carry the placeholder title: its conversation is the row
            // as the reply's write returned it, which can predate the title's save. The web keeps
            // a real title it already holds over that (final.ts); so does this client, in memory and in Room.
            val knownTitle = handle.state.conversationTitle
                .takeIf { finalConversation.conversationId == handle.state.conversationId }
            val toSave = if (!isRealTitle(finalConversation.title) && isRealTitle(knownTitle)) {
                finalConversation.copy(title = knownTitle)
            } else {
                finalConversation
            }
            handle.scope.launch {
                conversationRepository.saveConversation(toSave, originAccount)
            }
        }
        if (conversationId != null) {
            if (isTemporary || unsaved) {
                // SECURITY: do not remove — temp-chat data-at-rest guard.
                // Temp chats are never written to Room: don't round-trip through the Room
                // read-through (which would upsert the message rows to disk). Drive the
                // display from the final event in memory instead. Title generation is
                // also skipped server-side for temp chats, so there's nothing to refresh.
                treeDelegate.finalizeChatDisplay(event, optimisticUserMessageId)
            } else {
                if (isComparison && !aborted) {
                    // A comparison persists as ONE response message whose content parts carry
                    // per-agent attribution (added agent suffixed ____N). The Final event doesn't
                    // model that split, so reload from the server to materialize the attributed
                    // message; ChatContent then renders each pane from its own parts, and reopen
                    // rehydration reads the same attribution. Until it lands the reply is put in
                    // from the Final, where each pane draws its frozen lane text: without it neither
                    // pane has a reply and both end scrolled to the question.
                    treeDelegate.finalizeChatDisplay(event, optimisticUserMessageId)
                    reloadConversation(conversationId)
                } else {
                    // The Final event is authoritative (it echoes the server-adopted ids, PR
                    // #139), so finalize in memory for a gap-free completion and cache the turn
                    // locally. No `GET /messages` round-trip: it only re-fetched invisible
                    // canonical fields (refreshed anyway on the next open) while re-rendering
                    // the list with value-different instances — the completion flash.
                    //
                    // A STOPPED comparison turn takes this path too: the reload above would race
                    // the server's post-frame persistence (it emits the aborted frame BEFORE
                    // saving), returning the conversation without the partial — the vanishing-
                    // partial bug in comparison clothes. The frame's response already passed
                    // applyAbortContract, so it is either genuinely persisted or absent; the
                    // frozen pane buffers (comparisonDelegate.onFinal) cover rendering, and
                    // reopen rehydration reads the cached attributed tail.
                    val finalizedTurn = treeDelegate.finalizeChatDisplay(event, optimisticUserMessageId)
                    // Cache unconditionally: applyAbortContract already dropped any response the
                    // server didn't persist, and on a non-early abort the request message IS
                    // server-persisted — caching it is required, since this is the only write
                    // that persists the optimistic user message at all.
                    cacheTurn(finalizedTurn, originAccount)
                }
                if (aborted) {
                    // Do NOT run gen_title on a stopped turn. With the default `immediate` title
                    // timing the server already fired title generation in parallel with the reply
                    // and keeps a title that finished before the Stop — so the title may well
                    // exist already. With `final` timing the server skips it outright and the
                    // long-poll would just 404 after its backoff, while latching
                    // titleGenerationRequested would suppress a later genuine attempt.
                    // Either way the right move is to re-read, not to generate — and network-first,
                    // since the cached row still holds the "New Chat" placeholder that a
                    // cache-first read would happily return.
                    refreshTitleFromServer(conversationId, originAccount)
                    stampReply(finalConversation, originAccount)
                } else {
                    val shouldGenerate = shouldRequestTitleGeneration(
                        isNewConversation = isNewConversation,
                        isHandedOffNewChat = isHandedOffNewChat,
                        currentTitle = handle.state.conversationTitle,
                        alreadyRequested = titleGenerationRequested,
                    )
                    if (shouldGenerate) {
                        titleGenerationRequested = true
                        generateAndSetTitle(conversationId, originAccount)
                    } else {
                        refreshConversationTitle(conversationId, originAccount)
                    }
                }
            }
        }
        endReply(event, completedResponseText, shouldAutoRead, aborted)
    }

    /** Reads the finished reply aloud when it may, and reports its end ([onReplyEnd]). */
    private fun endReply(event: StreamEvent.Final, completedResponseText: String, shouldAutoRead: Boolean, aborted: Boolean) {
        // Same rule as manual Read Aloud (speechTextOf): never speak the reasoning. The streamed
        // text can still carry a legacy `:::thinking … :::` block inline.
        val spokenText = LegacyThinking.split(completedResponseText)?.answer ?: completedResponseText
        // A user already typing or dictating the next message isn't read over; the mic would hear it.
        val composing = handle.state.composer.isBeingWritten || handle.state.isRecording ||
            handle.state.isTranscribing
        val reply = event.resolvedResponseMessage()
        val readingId = (reply?.messageId ?: AUTO_READ_ID)
            .takeIf { shouldAutoRead && spokenText.isNotBlank() && !composing && !isUnderArtifact() }
        onReplyEnd(readingId.takeUnless { aborted || reply?.error == true || reply?.unfinished == true })
        if (readingId != null) {
            tts.maybeAutoReadResponse(readingId, stripCitations(spokenText))
        }
    }

    /**
     * Records the read stamps a stopped or failed reply's terminal frame carried (0.9.0-rc1), so
     * the open chat acknowledges that reply as it does a completed one. Only for the open chat, and
     * never for a temporary one.
     */
    fun stampReply(conversation: Conversation?, originAccount: AccountId?) {
        if (conversation?.lastResponseAt == null || conversation.isTemporary == true) return
        if (handle.state.isTemporaryChat || conversation.conversationId != handle.state.conversationId) return
        handle.scope.launch { conversationRepository.stampReply(conversation, originAccount) }
    }

    /**
     * The turn [cacheTurn] last wrote. A message fetch in flight while a turn finalizes reads the
     * server before it saved that turn (it emits the final frame first, and a reply whose stream
     * lost a subscriber sits there as an `unfinished` partial until then), and its upsert lands
     * after this cache write. `ConversationLoadDelegate` writes this back over it.
     */
    var lastCachedTurn: CachedTurn? = null
        private set

    /**
     * Records the just-finalized [turn] to the local cache only — no network. The optimistic
     * user message was never written to Room during streaming (the streaming-anchor invariant
     * forbids mid-stream writes), so this is what keeps it from being lost on reopen. The
     * resulting Room emission conflates away via instance-stabilization in loadConversation.
     */
    private fun cacheTurn(turn: List<Message>, originAccount: AccountId?) {
        if (turn.isEmpty()) return
        lastCachedTurn = CachedTurn(turn, originAccount)
        handle.scope.launch {
            suspendRunCatching { messageRepository.cacheMessages(turn, originAccount) }
                .onFailure { Logger.e(it) { "Failed to cache final messages for the completed turn" } }
        }
    }

    /**
     * Network-first title re-read, for the stopped-turn path. [refreshConversationTitle]'s
     * cache-first `getConversation` can't be reused here: the aborted turn never wrote a real
     * conversation row, so the cache still holds the "New Chat" placeholder and would satisfy the
     * read without ever asking the server. `refreshConversation` also upserts, so a title found
     * this way propagates to the Room-observing conversation list.
     *
     * Retried past the placeholder, and never a downgrade: the server's title save is gated on
     * the request's unwind, so a read fired the instant the aborted final lands races it and can
     * return "New Chat" — the same emit-then-persist race as the messages, one layer up. On-device
     * this showed as a stopped first turn's title reverting from the TitleUpdate-delivered title
     * to the placeholder (and the racing read's upsert made it sticky in the drawer). So: apply
     * only a real title; on a placeholder, retry after a beat — a retry that finds the real title
     * also re-upserts, healing the row the first read poisoned. If every read returns the
     * placeholder (title generation genuinely cancelled in-flight by the Stop), the in-memory
     * title — possibly already set by TitleUpdate — is left untouched.
     */
    private fun refreshTitleFromServer(conversationId: String, originAccount: AccountId?) {
        handle.scope.launch {
            repeat(ABORT_TITLE_READ_ATTEMPTS) { attempt ->
                if (attempt > 0) delay(ABORT_TITLE_RETRY_DELAY_MS)
                val title = conversationRepository.refreshConversationIfSaved(conversationId, originAccount)
                    .getOrNull()?.title
                if (isRealTitle(title)) {
                    handle.update { conversation = conversation.copy(conversationTitle = title) }
                    return@launch
                }
            }
        }
    }

    /**
     * Cache-first: the row can still hold the placeholder (cached at `created`, before the title
     * existed), so a placeholder read never replaces a title already shown, e.g. one TitleUpdate
     * delivered. A real title, including one renamed elsewhere, still applies.
     */
    private fun refreshConversationTitle(conversationId: String, originAccount: AccountId?) {
        handle.scope.launch {
            val fetched = conversationRepository.getConversation(conversationId, originAccount).getOrNull()
                ?: return@launch
            applyFetchedTitle(fetched.title)
        }
    }

    private fun applyFetchedTitle(title: String?) {
        handle.update {
            if (isRealTitle(title) || !isRealTitle(conversation.conversationTitle)) {
                conversation = conversation.copy(conversationTitle = title)
            }
        }
    }

    private fun generateAndSetTitle(conversationId: String, originAccount: AccountId?) {
        handle.scope.launch {
            when (val result = conversationRepository.generateTitle(conversationId, originAccount)) {
                is Result.Success -> {
                    if (handle.state.conversation.titleSetByUser) {
                        // Renamed while the title generated: the server kept the manual title, so
                        // re-read it rather than show (and leave cached) the generated one.
                        conversationRepository.refreshConversation(conversationId, originAccount).getOrNull()?.let { fetched ->
                            applyFetchedTitle(fetched.title)
                        }
                    } else {
                        handle.update { conversation = conversation.copy(conversationTitle = result.data) }
                    }
                }
                is Result.Error -> {
                    Logger.d { "Title generation failed for $conversationId: ${result.message}" }
                    // The gen_title long-poll can miss even though the server generated and
                    // persisted a title (404 after its backoff window, or another client
                    // consumed the one-shot cache). Fetch network-first: the cached row
                    // still holds the "New Chat" placeholder, so cache-first getConversation
                    // could never observe the title, and refreshConversation's upsert also
                    // propagates it to the Room-observing conversation list.
                    conversationRepository.refreshConversation(conversationId, originAccount).getOrNull()?.let { fetched ->
                        applyFetchedTitle(fetched.title)
                    }
                }
                is Result.Loading -> { /* no-op */ }
            }
        }
    }

    private companion object {
        /**
         * Total reads of the aborted-turn title, first one immediate. The server's title save
         * completes at the request's unwind — typically well under a second after the aborted
         * final — so one or two spaced retries comfortably outlast the race without polling.
         */
        const val ABORT_TITLE_READ_ATTEMPTS = 3
        const val ABORT_TITLE_RETRY_DELAY_MS = 2_000L

        /** Reading id for a final frame that names no reply. No row matches it, so no row shows Stop. */
        const val AUTO_READ_ID = "auto_read"
    }
}

/** A finalized turn as cached, with the account it belongs to. Compared by identity: each finalize is a new one. */
class CachedTurn(val messages: List<Message>, val originAccount: AccountId?)
