package com.garfiec.librechat.feature.chat.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.queuedturn.AgentQueuedTurnReceipt
import com.garfiec.librechat.core.model.queuedturn.QueuedTurnReceiptSource
import com.garfiec.librechat.core.model.queuedturn.QueuedTurnStatus

/**
 * What this client knows about a queued turn that is no longer an ordinary queue row.
 *
 * Kept apart from [QueuedMessage] because the two have different lifetimes: the row goes as soon
 * as the server admits the turn, while the evidence has to stay long enough to fence the local
 * drain against the boundary that admission consumed.
 *
 * The knowledge is a **monotonic lattice** — see [mergeQueuedTurnEvidence]. Nothing here may be
 * weakened by a later, weaker observation, because every weakening is a step back toward treating
 * a committed turn as resendable.
 */
@Immutable
data class SettledQueuedTurn(
    val clientRequestId: String,
    val evidence: Evidence,
    /**
     * The boundary the admission actually consumed, absent until the server reports one — and
     * absent forever for a root admission, which consumed none. It is therefore also the test for
     * whether this evidence can fence anything at all; nothing else may stand in for it, because
     * a receipt can carry a reported boundary AND the root flag at once.
     */
    val effectivePredecessorCreatedAt: Long? = null,
    /**
     * This client has already let the admission fence one terminal boundary. Purely local —
     * nothing on the wire says it — and it is what stops a single admission from swallowing
     * every later run end as well.
     */
    val boundaryConsumed: Boolean = false,
    /**
     * The run the admission started (0.8.10-rc1). With no boundary reported it still proves every
     * run end before it was the predecessor, so it fences those ([consumes]).
     */
    val generationCreatedAt: Long? = null,
    /** The admission consumed no boundary (`rootPredecessor`), so it fences nothing. */
    val rootPredecessor: Boolean = false,
) {
    /** Whether this admission can fence a run end at all. */
    val fencesBoundary: Boolean
        get() = evidence == Evidence.Admitted &&
            (effectivePredecessorCreatedAt != null || (!rootPredecessor && generationCreatedAt != null))

    /** Whether the run that ended at [endedCreatedAt] is the boundary this admission consumed. */
    fun consumes(endedCreatedAt: Long): Boolean {
        if (evidence != Evidence.Admitted) return false
        effectivePredecessorCreatedAt?.let { return it == endedCreatedAt }
        return !rootPredecessor && generationCreatedAt != null && endedCreatedAt < generationCreatedAt
    }

    /**
     * Whether the run started at [runCreatedAt] proves this admission's boundary is behind the
     * client: strictly after the boundary it consumed, or at or after the run it started.
     */
    fun overtakenBy(runCreatedAt: Long): Boolean {
        effectivePredecessorCreatedAt?.let { return it < runCreatedAt }
        return !rootPredecessor && generationCreatedAt != null && generationCreatedAt <= runCreatedAt
    }

    enum class Evidence {
        /** Admitted, with the boundary it consumed known. The only arm that can fence a drain. */
        Admitted,

        /** Admitted, but the server has not yet said which boundary. Still owed an answer. */
        AdmittedPendingBoundary,

        /** The server cannot say whether admission started a run. Never resendable. */
        Indeterminate,

        Cancelled,
        Dead,
    }
}

/** The evidence a receipt carries, or null when it is still an ordinary live queue row. */
fun evidenceFor(receipt: AgentQueuedTurnReceipt): SettledQueuedTurn? = when {
    receipt.status == QueuedTurnStatus.ADMITTED &&
        (
            receipt.effectivePredecessorCreatedAt != null ||
                receipt.rootPredecessor == true ||
                receipt.generationCreatedAt != null
            ) ->
        SettledQueuedTurn(
            clientRequestId = receipt.clientRequestId,
            evidence = SettledQueuedTurn.Evidence.Admitted,
            effectivePredecessorCreatedAt = receipt.effectivePredecessorCreatedAt,
            generationCreatedAt = receipt.generationCreatedAt,
            rootPredecessor = receipt.rootPredecessor == true,
        )

    receipt.status == QueuedTurnStatus.ADMITTED ->
        SettledQueuedTurn(receipt.clientRequestId, SettledQueuedTurn.Evidence.AdmittedPendingBoundary)

    receipt.isAdmissionIndeterminate ->
        SettledQueuedTurn(receipt.clientRequestId, SettledQueuedTurn.Evidence.Indeterminate)

    receipt.status == QueuedTurnStatus.CANCELLED ->
        SettledQueuedTurn(receipt.clientRequestId, SettledQueuedTurn.Evidence.Cancelled)

    receipt.status == QueuedTurnStatus.DEAD ->
        SettledQueuedTurn(receipt.clientRequestId, SettledQueuedTurn.Evidence.Dead)

    else -> null
}

/**
 * Folds a new observation into what is already known, keeping the stronger of the two.
 *
 * Only three transitions are allowed:
 * - a pending boundary learns which boundary it was;
 * - an admission known only by the run it started learns its boundary (what it already fenced stays fenced);
 * - an indeterminate row is resolved by an AUTHORITATIVE later observation.
 *
 * [QueuedTurnReceiptSource.Enqueue] is excluded from the second because an enqueue response can
 * carry a pre-scheduling snapshot — a replay answering 200 from a row the poll has already
 * observed more recently — so letting it overwrite is how evidence goes backwards.
 */
fun mergeQueuedTurnEvidence(
    existing: SettledQueuedTurn?,
    receipt: AgentQueuedTurnReceipt,
    source: QueuedTurnReceiptSource,
): SettledQueuedTurn? {
    val incoming = evidenceFor(receipt)
    if (existing == null) return incoming
    if (existing.evidence == SettledQueuedTurn.Evidence.AdmittedPendingBoundary &&
        incoming?.evidence == SettledQueuedTurn.Evidence.Admitted
    ) {
        return incoming
    }
    if (existing.evidence == SettledQueuedTurn.Evidence.Admitted &&
        existing.effectivePredecessorCreatedAt == null &&
        !existing.rootPredecessor &&
        incoming?.evidence == SettledQueuedTurn.Evidence.Admitted &&
        incoming.effectivePredecessorCreatedAt != null
    ) {
        return incoming.copy(boundaryConsumed = existing.boundaryConsumed)
    }
    if (existing.evidence == SettledQueuedTurn.Evidence.Indeterminate &&
        source != QueuedTurnReceiptSource.Enqueue &&
        incoming != null &&
        incoming.evidence != SettledQueuedTurn.Evidence.Indeterminate
    ) {
        return incoming
    }
    return existing
}
