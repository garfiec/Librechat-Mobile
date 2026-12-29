package com.garfiec.librechat.feature.chat.viewmodel.delegate

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.suspendRunCatching
import com.garfiec.librechat.core.data.repository.ChatRepository
import com.garfiec.librechat.core.model.PendingSteer
import com.garfiec.librechat.core.model.config.DEFAULT_STEER_ARM_CONFIRMATION_TIMEOUT_MS
import com.garfiec.librechat.core.model.error.StreamErrorType
import com.garfiec.librechat.core.model.queuedturn.AgentQueuedTurnReceipt
import com.garfiec.librechat.core.model.queuedturn.PromotedSteer
import com.garfiec.librechat.core.model.queuedturn.QueuedTurnSteer
import com.garfiec.librechat.core.model.request.SteerArmRequest
import com.garfiec.librechat.core.model.request.SteerCancelRequest
import com.garfiec.librechat.core.model.request.SteerRequest
import com.garfiec.librechat.core.model.response.SteerResponse
import com.garfiec.librechat.core.model.steer.mergeRestagedQuotes
import com.garfiec.librechat.core.model.steer.parseSteerRejectionCode
import com.garfiec.librechat.core.network.api.chatRefusalText
import com.garfiec.librechat.feature.chat.viewmodel.PendingSteerChip
import com.garfiec.librechat.feature.chat.viewmodel.QueuedMessage
import com.garfiec.librechat.feature.chat.viewmodel.SteerChipStatus
import com.garfiec.librechat.feature.chat.viewmodel.SteerNotice
import com.garfiec.librechat.feature.chat.viewmodel.SteerState
import com.garfiec.librechat.feature.chat.viewmodel.SteeringHandle
import com.garfiec.librechat.feature.chat.viewmodel.refusalErrorMarker
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Owns mid-run steering (v0.8.8): pushing a message into the turn that is *already generating*
 * so the model changes course without the reply being restarted.
 *
 * The delegate holds the pending-steer chips and posts to `/api/agents/chat/steer`. It never
 * touches the stream — an accepted steer changes what the run writes, and the injection comes
 * back as an ordinary `on_steer_applied` event on the SSE connection already open.
 *
 * **Nothing here may lose the user's text, duplicate it, or send text they withdrew.** Steering
 * is best-effort by construction: the run can end, pause, or fill its queue between the user
 * hitting send and the request landing. So every failure path re-homes the words into the
 * follow-up queue, whose drain fires them when the run ends — except a steer the server REFUSED,
 * which would only be refused again and is held for the user instead. That is also why there is no failed
 * chip state: a queued message the user can already edit, reorder and cancel is a better home for
 * text than a dead chip they would have to nurse back to life.
 *
 * Each steer carries the send spec it would have become, minted from the composer at send time.
 * Rebuilding one at failure time would read whatever model, tools, and attachments the composer
 * holds by then — seconds later, after the user has moved on.
 */
class SteeringDelegate(
    private val handle: SteeringHandle,
    private val chatRepository: ChatRepository,
    /**
     * Snapshots the current send config around arbitrary text. Used for steers reported by the
     * *server* (a reconnect, another device, a leftover report), which arrive as bare text with
     * no spec of their own. Null when the config cannot produce a sendable message.
     */
    private val buildFollowUp: (String) -> QueuedMessage?,
    /** Holds a message as a follow-up for after the run; the queue's own drain fires it. */
    private val enqueueFollowUp: (QueuedMessage) -> Unit,
    /**
     * Queues a message as a local row, WITHOUT kicking the drain, so it stays put until
     * [pauseQueue] can hold it.
     *
     * For steers reclaimed from a run that did not finish cleanly: [reclaimParked],
     * [reclaimAborted] and [reclaimLocalChips]. [enqueueFollowUp] would self-drain the instant the
     * run is over, and while the run is still winding down it hands the text to the SERVER queue
     * — which dead-claims a turn behind an aborted or failed run, and which, after a dropped
     * socket, may also receive the same words from the detached run injecting the steer.
     */
    private val enqueueParked: (QueuedMessage) -> Unit,
    /**
     * Holds the follow-up queue instead of letting it auto-drain. Used for steers the server
     * PARKED when their run ended — see [reclaimParked].
     */
    private val pauseQueue: () -> Unit,
    /**
     * Holds the follow-up queue on a steer the server's middleware REFUSED, marked so the user is
     * told the queue now waits for them. See the refusal branch in [steer].
     */
    private val holdQueueForRefusal: (localId: String) -> Unit,
    /**
     * Tells the user that [count] steers went to the follow-up queue through [enqueueFollowUp]
     * instead of into the reply. A one-shot signal rather than the error channel: a clean Final drains the queue inline, and the send it starts clears `error`
     * before anything can render it.
     */
    private val onQueuedAsFollowUp: (count: Int) -> Unit,
    /** True while the client still believes a run is in flight. */
    private val isStreaming: () -> Boolean,
    /**
     * Puts excerpts back on the composer's quote chips, deduped against what is already staged
     * ([mergeRestagedQuotes]). Called from the two places a steer's quotes are actually LOST —
     * see [restageDroppedQuotes].
     */
    private val restageQuotes: (List<String>) -> Unit,
    /**
     * One-shot notices about an interrupt that did not happen as asked (see [SteerNotice]). Never
     * the error channel: the words are safe in every case, only the timing changed.
     */
    private val onSteerNotice: (SteerNotice) -> Unit = {},
    /** How long [arm] waits for the server before saying it couldn't confirm (`interface.steerArmConfirmationTimeoutMs`). */
    private val armTimeoutMs: () -> Long = { DEFAULT_STEER_ARM_CONFIRMATION_TIMEOUT_MS },
    /**
     * Whether a steer composed as this follow-up may be promoted by the server to a durable queued
     * turn if the run ends without applying it (`promoteLeftover`): the server must support it and
     * be able to own the follow-up as it would a queued one.
     */
    private val promotable: (QueuedMessage) -> Boolean = { false },
    /** Shows the queued turns the server promoted unapplied steers to, as its own queued rows. */
    private val adoptPromotedTurns: (List<AgentQueuedTurnReceipt>) -> Unit = {},
) {

    /**
     * Every steer this ViewModel has seen, keyed by the id it currently carries (a local
     * placeholder until the 202 mints the server's, then the server's).
     *
     * One record per steer rather than a set of parallel collections: a steer's lifecycle is a
     * single state machine, and splitting it across "has a spec", "was cancelled", "was
     * applied", "was reclaimed", "is still in flight" made every transition four coordinated
     * writes with a window between them. Settled steers stay here as tombstones — see [clear].
     *
     * **Confined to the handle's Main-dispatched scope** (`viewModelScope`), which is what makes
     * a plain map safe: every mutation below runs on one thread, and the only suspension points
     * are the network calls, which resume back on it. Introducing a `withContext` inside this
     * delegate would break that. A `Mutex` is deliberately NOT the answer — [onSteerApplied],
     * [onPendingSteersSynced] and [clear] are called from non-suspend event dispatch, so locking
     * would force them into `launch` and introduce reordering races worse than the one it guards.
     *
     * Never mutate this inside a `handle.update { }` block: that delegates to
     * `MutableStateFlow.update`, a CAS loop that may re-run its transform on contention, which
     * would apply the mutation twice. Mutate here, then publish the derived chips.
     */
    private val records = LinkedHashMap<String, SteerRecord>()

    /**
     * Which TURN the records below belong to. Bumped by [onTurnBoundary], which the stream manager
     * calls when a genuinely new turn starts — NOT on a reconnect, which is the same turn and must
     * keep its records so the sync frame can rejoin them.
     *
     * Records carry the epoch they were minted in, because nothing else identifies the run a steer
     * belongs to: the ack carries no run id, and `isStreaming` is global, so a slow 202 from a
     * finished turn is indistinguishable from one belonging to the turn now streaming. Without
     * this, a queued follow-up draining into a new run makes `isStreaming` true again and the old
     * turn's steer attaches to it, where nothing can ever retire it.
     */
    private var turnEpoch: Int = 0

    private data class SteerRecord(
        val text: String,
        val createdAt: Long,
        val status: Status,
        /** The send spec this steer falls back to. Null for steers only the server reported. */
        val spec: QueuedMessage?,
        /**
         * Excerpts a SERVER report handed over for a steer with no local spec (a reconnect,
         * another device, a terminal report). They must reach the follow-up the re-home builds,
         * or the user's selections are lost.
         */
        val reportedQuotes: List<String> = emptyList(),
        /** The turn this steer was sent into; see [turnEpoch]. */
        val turnEpoch: Int,
        /**
         * The server holds it as an interrupt: the 202 echoed `preempt: true`, an arm answered
         * `armed: true`, or a report carried the flag. Never set from the request alone — a run
         * that can't be interrupted keeps the steer plain.
         */
        val preempt: Boolean = false,
        /** Server revision of [preempt]; the higher one wins when reports disagree. */
        val preemptRevision: Int = 0,
        /** This steer was SENT as an interrupt, so a `preempt != true` echo must be announced. */
        val requestedPreempt: Boolean = false,
        /** A `/chat/steer/arm` for it is in flight. */
        val arming: Boolean = false,
    ) {
        enum class Status {
            /** The POST is in flight; the key is a client-minted placeholder. */
            SENDING,

            /** The server accepted it (202); awaiting injection. */
            PENDING,

            /** The user withdrew it. Must never be rendered, re-seeded or re-homed. */
            CANCELLED,

            /** Tombstone: the run injected it, so its text is already in the reply. */
            APPLIED,

            /** Tombstone: already re-homed into the follow-up queue. */
            RECLAIMED,
        }

        val isLive: Boolean get() = status == Status.SENDING || status == Status.PENDING
    }

    /**
     * Steers [fallback]'s text into the run on [conversationId].
     *
     * Optimistic: the chip appears immediately under a client-minted id and swaps to the
     * server's id when the 202 lands. The caller has already decided steering is available; this
     * does not re-check, it only degrades when the server disagrees.
     *
     * [interrupt] sends it with `preempt: true` ("Interrupt and steer"). It is still a steer in
     * every other respect — the same chip, the same no-loss re-homing. Whether the run took the
     * interrupt is the 202's echo; when it didn't, the steer stays plain and [onSteerNotice] says so.
     */
    @OptIn(ExperimentalUuidApi::class)
    fun steer(conversationId: String, fallback: QueuedMessage, interrupt: Boolean = false) {
        val trimmed = fallback.text.trim()
        if (trimmed.isEmpty()) return
        val localId = "local-${Uuid.random()}"
        // The submission time, carried through the id swap: chips must sort by when the user
        // sent them, not by how long each round-trip took, or a steer sent first can end up
        // displayed behind one sent after it.
        val createdAt = Clock.System.now().toEpochMilliseconds()
        records[localId] = SteerRecord(
            trimmed,
            createdAt,
            SteerRecord.Status.SENDING,
            fallback,
            turnEpoch = turnEpoch,
            requestedPreempt = interrupt,
        )
        publishChips()
        val promote = promotable(fallback)

        handle.scope.launch {
            val result = chatRepository.steerChat(
                SteerRequest(
                    conversationId = conversationId,
                    text = trimmed,
                    // From the SPEC, not the composer: the composer was cleared at send time, and
                    // the spec is what every degrade path re-homes — so the excerpts travel with
                    // the words on every route out of here.
                    quotes = fallback.quotes.takeIf { it.isNotEmpty() },
                    clientSteerId = localId,
                    preempt = true.takeIf { interrupt },
                    promoteLeftover = true.takeIf { promote },
                    codeApprovalMode = fallback.codeWorkspace?.approvalMode?.takeIf { promote },
                ),
            )
            val record = records[localId] ?: return@launch
            // Settled while the POST was in flight — a turn boundary marked it unreachable, or a
            // report already re-homed it. Its text has a home; neither branch below may give it a
            // second one. CANCELLED is deliberately NOT short-circuited: that record still needs
            // its ack to mint the id the withdrawal is posted against.
            if (record.status == SteerRecord.Status.RECLAIMED ||
                record.status == SteerRecord.Status.APPLIED
            ) {
                records.remove(localId)
                publishChips()
                return@launch
            }
            when (result) {
                is Result.Success ->
                    acknowledge(conversationId, localId, record, result.data)

                is Result.Error -> {
                    Logger.d(result.exception) { "Steer rejected: ${result.message}" }
                    // A steer the user cancelled mid-flight must not come back as a queued
                    // follow-up: they withdrew the words, not just the delivery route.
                    if (record.status == SteerRecord.Status.CANCELLED) {
                        publishChips()
                        return@launch
                    }
                    settle(localId, SteerRecord.Status.RECLAIMED)
                    val api = result.exception as? ApiException
                    val refusal = api?.chatRefusalText
                    if (refusal != null) {
                        holdRefused(record, api, refusal)
                        return@launch
                    }
                    Logger.d { "Steer degraded to the follow-up queue (code=${parseSteerRejectionCode(api?.body)})" }
                    record.spec?.let(::queueAsFollowUp)
                }

                is Result.Loading -> settle(localId, SteerRecord.Status.RECLAIMED)
            }
        }
    }

    /**
     * Re-homes a steer the server's middleware refused (rate limit, moderation, ban, foreign
     * conversation — see `ChatRefusal`) into a HELD queue, and says why.
     *
     * Not the ordinary degrade: its queue drains on its own the moment the run ends, which for a
     * refusal means sending the same words back into the same refusal. A rate limit counts every
     * attempt as a violation that escalates toward a ban, moderation refuses identical text again
     * — and on an existing conversation `denyRequest` then saves the flagged text into the thread.
     * So the text is kept (never lose steer text) but waits for the user's own "Send queued".
     *
     * [enqueueParked], not [enqueueFollowUp], for the reason [reclaimParked] gives: the refusal can
     * land after the run already ended, and the self-draining enqueue would send before the hold
     * applied. The reason goes on the error channel at once, while the run may still be streaming.
     */
    private fun holdRefused(record: SteerRecord, api: ApiException, refusal: String) {
        Logger.d { "Steer refused (code=${StreamErrorType.parse(refusal)?.wire ?: "untyped"}); held in the queue" }
        val spec = record.spec ?: return
        enqueueParked(spec)
        holdQueueForRefusal(spec.localId)
        handle.update { error = refusalErrorMarker(api) ?: api.message }
    }

    /**
     * Settles an accepted steer onto its server id.
     *
     * Three races resolve here, each of which would otherwise strand a chip forever:
     * - the user cancelled before the id existed — post the cancel now that it does;
     * - the applied event beat the ack, so the steer is already in the reply — drop the chip;
     * - the run ended while the ack was in flight, so no injection is coming and no later event
     *   will ever retire the chip — re-home the text as a follow-up instead.
     */
    private fun acknowledge(
        conversationId: String,
        localId: String,
        staged: SteerRecord,
        ack: SteerResponse,
    ) {
        val serverId = ack.steerId
        val wasCancelled = staged.status == SteerRecord.Status.CANCELLED
        // A 202 without `quotesAccepted` means a pre-quotes server took the words and dropped the
        // excerpts — but NOT that they are lost yet, and this is deliberately not where they are
        // re-staged. The steer is still queued and will still inject; re-staging now would deliver
        // them twice, once in the injected part and once on the next send. The one exception is a
        // receipt replayed for a steer that has ALREADY left the queue: no future event will name
        // it, so this is its only chance. `leftover` is excluded because that branch re-homes the
        // whole spec, and a normal send carries quotes on any server.
        // A receipt replayed after the item left the durable queue, by any route other than the
        // terminal drain `leftover` names — i.e. it was INJECTED and the words are in the reply.
        val wasInjected = ack.settled == true && ack.leftover != true
        val quotesDropped = ack.quotesAccepted != true && staged.spec?.quotes?.isNotEmpty() == true
        if (quotesDropped && wasInjected) {
            restageDroppedQuotes(staged)
        }
        // Re-read after the restage: it strips the excerpts by REPLACING the map entry, so the
        // record this call was handed still carries them, and every re-home below would deliver
        // them a second time — the exact thing the strip exists to prevent.
        val record = records[localId] ?: staged
        // A 202 with no id is unusable: it can be neither cancelled nor matched to an applied
        // event, so treat it as un-steered rather than showing a chip that can never resolve.
        if (serverId.isNullOrBlank()) {
            val status = when {
                wasCancelled -> SteerRecord.Status.CANCELLED
                // An id-less ack cannot address the steer, but the receipt still says it was
                // injected — the words are in the reply, and re-homing would deliver them twice.
                wasInjected -> SteerRecord.Status.APPLIED
                else -> SteerRecord.Status.RECLAIMED
            }
            settle(localId, status)
            if (status == SteerRecord.Status.RECLAIMED) record.spec?.let(::queueAsFollowUp)
            return
        }

        // Re-key onto the server id, keeping createdAt (display order follows what the user did)
        // and the spec (the config the steer was composed with).
        records.remove(localId)
        val existing = records[serverId]
        if (wasCancelled) {
            records[serverId] = record.copy(status = SteerRecord.Status.CANCELLED)
            publishChips()
            postCancel(conversationId, serverId)
            return
        }
        // The applied event can beat this ack, naming an id the client had not learned yet.
        // Without the tombstone the ack would mint a chip for a steer already in the reply.
        if (existing != null && !existing.isLive) {
            records[serverId] = existing
            publishChips()
            return
        }
        // The receipt itself says the steer already went into the reply. This is the only thing
        // that can retire the chip when the `on_steer_applied` that would have done it was lost
        // with the SSE stream the POST was retried over — and re-homing the spec below would
        // queue text the user can already read in the answer. Recorded as a tombstone rather
        // than settled live, so the run's end cannot convert it either.
        if (wasInjected) {
            records[serverId] = record.copy(status = SteerRecord.Status.APPLIED)
            evictSettled()
            publishChips()
            return
        }
        // Either the run is over, or a NEWER turn is running and this ack belongs to a finished
        // one. Both mean no injection is coming and no event will ever retire the chip, so the
        // text is re-homed rather than attached to a run that never accepted it.
        if (!isStreaming() || record.turnEpoch != turnEpoch) {
            records[serverId] = record.copy(status = SteerRecord.Status.RECLAIMED)
            publishChips()
            // Before the enqueue, which can start the follow-up: the server won't hand over the
            // parked copy while a run is active.
            claimParkedCopy()
            record.spec?.let(::queueAsFollowUp)
            return
        }
        // The chip's interrupting look comes from the echo, never the request: a run with
        // provider-hosted tools (or OpenRouter's `web` plugin) keeps the steer plain, and the user
        // is told it will wait for the next step instead.
        val interrupting = ack.preempt == true
        records[serverId] = record.copy(
            status = SteerRecord.Status.PENDING,
            preempt = interrupting || existing?.preempt == true,
            preemptRevision = maxOf(ack.preemptRevision ?: 0, existing?.preemptRevision ?: 0),
        )
        publishChips()
        if (record.requestedPreempt && !interrupting) onSteerNotice(SteerNotice.INTERRUPT_UNAVAILABLE)
    }

    /**
     * Upgrades a waiting steer to an interrupt in place (`POST /chat/steer/arm`), keeping its place
     * in line.
     *
     * One interrupt at a time, as on web: refused while any chip is interrupting or another arm is
     * in flight. One attempt, no retry (web retries only on generation protocol v2; mobile is v1).
     * The chip only changes on `armed: true`; every other outcome leaves it to the events and says
     * what happened, because the steer itself is never at stake.
     */
    fun arm(steerId: String) {
        val record = records[steerId]
            ?.takeIf { it.status == SteerRecord.Status.PENDING && it.turnEpoch == turnEpoch && !it.preempt && !it.arming }
            ?: return
        if (isInterruptPending()) return
        val conversationId = handle.state.conversationId ?: return
        records[steerId] = record.copy(arming = true)
        publishChips()
        handle.scope.launch {
            val result = withTimeoutOrNull(armTimeoutMs()) {
                chatRepository.armSteer(SteerArmRequest(conversationId = conversationId, steerId = steerId))
            }
            val current = records[steerId]
            val armed = (result as? Result.Success)?.data
            if (current != null) {
                records[steerId] = if (armed?.armed == true && current.isLive) {
                    current.copy(
                        arming = false,
                        preempt = true,
                        preemptRevision = maxOf(current.preemptRevision, armed.preemptRevision ?: 0),
                    )
                } else {
                    current.copy(arming = false)
                }
            }
            publishChips()
            val notice = when (result) {
                null -> SteerNotice.ARM_UNCONFIRMED
                is Result.Success -> when {
                    result.data.armed -> null
                    result.data.isPreemptUnsupported -> SteerNotice.INTERRUPT_UNAVAILABLE
                    else -> SteerNotice.ARM_FAILED
                }
                // A status the server answered (400/403/409/5xx, or a limiter refusal) is a "no";
                // a request that never got an answer can't say either way.
                is Result.Error -> if (result.exception is ApiException) {
                    SteerNotice.ARM_FAILED
                } else {
                    SteerNotice.ARM_UNCONFIRMED
                }
                is Result.Loading -> null
            }
            if (result is Result.Error) Logger.d(result.exception) { "Steer arm failed: ${result.message}" }
            notice?.let(onSteerNotice)
        }
    }

    /** Whether an interrupt is already open in this turn: one chip interrupting, or an arm in flight. */
    private fun isInterruptPending(): Boolean = records.values.any {
        it.isLive && it.turnEpoch == turnEpoch && (it.preempt || it.arming)
    }

    /** Returns the non-blank text held for [steerId] or [clientSteerId], if known locally. */
    fun textFor(steerId: String, clientSteerId: String? = null): String? {
        val ids = listOfNotNull(steerId, clientSteerId?.takeIf { it.isNotBlank() && it != steerId })
        return ids.firstNotNullOfOrNull { id -> records[id]?.text?.takeIf { it.isNotBlank() } }
    }

    /**
     * A steer reached the run and is now part of the reply (`on_steer_applied`).
     *
     * The id is recorded even when no record matches: the event can arrive before this client's
     * own 202, and the tombstone is what stops that ack from re-minting a chip for a steer
     * already in the content.
     */
    fun onSteerApplied(steerId: String, appliedQuotes: List<String> = emptyList(), clientSteerId: String? = null) {
        if (steerId.isBlank()) return
        // Both ids settle: the event can name either, depending on whether the server had learned
        // this client's placeholder by the time it injected.
        val ids = listOfNotNull(steerId, clientSteerId?.takeIf { it.isNotBlank() && it != steerId })
        // THE moment the excerpts are actually lost: the part went in without them, so the record
        // holds the only copy. Re-stage before the tombstone replaces the record that carries it.
        if (appliedQuotes.isEmpty()) {
            ids.firstNotNullOfOrNull { records[it]?.takeIf { r -> r.spec?.quotes?.isNotEmpty() == true } }
                ?.let(::restageDroppedQuotes)
        }
        for (id in ids) {
            val existing = records[id]
            records[id] = existing?.copy(status = SteerRecord.Status.APPLIED)
                ?: SteerRecord("", 0L, SteerRecord.Status.APPLIED, spec = null, turnEpoch = turnEpoch)
        }
        evictSettled()
        publishChips()
    }

    /**
     * Puts a steer's dropped excerpts back on the composer and STRIPS them from its spec.
     *
     * The strip is what keeps the two recovery triggers from double-delivering: once the chips
     * hold them, a later re-home of the same spec must not send them again.
     * [mergeRestagedQuotes] covers the other direction — the same excerpts arriving twice.
     */
    private fun restageDroppedQuotes(record: SteerRecord) {
        val quotes = record.spec?.quotes.orEmpty()
        if (quotes.isEmpty()) return
        restageQuotes(quotes)
        val stripped = record.spec?.copy(quotes = emptyList()) ?: return
        records.entries.filter { it.value === record }.forEach { it.setValue(record.copy(spec = stripped)) }
    }

    /**
     * Replaces the chips with the server's still-queued steers, from a reconnect's
     * `resumeState.pendingSteers`.
     *
     * The server's list is authoritative — it knows what was injected while this client was away
     * — so an empty one correctly clears stale chips. In-flight local records are kept: their own
     * POST has not answered yet, and by definition their ids are not in the server's list.
     *
     * A steer the user cancelled is NOT re-seeded even when the server still lists it: the cancel
     * may simply not have been processed yet, and resurrecting the chip here would let the run's
     * end re-home text the user withdrew.
     */
    fun onPendingSteersSynced(steers: List<PendingSteer>) {
        steers.forEach { adoptLocalRecord(it) }
        val reported = steers.mapNotNull { it.toRecordEntry() }
        val reportedIds = reported.map { it.first }.toSet()
        // Drop PENDING records the server no longer lists — they were injected or dropped while
        // this client was away. SENDING records have no server id yet, so they cannot be listed.
        records.entries.removeAll { (id, record) ->
            record.status == SteerRecord.Status.PENDING && id !in reportedIds
        }
        // A steer this client already knows keeps its own record — including the spec it was
        // composed with, which a server report cannot carry. Only genuinely new ones are added.
        // Its interrupt flag is the server's, though (last writer by revision), so a chip re-seeded
        // after a reconnect keeps — or loses — its interrupting look as the server holds it.
        reported.forEach { (id, incoming) ->
            val existing = records[id]
            records[id] = when {
                existing == null -> incoming
                existing.isLive && incoming.preemptRevision >= existing.preemptRevision ->
                    existing.copy(preempt = incoming.preempt, preemptRevision = incoming.preemptRevision)
                else -> existing
            }
        }
        publishChips()
    }

    /**
     * Takes back steers the run accepted but never injected — reported on the `final` frame, the
     * abort ack, and `/chat/status`'s `unrecoveredSteers`.
     *
     * Each may be the last report this client gets, so this is the last chance to keep the words.
     * They become queued follow-ups, because the run they were meant to steer is finished and the
     * user still asked for these things to be said.
     *
     * Steers this client sent keep the spec they were composed with; ones it only learned about
     * here (another device, a reconnect) get a fresh snapshot of the current config.
     *
     * All three reports can carry the SAME steer — a stopped run reports its list on the ack and
     * again on the aborted final — so ids already settled are skipped rather than queued a second
     * time. A steer the user cancelled is skipped for the same reason it is not re-seeded.
     */
    fun reclaim(steers: List<PendingSteer>): Int {
        val queued = reclaimInto(steers, enqueueFollowUp)
        if (steers.isNotEmpty()) claimParkedCopy()
        if (queued > 0) onQueuedAsFollowUp(queued)
        return queued
    }

    /** [enqueueFollowUp] for one steer this client sent, telling the user it went to the queue. */
    private fun queueAsFollowUp(spec: QueuedMessage) {
        enqueueFollowUp(spec)
        onQueuedAsFollowUp(1)
    }

    /** [reclaim] for a stopped run's reports — the abort ack and the aborted final. */
    fun reclaimAborted(steers: List<PendingSteer>) {
        reclaimInto(steers, enqueueParked)
        if (steers.isNotEmpty()) claimParkedCopy()
    }

    /**
     * The server parks every steer a run leaves behind even when a report already delivered it, so
     * each conversion claims that copy once its records are settled, or a later open queues it again.
     * Called after the records are tombstoned (the claim dedupes against them) and before the queue
     * can drain: [reclaim] enqueues first, but its queue cannot drain while the run is still
     * streaming. UNDISPATCHED so the GET is issued before that drain's start POST.
     * Never call it from [reclaimParked], which is the claim itself.
     */
    private fun claimParkedCopy() {
        val conversationId = handle.state.conversationId ?: return
        handle.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            suspendRunCatching { chatRepository.checkStreamStatus(conversationId, ::reclaimParked) }
                .onFailure { Logger.d(it) { "Parked steer claim failed" } }
        }
    }

    private fun reclaimInto(steers: List<PendingSteer>, enqueue: (QueuedMessage) -> Unit): Int {
        if (steers.isEmpty()) return 0
        steers.forEach { adoptLocalRecord(it) }
        val reported = steers.mapNotNull { it.toRecordEntry() }
        if (reported.isEmpty()) return 0
        val queued = reported.sortedBy { it.second.createdAt }
            .count { (id, incoming) -> rehome(id, records[id] ?: incoming, enqueue) }
        evictSettled()
        publishChips()
        return queued
    }

    /**
     * Converts records the run left behind into queued follow-ups when no server report arrives
     * to reclaim them — a stream that dies on an error carries no `pendingSteers`, but the text
     * of every accepted steer is still held here.
     *
     * Only PENDING records convert: a SENDING record's POST has not answered yet and will
     * re-home its own text through the rejection path, so taking it here as well would send the
     * same message twice.
     */
    fun reclaimLocalChips() {
        val rehomed = records.filterValues { it.status == SteerRecord.Status.PENDING && it.turnEpoch == turnEpoch }
            .entries
            .sortedBy { it.value.createdAt }
            .count { (id, record) -> rehome(id, record, enqueueParked) }
        evictSettled()
        publishChips()
        if (rehomed > 0) claimParkedCopy()
    }

    /**
     * Files a server report under the record this client already holds for the same steer.
     *
     * A report is keyed by the server's id, but a steer whose 202 never arrived is recorded here
     * under its local placeholder, and the report names that placeholder only as `clientSteerId`.
     * Missed, the two read as different steers: the POST's error path has already re-homed the
     * words, and the report would re-home them a second time. A settled record leaves a tombstone
     * under the server id; a live one moves to it, taking its spec, so the POST's own continuation
     * finds nothing left to re-home.
     */
    private fun adoptLocalRecord(steer: PendingSteer) {
        val id = steer.steerId?.takeIf { it.isNotBlank() } ?: return
        val localId = steer.clientSteerId?.takeIf { it.isNotBlank() && it != id } ?: return
        if (records.containsKey(id)) return
        val local = records[localId] ?: return
        if (local.isLive) {
            records.remove(localId)
            records[id] = local.copy(
                status = SteerRecord.Status.PENDING,
                preempt = steer.preempt ?: local.preempt,
                preemptRevision = steer.preemptRevision ?: local.preemptRevision,
            )
        } else {
            records[id] = local
        }
    }

    /** Re-homes one steer's text into the follow-up queue, exactly once. Returns true if queued. */
    private fun rehome(id: String, record: SteerRecord, enqueue: (QueuedMessage) -> Unit): Boolean {
        // Already settled: injected, withdrawn, or re-homed by an earlier report.
        if (records[id]?.isLive == false) return false
        records[id] = record.copy(status = SteerRecord.Status.RECLAIMED)
        // A locally-composed steer carries its own spec (and its own quotes). One only the
        // server reported has neither, so the follow-up is built here and the reported excerpts
        // are attached — dropping them is the claim-on-read loss this field exists to prevent.
        val spec = record.spec
            ?: buildFollowUp(record.text)?.copy(quotes = record.reportedQuotes)
            ?: return false
        enqueue(spec)
        return true
    }

    /**
     * Adopts the final frame's `promotedSteers`: steers the run never applied that the server made
     * durable queued turns. Called before [reclaim], so neither it nor a later report can re-home
     * their words; the turns show as the server's own queued rows.
     */
    fun adoptPromoted(promoted: List<PromotedSteer>) {
        if (promoted.isEmpty()) return
        adoptPromotedTurns(
            promoted.map { entry ->
                val steer = entry.receipt.steer
                    ?: QueuedTurnSteer(steerId = entry.steerId, clientSteerId = entry.clientSteerId ?: entry.steerId)
                entry.receipt.copy(steer = steer)
            },
        )
    }

    /**
     * Retires the steer a promoted queued turn names: the server runs its words now. Returns the
     * local id of the queue row they were already re-homed into, if any, so that row can become
     * the server's turn rather than a second send.
     */
    fun claimPromoted(steer: QueuedTurnSteer): String? {
        val ids = listOf(steer.steerId, steer.clientSteerId).filter { it.isNotBlank() }.distinct()
        var rehomedLocalId: String? = null
        var changed = false
        for (id in ids) {
            val record = records[id] ?: continue
            when {
                record.isLive -> {
                    records[id] = record.copy(status = SteerRecord.Status.RECLAIMED)
                    changed = true
                }
                record.status == SteerRecord.Status.RECLAIMED -> rehomedLocalId = rehomedLocalId ?: record.spec?.localId
                else -> Unit
            }
        }
        if (changed) {
            evictSettled()
            publishChips()
        }
        return rehomedLocalId
    }

    /** Withdraws a queued steer. Optimistic — the row goes immediately, the POST just confirms. */
    fun cancel(steerId: String) {
        val record = records[steerId]?.takeIf { it.isLive } ?: return
        // Recorded BEFORE the conversation lookup below: on the no-conversation path the chip is
        // already gone from view, and leaving the withdrawal unrecorded would let the steer's own
        // ack resurrect it.
        records[steerId] = record.copy(status = SteerRecord.Status.CANCELLED)
        publishChips()
        val conversationId = handle.state.conversationId ?: return
        // A SENDING record has no server id to cancel yet — its own ack posts the cancel once the
        // id exists (see acknowledge).
        if (record.status == SteerRecord.Status.PENDING) postCancel(conversationId, steerId)
    }

    private fun postCancel(conversationId: String, steerId: String) {
        handle.scope.launch {
            val result = chatRepository.cancelSteer(SteerCancelRequest(conversationId, steerId))
            if (result is Result.Error) {
                // The steer may still be injected; the applied event and the reply's own content
                // are authoritative either way, so nothing is restored here.
                Logger.d(result.exception) { "Steer cancel failed: ${result.message}" }
            }
        }
    }

    /**
     * A genuinely new turn is starting. Called from the stream manager's `beginStreaming` and
     * `reset` — deliberately NOT from `resumeStream`, which re-enters the SAME turn and whose
     * records must survive so the reconnect's sync frame can rejoin them by server id.
     *
     * PENDING records from that turn are SETTLED here, not re-homed. `endStream` already
     * re-homed them if it was going to; it deliberately does not on a clean `Finalized`, where
     * the frame's own list is authoritative and converting again would double-send a steer whose
     * applied event this client merely missed. Anything still live at this point is unreachable,
     * so settling is the only safe move — re-homing would duplicate.
     *
     * SENDING records are left alone: their POST has not answered yet, and its continuation is
     * what re-homes their text (the epoch stamp is what tells it the turn has moved on).
     */
    fun onTurnBoundary() {
        records.entries
            .filter { it.value.status == SteerRecord.Status.PENDING && it.value.turnEpoch == turnEpoch }
            .forEach { it.setValue(it.value.copy(status = SteerRecord.Status.RECLAIMED)) }
        turnEpoch++
        evictSettled()
        publishChips()
    }

    /**
     * Claims steers the server PARKED when their run ended (it parks every leftover, even one a
     * report already delivered), and holds them instead of firing them. Ids this ViewModel already
     * settled are skipped, so the claim [claimParkedCopy] makes after a conversion queues nothing.
     *
     * Separate from [reclaim] because of where these arrive: `/chat/status` hands them over on
     * conversation OPEN, in a fresh ViewModel whose queue is empty and unpaused — so the ordinary
     * enqueue would auto-drain and send, unprompted, a message the user last saw parked behind a
     * Stop, possibly from a much earlier session. Pausing surfaces it as "Send queued" instead,
     * which is recoverable and never surprises.
     *
     * The claim therefore goes through [enqueueParked], which does NOT kick the drain, and the
     * hold is applied once something is actually queued. Both halves are load-bearing and each
     * defeated the original "claim, then pause": the ordinary enqueue self-drains, so the message
     * was already sent by the time the pause ran; and a queue with nothing in it cannot be paused
     * anyway, so that pause was a no-op regardless. Together they auto-sent a parked steer on
     * conversation open — verified on device, not hypothetical.
     */
    fun reclaimParked(steers: List<PendingSteer>) {
        if (reclaimInto(steers, enqueueParked) > 0) pauseQueue()
    }

    /**
     * Session boundary: stops rendering the current run's chips.
     *
     * This is a DISPLAY boundary, not a memory one. Chips describe one run's injection queue, so
     * carrying them into the next stream would show pending work against a run that never
     * accepted it — but the records behind them are kept, with their specs:
     *
     * - a mid-run reconnect goes through here ([resumeStream] starts a new session), and the sync
     *   frame then re-seeds the same steers by server id. Dropping the records would strand their
     *   specs, and the re-homed message would be rebuilt from whatever the composer holds by then
     *   — the exact failure the specs exist to prevent;
     * - a settled record is the only thing that stops a late ack, or a second server report, from
     *   re-homing text that is already in the reply or already queued;
     * - a SENDING record's POST outlives the boundary and needs its spec to degrade.
     */
    fun clear() {
        evictSettled()
        if (handle.state.steer.pendingSteers.isEmpty()) return
        handle.update { steer = SteerState() }
    }

    /** Marks a record settled without re-homing anything. */
    private fun settle(id: String, status: SteerRecord.Status) {
        records[id] = records[id]?.copy(status = status) ?: return
        evictSettled()
        publishChips()
    }

    /**
     * Bounds the tombstones. Live records are never evicted — a SENDING record's ack and a
     * PENDING record's injection are both still owed — so only settled ones age out, oldest
     * first, well past any plausible in-flight ack or duplicate-report window.
     */
    private fun evictSettled() {
        // A live record from a previous turn is unreachable — nothing will ack, inject or report
        // it — so it is evictable too, or the map grows for the ViewModel's lifetime.
        val settled = records.entries.filter { !it.value.isLive || it.value.turnEpoch != turnEpoch }
        if (settled.size <= MAX_SETTLED_RECORDS) return
        settled.take(settled.size - MAX_SETTLED_RECORDS).forEach { records.remove(it.key) }
    }

    /** Publishes the live records as the rendered chip list. */
    private fun publishChips() {
        val chips = records.entries
            .filter { it.value.isLive && it.value.turnEpoch == turnEpoch }
            .map { (id, record) ->
                PendingSteerChip(
                    steerId = id,
                    text = record.text,
                    status = if (record.status == SteerRecord.Status.SENDING) {
                        SteerChipStatus.SENDING
                    } else {
                        SteerChipStatus.PENDING
                    },
                    createdAt = record.createdAt,
                    isInterrupting = record.preempt,
                    isArming = record.arming,
                )
            }
            .sortedBy { it.createdAt }
        if (handle.state.steer.pendingSteers == chips) return
        handle.update { steer = steer.copy(pendingSteers = chips) }
    }

    /** Server records with no id or no text can be neither cancelled nor replayed; drop them. */
    private fun PendingSteer.toRecordEntry(): Pair<String, SteerRecord>? {
        val id = steerId?.takeIf { it.isNotBlank() } ?: return null
        val body = text?.takeIf { it.isNotBlank() } ?: return null
        return id to SteerRecord(
            text = body,
            createdAt = createdAt ?: Clock.System.now().toEpochMilliseconds(),
            status = SteerRecord.Status.PENDING,
            // No spec — this steer was composed elsewhere, or before a reconnect — but its
            // reported excerpts are claim-on-read, so they are carried until the re-home can
            // put them on the follow-up it builds.
            spec = null,
            reportedQuotes = quotes,
            turnEpoch = turnEpoch,
            preempt = preempt == true,
            preemptRevision = preemptRevision ?: 0,
        )
    }

    private companion object {
        /** Retention for settled records; well past any plausible in-flight ack window. */
        const val MAX_SETTLED_RECORDS = 32
    }
}
