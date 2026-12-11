package com.garfiec.librechat.feature.chat.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.handoff.HandoffTranscriptMessage

/** An agent the session can be handed to, as the picker shows it. */
@Immutable
data class HandoffAgentOption(val id: String, val name: String, val avatarUrl: String?)

/** What the server read the proposal as, for the user to check before confirming. */
@Immutable
data class HandoffReview(
    val proposalId: String,
    val targetId: String,
    val targetName: String,
    val input: String,
    val transcript: List<HandoffTranscriptMessage>,
)

/** How a confirmation came back (upstream `Saved.outcome`). */
enum class HandoffOutcome { ADMITTED, COPIED, REFUSED }

/** What the status line says, in upstream `Dialog.tsx`'s precedence. */
enum class HandoffStatusText {
    CONFIRMING,
    CHECKING,
    SETTLED,
    RECEIPT_DENIED,
    ADMITTED,
    COPIED,
    REFUSED,
    UNCONFIRMED,
}

/** A confirmation was sent: from here on only its receipt is read, never another confirmation. */
@Immutable
data class HandoffStatus(
    val id: String,
    val outcome: HandoffOutcome? = null,
    val confirming: Boolean = false,
    val checking: Boolean = false,
    val receiptStatus: String? = null,
    val receiptDenied: Boolean = false,
    /** The copied chat, once the confirmation or a receipt names it. */
    val conversationId: String? = null,
) {
    val text: HandoffStatusText
        get() = when {
            confirming -> HandoffStatusText.CONFIRMING
            checking -> HandoffStatusText.CHECKING
            receiptStatus == "settled" -> HandoffStatusText.SETTLED
            receiptDenied -> HandoffStatusText.RECEIPT_DENIED
            outcome == HandoffOutcome.ADMITTED -> HandoffStatusText.ADMITTED
            receiptStatus == "copied" || outcome == HandoffOutcome.COPIED -> HandoffStatusText.COPIED
            outcome == HandoffOutcome.REFUSED -> HandoffStatusText.REFUSED
            else -> HandoffStatusText.UNCONFIRMED
        }
}

/** Why the draft step could not go on. */
enum class HandoffDraftError { DENIED, UNAVAILABLE, TRANSCRIPT_MISMATCH }

@Immutable
data class SessionHandoffUiState(
    /** The visible branch can be handed off; false while a reply runs or the branch is partial. */
    val selectionAvailable: Boolean = false,
    val targets: List<HandoffAgentOption> = emptyList(),
    val targetId: String? = null,
    val input: String = "",
    val preparing: Boolean = false,
    val draftError: HandoffDraftError? = null,
    val review: HandoffReview? = null,
    val status: HandoffStatus? = null,
    /** The copy the receipt follow found while the sheet was up: the screen opens it. */
    val pendingOpen: String? = null,
) {
    val canReview: Boolean
        get() = selectionAvailable && !preparing && targetId != null && targets.any { it.id == targetId } &&
            input.isNotBlank() && input.length <= MAX_HANDOFF_INPUT
}

/** Upstream's `input` bound: 64 KiB of characters. */
const val MAX_HANDOFF_INPUT: Int = 64 * 1024
