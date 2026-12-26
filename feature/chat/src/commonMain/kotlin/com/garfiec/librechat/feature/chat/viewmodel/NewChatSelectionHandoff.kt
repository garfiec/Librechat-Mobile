package com.garfiec.librechat.feature.chat.viewmodel

import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.request.NO_PARENT
import com.garfiec.librechat.core.ui.components.ModelParameters
import com.garfiec.librechat.feature.chat.util.SpecTools

/**
 * In-process, single-slot handoff of the model selection from the NewChat landing
 * ViewModel to the freshly-created Chat(id) ViewModel.
 *
 * Why this exists: navigation to `Chat(id)` fires at the `created` SSE event, but the
 * server emits `created` BEFORE it has persisted the conversation (the save is
 * unawaited). The new VM's `loadConversationModel` GET therefore races that save and
 * can 404, leaving the selection to be re-derived from a fallback guess — which is how
 * the wrong model ends up displayed (and, worse, used on a follow-up send). The landing
 * VM already knows exactly what it sent, so it hands that off here instead of forcing
 * the new VM to re-read it from a racy server endpoint.
 *
 * Single-slot by design: only one new-chat → Chat(id) transition can be in flight at a
 * time. [take] returns the entry only when the conversationId matches, so a stale entry
 * (e.g. the transition never completed) can never be mis-applied to a different chat.
 *
 * A successful [take] also tells the new VM its conversation was just created in this
 * session (`isHandedOffNewChat`): the landing VM is reset at navigation, so the Chat(id)
 * VM is the one that sees the first stream's Final and must run new-chat-only work like
 * title generation, even though its `isNewConversation` is false.
 *
 * Threading: both the [put] (in `handleCreated`) and [take] (in `ChatViewModel.init`)
 * call sites run on the ViewModel's main-dispatcher scope, so no locking is needed.
 * It also self-expires across process death — the slot is empty on restart, and by then
 * the conversation GET succeeds anyway (the race window is milliseconds). Losing the
 * just-created signal that way is accepted: the server generates and persists the title
 * on its own regardless of the client's gen_title long-poll, so the next conversation
 * list sync (loadNextPage) picks it up — the title is briefly stale, not lost.
 */
class NewChatSelectionHandoff {

    data class Selection(
        val conversationId: String,
        val choice: ModelChoice,
        /**
         * The optimistic user message the landing VM minted and sent. Handed off because the
         * server may save the request message, under an id of its own, after the just-created
         * Chat(id) VM's first `getMessages`, and the optimistic copy lived only in the now-reset
         * landing VM. Seeding it keeps the user's own message on screen until the server's row
         * arrives.
         */
        val optimisticUserMessage: Message? = null,
        /**
         * The Skills toggle the first turn was sent with, so the Chat(id) VM shows it at once.
         * Null when a model spec governed skills (nothing to carry). For a temporary chat, which
         * stores no toggle, this is the only carrier.
         */
        val skillsToggle: Boolean? = null,
        /**
         * Skill chips still staged on the landing when it navigated: ones the first send held
         * back (and any picked since). The landing is reset at navigation, so without this they
         * would vanish with it.
         */
        val stagedManualSkills: List<String> = emptyList(),
        /** The landing was showing the "skills not sent" notice for [stagedManualSkills]. */
        val skillsNotSentNotice: Boolean = false,
        /**
         * The first turn went out "No workspace" because there was no workspace to pick, and the
         * landing was about to say so. The landing is reset at navigation, so the chat it opens
         * shows the notice instead.
         */
        val sentWithoutWorkspaceNotice: Boolean = false,
        /**
         * The parameters the first turn was sent with (a spec's preset, the user's tweaks), so the
         * follow-ups send them too. Null when nothing was staged.
         */
        val modelParameters: ModelParameters? = null,
        /** The tools added on top of the spec the first turn was sent on, so the chat keeps them. */
        val specTools: SpecTools? = null,
        /** The first turn was spoken in a hands-free chat, so the microphone opens after its reply. */
        val awaitsSpokenReply: Boolean = false,
    )

    private var pending: Selection? = null

    fun put(
        conversationId: String,
        choice: ModelChoice,
        optimisticUserMessage: Message? = null,
        skillsToggle: Boolean? = null,
        stagedManualSkills: List<String> = emptyList(),
        skillsNotSentNotice: Boolean = false,
        sentWithoutWorkspaceNotice: Boolean = false,
        modelParameters: ModelParameters? = null,
        specTools: SpecTools? = null,
        awaitsSpokenReply: Boolean = false,
    ) {
        pending = Selection(
            conversationId = conversationId,
            choice = choice,
            optimisticUserMessage = optimisticUserMessage,
            skillsToggle = skillsToggle,
            stagedManualSkills = stagedManualSkills,
            skillsNotSentNotice = skillsNotSentNotice,
            sentWithoutWorkspaceNotice = sentWithoutWorkspaceNotice,
            modelParameters = modelParameters,
            specTools = specTools,
            awaitsSpokenReply = awaitsSpokenReply,
        )
    }

    /** Returns and clears the pending selection only when it was staged for [conversationId]. */
    fun take(conversationId: String): Selection? {
        val current = pending ?: return null
        if (current.conversationId != conversationId) return null
        pending = null
        return current
    }
}

/**
 * Whether this server row is the persisted copy of a handed-off [seed] user message.
 *
 * Not by id: the server does not adopt the id the client minted. It persists the user message
 * under `overrideUserMessageId ?? overrideParentMessageId ?? randomUUID()`
 * (`resolvePreallocatedUserMessageId`, `api/server/controllers/agents/request.js`) and overwrites
 * the request's `messageId`, so an id match only ever retires the seed at Final, which carries the
 * server's copy. A run that ends without one — a resume that finds the job already gone — would leave
 * the seed in the list as a second root sibling, and the path's newest-sibling default would then show
 * it alone, hiding the persisted turn beside it. Matched on what the server keeps from the request:
 * the author, the parent, and the text. A turn the server redacted (`privacyRevision`, v0.8.9-rc1)
 * keeps the filtered text, never what was typed, so for it the author and parent decide.
 */
internal fun Message.isServerCopyOf(seed: Message): Boolean =
    isCreatedByUser && seed.isCreatedByUser &&
        (text == seed.text || privacyRevision != null) &&
        parentMessageId.orNoParent() == seed.parentMessageId.orNoParent()

private fun String?.orNoParent(): String = this?.takeIf { it.isNotBlank() } ?: NO_PARENT
