package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.error.UserKeyError
import com.garfiec.librechat.feature.chat.components.AttachedFile

/**
 * What [StreamingManagerDelegate] needs from the ViewModel that owns it: the conversation loader,
 * the message tree and composer, the one-shot error channel, and how this screen was opened. All
 * of it sits outside the streaming handle's writable slices.
 */
interface StreamingHost {
    val isNewConversation: Boolean
    val isHandedOffNewChat: Boolean

    /** Emits a typed user-provided-key error for one-shot UI surfacing (snackbar + CTA). */
    fun emitUserKeyError(error: UserKeyError)

    /** Reloads the conversation from the server (VM-owned Room observer). */
    fun reloadConversation(conversationId: String)

    /**
     * [reloadConversation] for a run that ended out of sight: its reply is only on the server, so a
     * failed read is tried again. [originAccount] is the account the run belongs to.
     */
    fun reloadEndedRun(conversationId: String, originAccount: AccountId?)

    /**
     * [reloadConversation], then restores [unsent]'s text, quotes and [files] to the composer if
     * the reloaded conversation holds no server copy of it.
     */
    fun reloadRestoringUnsaved(conversationId: String, unsent: Message, files: List<AttachedFile>)

    /**
     * Un-sends a turn the server never persisted: removes its optimistic user message
     * ([optimisticId]) and puts that message's text and quotes, and the turn's [files], back into
     * the composer, or a drained queue item back at the queue head (the caller pauses the queue
     * after). Null when the turn re-submitted a persisted message, which must never be removed — the
     * live reply is still cleared.
     */
    fun unsendTurn(optimisticId: String?, files: List<AttachedFile>)

    /** Opens the model picker after the server refused the turn's spec ([isSpecRefusal]). */
    fun surfaceSpecRefusal()

    /** Re-reads the agent list after the server refused a start for an agent it no longer has. */
    fun forgetStaleAgents()
}
