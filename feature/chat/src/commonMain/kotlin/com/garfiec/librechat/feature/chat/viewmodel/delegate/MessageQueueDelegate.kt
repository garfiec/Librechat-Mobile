package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.feature.chat.viewmodel.ChatNotice
import com.garfiec.librechat.feature.chat.viewmodel.QueueHandle
import com.garfiec.librechat.feature.chat.viewmodel.QueuedMessage
import com.garfiec.librechat.feature.chat.viewmodel.QueuedTurnServerState
import com.garfiec.librechat.feature.chat.viewmodel.SettledQueuedTurn
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Owns the in-memory FIFO queue of follow-up messages the user staged while a reply was
 * streaming. Holds only the list + pause flag in its [QueueHandle]; the actual send is
 * delegated back to `ChatViewModel` via [sendWithSpec] so all the request-build / optimistic-
 * insert / lineage logic stays in one place.
 *
 * Draining is driven by the stream lifecycle: a successful `Final` calls [drainNext]; a Stop
 * or stream-error calls [pause] so nothing auto-fires until the user taps "Send queued"
 * ([resume]). The queue is never persisted — it lives and dies with the ViewModel.
 */
class MessageQueueDelegate(
    private val handle: QueueHandle,
    private val activeAccountProvider: ActiveAccountProvider,
    /** Fires one queued message. Set by `ChatViewModel` to `doSendWithSpec` (wrapped in the
     *  send-ready gate). Recomputes lineage live; only config comes from the spec. [awaitSettle]
     *  is true for the auto-drain after a Final (wait for the async reload to land the reply in
     *  the tree) and false for an explicit resume (the reply has already settled). */
    private val sendWithSpec: (spec: QueuedMessage, awaitSettle: Boolean) -> Unit,
    /** Called with the number of queued items dropped because they belonged to a now-inactive
     *  account (a switch happened since queueing). Set by `ChatViewModel` to surface a snackbar so a
     *  silently-discarded follow-up leaves a user-visible trail. */
    private val onQueuedDropped: (count: Int) -> Unit,
    /**
     * Renews the upload-window hold on file ids waiting in the queue (v0.8.8
     * `POST /api/files/usage`). Best-effort; a server without the route ignores it. Suspends
     * until the request settles so [startHoldRenewal]'s loop can be its own overlap guard.
     */
    private val markFilesUsed: suspend (List<String>) -> Unit = {},
    /** Whether `POST /api/files/usage` is worth calling. Asked before the heartbeat starts AND
     *  before each renewal: [markFilesUsed] already no-ops without the route, but the loop would
     *  otherwise wake every 30 minutes for the ViewModel's whole life to call something that does
     *  nothing. Re-asked because the answer can flip once — on a server the version gate cannot
     *  place, the first touch is a probe and its 404 is what settles this. */
    private val holdRenewalSupported: () -> Boolean = { true },
    /** Clock the renewal heartbeat measures elapsed time with. Injected so a test can drive it
     *  in step with the virtual scheduler — production always uses the monotonic default. */
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {

    private var holdRenewalJob: Job? = null

    /**
     * Compare setup held a drain back (at [drainNext], or refused an item already on its way), so
     * the setup's end owes one re-drain. Only a held drain is owed: an item already popped and
     * waiting on its settle is still in flight, and re-draining for it would send the next item
     * alongside it.
     */
    private var heldForCompareSetup = false

    /** The ended run's epoch a held drain carried, replayed by [releaseCompareSetupHold]. */
    private var heldEpoch: Long? = null

    /** The epoch of the drain whose item is on its way, for a refusal that puts it back. */
    private var inFlightEpoch: Long? = null
    private var lastRenewedAt: TimeMark = timeSource.markNow()

    fun enqueue(spec: QueuedMessage) {
        handle.update { queue = queue.copy(messageQueue = queue.messageQueue + spec) }
        // A queued message can outlive the upload window it was composed in — a long run, a
        // human-review pause, a queue the user leaves paused — and its attachments get reaped
        // out from under it. Touching them at queue time is the whole reason the route exists.
        val fileIds = spec.attachments.mapNotNull { it.fileId }
        if (fileIds.isEmpty()) return
        handle.scope.launch { markFilesUsed(fileIds) }
        startHoldRenewal()
    }

    /**
     * Starts the hold-renewal heartbeat (upstream #14470 / `useQueueDrain`'s 30-minute tick).
     *
     * `POST /api/files/usage` stopped being a permanent release: it now takes a *bounded* hold,
     * `expiresAt = max(expiresAt, min(now + renewMs, createdAt + maxLifetimeMs))` with
     * `renewMs = 24 h + approvalTtl`. A client that touches once and stops therefore lapses one
     * `renewMs` after that touch, so [enqueue]'s single touch is no longer the whole story for a
     * queue the user leaves parked.
     *
     * **Lives only as long as there is something to hold.** Started by [enqueue] and [reinsert]
     * whenever an item with uploaded attachments joins the queue, and returns as soon as a tick
     * finds no file ids left — or finds the route ruled out — a later add starts a fresh loop. Upstream heartbeats "while anything is queued" for the
     * same reason, and it keeps an idle chat from parking a coroutine that can never have work.
     *
     * **The loop delays first and renews second, deliberately.** Renewing at the top would fire
     * an unspaced request on every cold start, and a kill/relaunch cycle would turn that into a
     * burst against a route that now meters per user (`FILE_USAGE_USER_MAX` 120 / 15 min) and
     * logs a scored `FILE_UPLOAD_LIMIT` violation on a breach. Delaying first means a fresh
     * process is silent for a full interval, and the first tick is the earliest possible request.
     *
     * **Explicitly a no-op once this ViewModel or the process is gone.** The loop runs on the
     * ViewModel's scope and the queue is never persisted, so when either dies there is nothing
     * left to protect — the same reasoning upstream applies to an abandoned browser tab. Note
     * the platforms differ in how soon that happens: iOS suspends a backgrounded app quickly,
     * while Android only freezes cached processes from API 34+ and this app is `minSdk 26`, so
     * on Android 8–13 a backgrounded process keeps ticking. That is the direction that costs
     * nothing (a live queue keeps being protected), so it needs no extra handling.
     *
     * Idempotent — a second call while the loop is live is ignored.
     */
    private fun startHoldRenewal() {
        if (holdRenewalJob?.isActive == true) return
        if (!holdRenewalSupported()) return
        // Everything queued right now was just touched by the enqueue that got us here (the loop
        // only starts from an idle state), so the interval genuinely starts at this instant.
        lastRenewedAt = timeSource.markNow()
        holdRenewalJob = handle.scope.launch {
            while (isActive) {
                // `delay` is a scheduling hint, not a measurement: Android's Main dispatcher
                // schedules on the monotonic uptime clock and iOS's on wall time, so neither
                // return is proof that the interval actually elapsed. The monotonic mark below
                // is the authority; `delay` only decides when to come back and look.
                delay((RENEW_INTERVAL - lastRenewedAt.elapsedNow()).coerceAtLeast(MIN_TICK))
                if (lastRenewedAt.elapsedNow() < RENEW_INTERVAL) continue
                // The loop can outlive the answer that started it: an unplaceable server is
                // touched once on the chance it has the route, and that touch's 404 is what turns
                // support off. Stop on the first tick after that, rather than ticking for the
                // ViewModel's whole life against a route this server has already refused.
                if (!holdRenewalSupported()) return@launch
                val fileIds = queuedFileIds()
                // The queue drained (or nothing left in it carries an upload): stop rather than
                // spin, and let the next enqueue start a fresh loop.
                if (fileIds.isEmpty()) return@launch
                // A single sequential loop that AWAITS the renewal is the overlap guard: the
                // next delay does not even start until this request settles, so a slow tick
                // cannot be joined by the one behind it.
                markFilesUsed(fileIds)
                // Marked after the call, so the interval measures quiet time between requests —
                // a renewal that takes longer than the interval is not immediately followed by
                // another one.
                lastRenewedAt = timeSource.markNow()
            }
        }
    }

    /**
     * Every file id currently held for the queue, deduped. A plain read of the live queue rather
     * than a set the loop is keyed on: restarting the ticker whenever the id set changes would
     * let ordinary queue edits thrash it, and the cost of renewing an id that was just drained
     * is one wasted entry in a batch the repository chunks at ten anyway.
     */
    private fun queuedFileIds(): List<String> =
        handle.state.messageQueue.flatMap { spec -> spec.attachments.mapNotNull { it.fileId } }
            .distinct()

    /**
     * A committed queued edit: swaps the row [localId] for [item] in place, or inserts [item] at
     * [fallbackIndex] when the row has already left (a withdrawal's receipt retires it before the
     * edit is offered back). Does not touch the pause flag.
     */
    fun replace(localId: String, fallbackIndex: Int, item: QueuedMessage) {
        val present = handle.state.messageQueue.any { it.localId == localId }
        if (!present) {
            reinsert(fallbackIndex, item)
            return
        }
        handle.update {
            queue = queue.copy(messageQueue = queue.messageQueue.map { if (it.localId == localId) item else it })
        }
        if (item.attachments.any { it.fileId != null }) startHoldRenewal()
    }

    /**
     * Re-inserts an item at [index] (clamped to the current bounds) — how a refused drain puts its
     * item back at the head, and how a committed edit returns when its row has already left.
     *
     * Restarts the heartbeat, because none of those paths go through [enqueue]. The loop exits as
     * soon as a tick finds an empty queue, so a drain that empties the queue and is then refused
     * would put an attachment back with no ticker and no enqueue-time touch — exactly the
     * untouched-queue lapse the renewal exists to prevent. Idempotent while a loop is live.
     */
    fun reinsert(index: Int, item: QueuedMessage) {
        handle.update {
            val clamped = index.coerceIn(0, queue.messageQueue.size)
            queue = queue.copy(messageQueue = queue.messageQueue.toMutableList().apply { add(clamped, item) })
        }
        if (item.attachments.any { it.fileId != null }) startHoldRenewal()
    }

    /**
     * Puts back a drained item the send gate refused. When the refusal was Compare setup, the
     * setup's end re-drains it ([releaseCompareSetupHold]).
     */
    fun requeueRefusedDrain(item: QueuedMessage) {
        reinsert(0, item)
        if (!handle.state.canStartRun) {
            heldForCompareSetup = true
            // The refused item was popped by a run end; the re-drain is judged as that run end.
            heldEpoch = inFlightEpoch ?: heldEpoch
        }
    }

    /** Forgets a setup hold without draining: the state it belonged to was reset (a new chat). */
    fun clearCompareSetupHold() {
        heldForCompareSetup = false
        heldEpoch = null
    }

    /**
     * Compare setup ended: resumes a drain it held back. Returns whether a held follow-up is on its
     * way (false when setup held nothing, or the user has since cancelled what it held).
     */
    fun releaseCompareSetupHold(): Boolean {
        if (!heldForCompareSetup) return false
        heldForCompareSetup = false
        val epoch = heldEpoch
        heldEpoch = null
        val owed = handle.state.messageQueue.isNotEmpty()
        // A run in progress drains at its own end. A hold taken at a run end keeps that drain's wait
        // for the reply to settle, so the follow-up chains onto the finished reply; it returns at
        // once when the reply has already landed.
        if (!handle.state.isStreaming) drainNext(awaitSettle = epoch != null, endedGenerationCreatedAt = epoch)
        return owed
    }

    /** Clears a now-meaningless pause when the queue is empty (e.g. an edit was committed empty,
     *  deleting the last item). */
    fun clearPauseIfEmpty() {
        handle.update { if (queue.messageQueue.isEmpty()) queue = queue.copy(isQueuePaused = false, refusedLocalIds = emptySet()) }
    }

    fun cancel(localId: String) {
        handle.update {
            val next = queue.messageQueue.filterNot { it.localId == localId }
            // Clearing the last item while paused lifts the (now meaningless) pause.
            val paused = queue.isQueuePaused && next.isNotEmpty()
            queue = queue.copy(
                messageQueue = next,
                isQueuePaused = paused,
                refusedLocalIds = if (paused) queue.refusedLocalIds - localId else emptySet(),
            )
        }
    }

    fun reorder(fromIndex: Int, toIndex: Int) {
        handle.update {
            val list = queue.messageQueue
            if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) {
                return@update
            }
            val mutable = list.toMutableList()
            mutable.add(toIndex, mutable.removeAt(fromIndex))
            queue = queue.copy(messageQueue = mutable)
        }
    }

    /** A turn this client started is the newest one now, so the server's reply no longer parents a drain. */
    fun clearServerReply() {
        if (handle.state.queue.serverReply == null) return
        handle.update { queue = queue.copy(serverReply = null) }
    }

    /** Holds the queue after a Stop / stream-error. No-op when nothing is queued. */
    fun pause() {
        if (handle.state.messageQueue.isEmpty()) return
        handle.update { queue = queue.copy(isQueuePaused = true) }
    }

    /**
     * Holds the queue on the queued message [localId], which the server refused, and records that
     * this is why. Never drained on its own: a retry would only be refused again (see
     * `SteeringDelegate.holdRefused`). The user decides.
     */
    fun holdForRefusal(localId: String) {
        if (handle.state.messageQueue.isEmpty()) return
        handle.update { queue = queue.copy(isQueuePaused = true, refusedLocalIds = queue.refusedLocalIds + localId) }
    }

    /**
     * User tapped "Send queued": lift the pause and start draining. The reply already settled
     * while paused, so no settle-wait is needed.
     *
     * A row the server refused is released to the local drain first. The server will never run
     * it — a stopped run dead-claims every turn queued behind it, asking the user to review it —
     * and this tap is that review; left server-owned it would block the drain for good. Only a row
     * with no id: one the server still lists must be withdrawn there first, which the caller does.
     *
     * A row the server still holds keeps the queue paused rather than dropping the control: the
     * drain refuses to send around it, and once the pause is lifted nothing else offers the user a
     * way to send what is behind it.
     */
    fun resume() {
        handle.update {
            val released = queue.messageQueue.map { item ->
                if (item.server?.status != QueuedTurnServerState.Status.Rejected || item.server?.id != null) {
                    item
                } else {
                    item.copy(
                        server = null,
                        clientRequestId = null,
                        parentMessageId = null,
                        expectedPredecessorCreatedAt = null,
                    )
                }
            }
            queue = queue.copy(
                messageQueue = released,
                isQueuePaused = released.any { it.holdsServerTurn },
                // The tap is the user's decision to retry; a hold that remains is the server's.
                refusedLocalIds = emptySet(),
            )
        }
        // Said rather than swallowed: the control is still there, and a tap that visibly does
        // nothing reads as a broken button.
        if (handle.state.isQueuePaused) handle.setError(ChatNotice.QUEUE_SERVER_HOLDS.marker())
        drainNext(awaitSettle = false)
    }

    /**
     * A run whose stream this client lost finished cleanly, by the server's terminal outcome: lifts
     * the hold the lost stream put on the queue and drains as that run's Final would have. A hold
     * for a message the server refused stays for the user.
     */
    fun resumeAfterCompletedRun(endedGenerationCreatedAt: Long) {
        if (handle.state.queue.refusedLocalIds.isNotEmpty()) return
        if (handle.state.isQueuePaused) handle.update { queue = queue.copy(isQueuePaused = false) }
        drainNext(endedGenerationCreatedAt = endedGenerationCreatedAt)
    }

    /**
     * Pops and fires the head of the queue. No-op when empty or paused. Called from the stream's
     * `Final` handler (by then `isStreaming` is already false, so firing the next send respects
     * the load-bearing "no Room write while streaming" invariant). [awaitSettle] defers the send
     * until the just-finished reply has landed in the tree (see [sendWithSpec]).
     */
    fun drainNext(awaitSettle: Boolean = true, endedGenerationCreatedAt: Long? = null) {
        // Freeze the queue while a queued item is being edited: draining now could send the item
        // the user is still changing.
        // The edit's commit/cancel re-kicks draining once it completes.
        if (handle.state.isEditingQueued) return
        // A paused queue must not be mutated: leave every item (foreign ones included) in place until
        // the user resumes, which re-enters here with the pause lifted and runs the purge below. Guard
        // before the purge so a stray drain trigger can't silently drop items — and fire a snackbar —
        // on a queue the user has deliberately parked.
        if (handle.state.isQueuePaused) return
        // Purge items composed under a different account (the user switched accounts since queueing).
        // Sending one would POST account A's content to account B's server under B's bearer — a
        // content-to-wrong-server leak the same-owner reframe does not excuse. Surface a count so the
        // discard isn't silent. Only purge when the active account is resolved: a null current means the
        // identity is still unresolved (cold-start warm-up / logged-out), not "some other account", so
        // dropping every stamped item then would wipe the queue for no real mismatch. Items with no
        // accountId (pre-multi-account / tests) match any account.
        val current = activeAccountProvider.currentAccountId()?.value
        if (current != null) {
            val foreign = handle.state.messageQueue.count { it.accountId != null && it.accountId != current }
            if (foreign > 0) {
                handle.update {
                    queue = queue.copy(messageQueue = queue.messageQueue.filter { it.accountId == null || it.accountId == current })
                }
                onQueuedDropped(foreign)
            }
        }
        // An admission that consumed THIS run's boundary already owns the successor, even though
        // its row has left the queue — the reconcile poll drops an admitted row as soon as it
        // sees one, and the run's own Final arrives moments later. Without this, that Final finds
        // no server-owned row, drains the legacy follow-up behind it, and the conversation gets
        // two turns. The evidence is consumed here so one admission fences one boundary, not
        // every later run end as well.
        if (consumeAdmittedBoundary(endedGenerationCreatedAt)) return
        // Compare setup has no second model yet: hold the queue until it starts (both models) or is
        // cancelled (the chat's model). After the boundary consume, so a run end's admission is
        // still retired; the held drain keeps that run's epoch, so the re-drain at setup's end is
        // judged as this run end rather than as an epoch-less "Send queued".
        if (!handle.state.canStartRun) {
            heldForCompareSetup = true
            heldEpoch = endedGenerationCreatedAt ?: heldEpoch
            return
        }
        // "Send queued" and the idle re-drain arrive with no boundary epoch, so the match above is
        // a no-op for them and the evidence — whose row has already left the queue, which is why
        // the server-owned check below cannot stand in for it — would never be consulted at all.
        // With nothing to match against, any admission still owed a successor has to block.
        //
        // Blocked WITHOUT consuming: only the epoch-matched consume retires an admission, and
        // burning it here would leave the run end it was actually holding unfenced. An admission
        // anchored to a DIFFERENT boundary is deliberately still blocking on this path — the
        // caller cannot say which run just ended, so it cannot say the two are unrelated either.
        if (endedGenerationCreatedAt == null &&
            handle.state.settledQueuedTurns.any { it.ownsUnstartedSuccessor }
        ) {
            return
        }
        if (handle.state.messageQueue.any { it.holdsServerTurn }) return
        // A server-owned row means the BACKEND owns the next fresh-turn admission, and there is no
        // server-side guard against this client also sending it — the admission check is gated on
        // a flag an ordinary send never sets. This refusal is the only thing standing between an
        // enqueued turn and the same words being submitted twice.
        //
        // Any row, not just the head: the server admits behind the boundary this run just closed,
        // so anything local firing now races it regardless of where it sits in the list. That
        // includes a `Rejected` row, which is never auto-recovered — it is held for the user.
        // An unconfirmed row stays for the user to remove; it is never sent and never blocks.
        val head = handle.state.messageQueue.firstOrNull { it.server == null } ?: return
        handle.update { queue = queue.copy(messageQueue = queue.messageQueue.filterNot { it.localId == head.localId }) }
        inFlightEpoch = endedGenerationCreatedAt
        // Re-stamped on every drain, so a refused item put back never carries an older reply.
        sendWithSpec(head.copy(drainParentMessageId = handle.state.queue.serverReply?.messageId), awaitSettle)
    }

    /**
     * Retires every admission whose successor the run at [runCreatedAt] has already overtaken.
     *
     * The ordinary way an admission is spent is the epoch match below, on its predecessor run's
     * `Final`. A run that ends client-side WITHOUT one — a stream error nobody resumed — leaves
     * the evidence armed for the ViewModel's life, and the paths with no epoch to match then
     * refuse forever: "Send queued" becomes a dead button with nothing on screen to say why.
     *
     * Attaching to a server-started run is proof those boundaries are behind us, because the
     * server only starts one when the previous turn has finished. Strictly `<`: an admission
     * anchored to the run now streaming is owed a successor AFTER it, and retiring that one would
     * unfence the very boundary it exists for.
     *
     * A successor that finished while the client was away is proved the same way by the inactive
     * status's `terminalOutcome` epoch (0.8.10-rc1). An inactive status without one proves nothing:
     * the server can hold an admitted turn it has not started yet, and retiring then is how the same
     * words get sent twice.
     */
    fun retireAdmissionsBefore(runCreatedAt: Long) {
        fun SettledQueuedTurn.isOvertaken(): Boolean = ownsUnstartedSuccessor && overtakenBy(runCreatedAt)
        if (handle.state.settledQueuedTurns.none { it.isOvertaken() }) return
        handle.update {
            queue = queue.copy(
                settledQueuedTurns = queue.settledQueuedTurns.map {
                    if (it.isOvertaken()) it.copy(boundaryConsumed = true) else it
                },
            )
        }
    }

    /**
     * Marks the admission that consumed [endedGenerationCreatedAt] and reports whether one did.
     *
     * Matched on the boundary rather than on "is there any admitted turn": a queue can hold
     * several, and each admission fences exactly the one run end whose epoch it consumed. A root
     * admission consumed no boundary at all, so it can never match.
     */
    private fun consumeAdmittedBoundary(endedGenerationCreatedAt: Long?): Boolean {
        if (endedGenerationCreatedAt == null) return false
        fun SettledQueuedTurn.consumesBoundary(): Boolean =
            ownsUnstartedSuccessor && consumes(endedGenerationCreatedAt)
        // The verdict is read here, on the Main-confined state this delegate shares with the
        // reconcile poll; the WRITE below re-derives from the block's own copy rather than
        // writing back a list captured out here. `handle.update` is a compare-and-set retry, so a
        // captured copy would overwrite whatever the poll recorded between this read and the
        // commit — and would do it again on every retry pass.
        if (handle.state.settledQueuedTurns.none { it.consumesBoundary() }) return false
        handle.update {
            // Re-matched per invocation: a retry restarts from the newer list, where a different
            // row may now be the first match — or none may match at all, which writes nothing.
            val index = queue.settledQueuedTurns.indexOfFirst { it.consumesBoundary() }
            if (index >= 0) {
                queue = queue.copy(
                    settledQueuedTurns = queue.settledQueuedTurns.mapIndexed { i, turn ->
                        // Exactly one admission fences one run end.
                        if (i == index) turn.copy(boundaryConsumed = true) else turn
                    },
                )
            }
        }
        return true
    }

    private companion object {
        /** Matches upstream's `useQueueDrain` heartbeat. Anything under ~12 h clears the
         *  server's unconditional 24 h hold floor; 30 min leaves headroom if a deployment ever
         *  shortens it, and at one tick per 30 min the 15-minute rate window sees at most one
         *  tick — times `ceil(ids / 10)` batches, so ~1,200 queued ids would be needed to
         *  approach the 120-request limit. The repository's ten-per-call chunking is what makes
         *  that arithmetic hold; do not raise it. */
        val RENEW_INTERVAL = 30.minutes

        /** Floor on a single sleep so a monotonic clock that fails to advance cannot spin the
         *  loop. Only reachable when the computed remainder is non-positive; no request is
         *  issued on such a pass, because the elapsed check runs first. */
        val MIN_TICK = 1.minutes
    }
}

/**
 * An admission whose successor this client has not yet let run. Both the boundary-matched fence
 * and the blanket refusal read it, so neither can drift onto its own idea of live evidence.
 *
 * A root admission never reaches here: it consumed no boundary, so [QueuedTurnDelegate] does not
 * retain it in the first place.
 */
/**
 * A row the server still owns. One whose admission the server could not confirm is dead there: it
 * neither holds the queue nor runs, so the rows behind it are the local drain's.
 */
private val QueuedMessage.holdsServerTurn: Boolean
    get() = server != null && server?.isAdmissionUnconfirmed != true

private val SettledQueuedTurn.ownsUnstartedSuccessor: Boolean
    get() = evidence == SettledQueuedTurn.Evidence.Admitted && !boundaryConsumed
