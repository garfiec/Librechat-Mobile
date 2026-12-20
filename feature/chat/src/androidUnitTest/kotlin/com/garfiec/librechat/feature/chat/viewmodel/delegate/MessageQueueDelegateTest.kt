package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.model.endpoint.EndpointDispatch
import com.garfiec.librechat.core.model.queuedturn.QueuedTurnFailure
import com.garfiec.librechat.feature.chat.viewmodel.ChatStateHandle
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.ComparisonState
import com.garfiec.librechat.feature.chat.viewmodel.ComposerSnapshot
import com.garfiec.librechat.feature.chat.viewmodel.ModelChoice
import com.garfiec.librechat.feature.chat.viewmodel.QueueHandle
import com.garfiec.librechat.feature.chat.viewmodel.QueuedEditSession
import com.garfiec.librechat.feature.chat.viewmodel.QueuedMessage
import com.garfiec.librechat.feature.chat.viewmodel.QueuedTurnServerState
import com.garfiec.librechat.feature.chat.viewmodel.SettledQueuedTurn
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import org.junit.Test

/**
 * Behavior tests for [MessageQueueDelegate]: list mutation (enqueue/cancel/reorder/edit),
 * FIFO draining with the pause gate, and snapshot honesty (a spec is unaffected by later
 * state changes because the whole config was captured at queue time).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MessageQueueDelegateTest {

    private val stateFlow = MutableStateFlow(ChatUiState())
    private val scope = TestScope()
    private val stateHandle = ChatStateHandle(stateFlow, scope)

    private val sent = mutableListOf<QueuedMessage>()
    private val awaitSettleFlags = mutableListOf<Boolean>()
    private val droppedCounts = mutableListOf<Int>()
    private val activeAccount = InMemoryActiveAccountProvider(AccountState.Resolved(AccountId("srv:user-1")))
    private val delegate = MessageQueueDelegate(
        handle = QueueHandle(stateHandle),
        activeAccountProvider = activeAccount,
        sendWithSpec = { spec, awaitSettle ->
            sent.add(spec)
            awaitSettleFlags.add(awaitSettle)
        },
        onQueuedDropped = { droppedCounts.add(it) },
    )

    private fun spec(id: String, text: String = id, model: String? = "gpt-4") = QueuedMessage(
        localId = id,
        text = text,
        choice = ModelChoice.Raw("openAI", model),
        dispatch = EndpointDispatch(endpointType = null, key = null, modelDisplayLabel = null),
    )

    private fun serverOwned(
        id: String,
        status: QueuedTurnServerState.Status = QueuedTurnServerState.Status.Queued,
    ) = spec(id).copy(
        server = QueuedTurnServerState(status = status, id = "qt-$id"),
        clientRequestId = "req-$id",
        parentMessageId = "msg-0",
    )

    private fun settle(
        evidence: SettledQueuedTurn.Evidence,
        effectivePredecessorCreatedAt: Long? = null,
    ) {
        stateFlow.value = stateFlow.value.copy(
            queue = stateFlow.value.queue.copy(
                settledQueuedTurns = stateFlow.value.queue.settledQueuedTurns + SettledQueuedTurn(
                    clientRequestId = "req-settled-${stateFlow.value.queue.settledQueuedTurns.size}",
                    evidence = evidence,
                    effectivePredecessorCreatedAt = effectivePredecessorCreatedAt,
                ),
            ),
        )
    }

    private val queue get() = stateFlow.value.messageQueue
    private val paused get() = stateFlow.value.isQueuePaused

    /** Puts the delegate's state into queued-edit mode (an item pulled out into the composer). */
    private fun enterEditMode(original: QueuedMessage = spec("edited")) {
        stateFlow.value = stateFlow.value.copy(
            composer = stateFlow.value.composer.copy(
                editingQueuedItem = QueuedEditSession(
                    original = original,
                    originalIndex = 0,
                    stashed = ComposerSnapshot(text = "", choice = ModelChoice.Raw("openAI", null)),
                ),
            ),
        )
    }

    @Test
    fun `enqueue appends in FIFO order`() {
        delegate.enqueue(spec("a"))
        delegate.enqueue(spec("b"))

        assertThat(queue.map { it.localId }).containsExactly("a", "b").inOrder()
    }

    @Test
    fun `cancel removes the matching item`() {
        delegate.enqueue(spec("a"))
        delegate.enqueue(spec("b"))

        delegate.cancel("a")

        assertThat(queue.map { it.localId }).containsExactly("b")
    }

    @Test
    fun `replace swaps the row in place`() {
        delegate.enqueue(spec("a"))
        delegate.enqueue(spec("b", text = "hello"))
        delegate.enqueue(spec("c"))

        delegate.replace("b", fallbackIndex = 0, item = spec("b", text = "edited"))

        assertThat(queue.map { it.localId }).containsExactly("a", "b", "c").inOrder()
        assertThat(queue[1].text).isEqualTo("edited")
    }

    @Test
    fun `replace inserts at the fallback index when the row has already left`() {
        delegate.enqueue(spec("a"))
        delegate.enqueue(spec("c"))

        delegate.replace("b", fallbackIndex = 1, item = spec("b"))

        assertThat(queue.map { it.localId }).containsExactly("a", "b", "c").inOrder()
    }

    @Test
    fun `replace leaves the pause flag untouched`() {
        delegate.enqueue(spec("a"))
        delegate.pause()

        delegate.replace("a", fallbackIndex = 0, item = spec("a", text = "edited"))

        assertThat(paused).isTrue()
    }

    @Test
    fun `reinsert clamps an out-of-bounds index to the end`() {
        delegate.enqueue(spec("a"))

        delegate.reinsert(index = 9, item = spec("b"))

        assertThat(queue.map { it.localId }).containsExactly("a", "b").inOrder()
    }

    @Test
    fun `clearPauseIfEmpty clears pause only when the queue is empty`() {
        delegate.enqueue(spec("a"))
        delegate.pause()

        // Non-empty paused queue: no-op.
        delegate.clearPauseIfEmpty()
        assertThat(paused).isTrue()

        stateFlow.value = stateFlow.value.copy(queue = stateFlow.value.queue.copy(messageQueue = emptyList()))
        delegate.clearPauseIfEmpty()
        assertThat(paused).isFalse()
    }

    @Test
    fun `reorder moves an item to the new index`() {
        delegate.enqueue(spec("a"))
        delegate.enqueue(spec("b"))
        delegate.enqueue(spec("c"))

        delegate.reorder(fromIndex = 0, toIndex = 2)

        assertThat(queue.map { it.localId }).containsExactly("b", "c", "a").inOrder()
    }

    @Test
    fun `reorder ignores out-of-bounds indices`() {
        delegate.enqueue(spec("a"))

        delegate.reorder(fromIndex = 0, toIndex = 5)

        assertThat(queue.map { it.localId }).containsExactly("a")
    }

    @Test
    fun `drainNext fires the head and removes it from the queue`() {
        delegate.enqueue(spec("a"))
        delegate.enqueue(spec("b"))

        delegate.drainNext()

        assertThat(sent.map { it.localId }).containsExactly("a")
        assertThat(queue.map { it.localId }).containsExactly("b")
    }

    @Test
    fun `drainNext is frozen while a queued item is being edited`() {
        delegate.enqueue(spec("a"))
        enterEditMode()

        delegate.drainNext()

        assertThat(sent).isEmpty()
        assertThat(queue.map { it.localId }).containsExactly("a")
    }

    @Test
    fun `drainNext is a no-op when paused`() {
        delegate.enqueue(spec("a"))
        delegate.pause()

        delegate.drainNext()

        assertThat(sent).isEmpty()
        assertThat(queue.map { it.localId }).containsExactly("a")
    }

    @Test
    fun `a completed lost run lifts the network hold and drains after the reply settles`() {
        delegate.enqueue(spec("a"))
        delegate.pause()

        delegate.resumeAfterCompletedRun(endedGenerationCreatedAt = 42L)

        assertThat(paused).isFalse()
        assertThat(sent.map { it.localId }).containsExactly("a")
        assertThat(awaitSettleFlags).containsExactly(true)
    }

    @Test
    fun `a completed lost run keeps a hold for a refused message`() {
        delegate.enqueue(spec("a"))
        delegate.holdForRefusal("a")

        delegate.resumeAfterCompletedRun(endedGenerationCreatedAt = 42L)

        assertThat(paused).isTrue()
        assertThat(sent).isEmpty()
    }

    @Test
    fun `drainNext holds the queue during Compare setup`() {
        delegate.enqueue(spec("a"))
        stateFlow.value = stateFlow.value.copy(comparisonState = ComparisonState(isSettingUp = true))

        delegate.drainNext()

        assertThat(sent).isEmpty()
        assertThat(queue.map { it.localId }).containsExactly("a")
    }

    private fun setSettingUp(settingUp: Boolean) {
        stateFlow.value = stateFlow.value.copy(comparisonState = ComparisonState(isSettingUp = settingUp))
    }

    @Test
    fun `ending Compare setup drains what it held`() {
        delegate.enqueue(spec("a"))
        setSettingUp(true)
        delegate.drainNext()

        setSettingUp(false)
        delegate.releaseCompareSetupHold()

        assertThat(sent.map { it.localId }).containsExactly("a")
    }

    @Test
    fun `ending Compare setup does not drain alongside an item already on its way`() {
        delegate.enqueue(spec("a"))
        delegate.enqueue(spec("b"))
        delegate.drainNext() // a is popped and waiting on its settle

        setSettingUp(true)
        setSettingUp(false)
        delegate.releaseCompareSetupHold()

        assertThat(sent.map { it.localId }).containsExactly("a")
        assertThat(queue.map { it.localId }).containsExactly("b")
    }

    @Test
    fun `an item refused by Compare setup on its way is drained when setup ends`() {
        setSettingUp(true)
        delegate.requeueRefusedDrain(spec("a"))
        assertThat(queue.map { it.localId }).containsExactly("a")

        setSettingUp(false)
        delegate.releaseCompareSetupHold()

        assertThat(sent.map { it.localId }).containsExactly("a")
    }

    @Test
    fun `drainNext is a no-op on an empty queue`() {
        delegate.drainNext()

        assertThat(sent).isEmpty()
    }

    @Test
    fun `drainNext refuses to send a row the server owns`() {
        // The server has no guard against a turn being enqueued and then also sent the ordinary
        // way, so this refusal is the whole double-send protection.
        delegate.enqueue(serverOwned("a"))

        delegate.drainNext()

        assertThat(sent).isEmpty()
        assertThat(queue.map { it.localId }).containsExactly("a")
    }

    @Test
    fun `a server-owned row anywhere in the queue blocks the whole drain`() {
        // The server admits behind the boundary this run just closed, so a local row firing now
        // races it wherever it sits — the head is not the only thing that matters.
        delegate.enqueue(spec("a"))
        delegate.enqueue(serverOwned("b"))

        delegate.drainNext()

        assertThat(sent).isEmpty()
        assertThat(queue.map { it.localId }).containsExactly("a", "b").inOrder()
    }

    @Test
    fun `a rejected row still blocks the drain`() {
        // A definite rejection proves nothing was committed, but recovery is the user's call —
        // upstream keeps the row server-owned rather than quietly resending it.
        delegate.enqueue(
            serverOwned("a", QueuedTurnServerState.Status.Rejected).let {
                it.copy(server = it.server?.copy(errorCode = "QUEUED_TURN_QUEUE_FULL"))
            },
        )

        delegate.drainNext()

        assertThat(sent).isEmpty()
    }

    @Test
    fun `an admission that consumed this boundary blocks the drain after its row is gone`() {
        // The race the settled store exists for: the poll removes an admitted row, then the run's
        // own Final arrives. With only the `server != null` test, the legacy follow-up behind it
        // would drain into a turn the server has already started.
        delegate.enqueue(spec("a"))
        settle(SettledQueuedTurn.Evidence.Admitted, effectivePredecessorCreatedAt = 100L)

        delegate.drainNext(endedGenerationCreatedAt = 100L)

        assertThat(sent).isEmpty()
        assertThat(queue.map { it.localId }).containsExactly("a")
    }

    @Test
    fun `one admission fences one boundary`() {
        // Same epoch twice — a re-delivered run end must not keep the queue frozen for ever on
        // evidence that was already spent. The second pass drains.
        delegate.enqueue(spec("a"))
        settle(SettledQueuedTurn.Evidence.Admitted, effectivePredecessorCreatedAt = 100L)
        delegate.drainNext(endedGenerationCreatedAt = 100L)
        assertThat(sent).isEmpty()

        delegate.drainNext(endedGenerationCreatedAt = 100L)

        assertThat(sent.map { it.localId }).containsExactly("a")
    }

    @Test
    fun `a spent admission does not fence a later run's boundary`() {
        delegate.enqueue(spec("a"))
        settle(SettledQueuedTurn.Evidence.Admitted, effectivePredecessorCreatedAt = 100L)
        delegate.drainNext(endedGenerationCreatedAt = 100L)

        // The admitted turn's OWN run now ends under a new epoch.
        delegate.drainNext(endedGenerationCreatedAt = 200L)

        assertThat(sent.map { it.localId }).containsExactly("a")
    }

    @Test
    fun `a run end during Compare setup still retires its admission`() {
        delegate.enqueue(spec("a"))
        settle(SettledQueuedTurn.Evidence.Admitted, effectivePredecessorCreatedAt = 100L)
        setSettingUp(true)
        delegate.drainNext(endedGenerationCreatedAt = 100L)
        setSettingUp(false)
        delegate.releaseCompareSetupHold()
        assertThat(sent).isEmpty()

        // "Send queued" later is not blocked by an admission that was never retired.
        delegate.drainNext()

        assertThat(sent.map { it.localId }).containsExactly("a")
    }

    @Test
    fun `a drain held by Compare setup is released under its run's epoch`() {
        // An admission for another boundary blocks only an epoch-less drain.
        delegate.enqueue(spec("a"))
        settle(SettledQueuedTurn.Evidence.Admitted, effectivePredecessorCreatedAt = 999L)
        setSettingUp(true)
        delegate.drainNext(endedGenerationCreatedAt = 100L)

        setSettingUp(false)
        delegate.releaseCompareSetupHold()

        assertThat(sent.map { it.localId }).containsExactly("a")
    }

    @Test
    fun `an item refused on its way is re-drained under the run end that sent it`() {
        // Popped by run end 100, then refused by a setup that opened during its settle wait.
        delegate.enqueue(spec("a"))
        settle(SettledQueuedTurn.Evidence.Admitted, effectivePredecessorCreatedAt = 999L)
        delegate.drainNext(endedGenerationCreatedAt = 100L)
        setSettingUp(true)
        delegate.requeueRefusedDrain(sent.removeAt(0))

        setSettingUp(false)
        delegate.releaseCompareSetupHold()

        assertThat(sent.map { it.localId }).containsExactly("a")
    }

    @Test
    fun `a drain held at a run end still waits for the reply to settle`() {
        delegate.enqueue(spec("a"))
        setSettingUp(true)
        delegate.drainNext(endedGenerationCreatedAt = 100L)

        setSettingUp(false)
        val owed = delegate.releaseCompareSetupHold()

        assertThat(owed).isTrue()
        assertThat(awaitSettleFlags).containsExactly(true)
    }

    @Test
    fun `a cleared setup hold drains nothing later`() {
        delegate.enqueue(spec("a"))
        setSettingUp(true)
        delegate.drainNext()
        delegate.clearCompareSetupHold()

        setSettingUp(false)
        delegate.releaseCompareSetupHold()

        assertThat(sent).isEmpty()
    }

    @Test
    fun `an admission for a different boundary does not block`() {
        delegate.enqueue(spec("a"))
        settle(SettledQueuedTurn.Evidence.Admitted, effectivePredecessorCreatedAt = 999L)

        delegate.drainNext(endedGenerationCreatedAt = 100L)

        assertThat(sent.map { it.localId }).containsExactly("a")
    }

    @Test
    fun `an admission whose boundary the server has not reported does not block`() {
        // AdmittedPendingBoundary cannot fence anything — there is no epoch to match, and
        // blocking on it would wedge the queue on evidence that may never be completed.
        delegate.enqueue(spec("a"))
        settle(SettledQueuedTurn.Evidence.AdmittedPendingBoundary)

        delegate.drainNext(endedGenerationCreatedAt = 100L)

        assertThat(sent.map { it.localId }).containsExactly("a")
    }

    @Test
    fun `a legacy queue still drains`() {
        delegate.enqueue(spec("a"))

        delegate.drainNext()

        assertThat(sent.map { it.localId }).containsExactly("a")
    }

    @Test
    fun `pause is a no-op when the queue is empty`() {
        delegate.pause()

        assertThat(paused).isFalse()
    }

    @Test
    fun `resume lifts the pause and drains the head`() {
        delegate.enqueue(spec("a"))
        delegate.pause()
        assertThat(paused).isTrue()

        delegate.resume()

        assertThat(paused).isFalse()
        assertThat(sent.map { it.localId }).containsExactly("a")
        // Resume skips the settle-wait — the reply already landed while paused.
        assertThat(awaitSettleFlags).containsExactly(false)
    }

    @Test
    fun `an unconfirmed row neither holds the pause nor goes out with the rest`() {
        delegate.enqueue(
            serverOwned("a", QueuedTurnServerState.Status.Rejected).let {
                it.copy(server = it.server?.copy(errorCode = QueuedTurnFailure.ADMISSION_UNCONFIRMED))
            },
        )
        delegate.enqueue(spec("b"))
        delegate.pause()

        delegate.resume()

        assertThat(paused).isFalse()
        assertThat(stateFlow.value.error).isNull()
        assertThat(sent.map { it.localId }).containsExactly("b")
        assertThat(queue.map { it.localId }).containsExactly("a")
    }

    @Test
    fun `auto-drain after Final requests the settle-wait`() {
        delegate.enqueue(spec("a"))

        delegate.drainNext()

        assertThat(awaitSettleFlags).containsExactly(true)
    }

    @Test
    fun `cancelling the last paused item clears the pause`() {
        delegate.enqueue(spec("a"))
        delegate.pause()

        delegate.cancel("a")

        assertThat(queue).isEmpty()
        assertThat(paused).isFalse()
    }

    @Test
    fun `drained spec retains its queue-time config after state changes`() {
        delegate.enqueue(spec("a", model = "gpt-4"))
        // Mutate live state after queueing — must not retro-edit the queued snapshot.
        stateFlow.value = stateFlow.value.copy(
            selection = stateFlow.value.selection.copy(choice = ModelChoice.Raw("anthropic", "claude")),
        )

        delegate.drainNext()

        assertThat(sent.single().model).isEqualTo("gpt-4")
        assertThat(sent.single().endpoint).isEqualTo("openAI")
    }

    @Test
    fun `drainNext drops items composed under a now-inactive account and signals the count`() {
        // Two items queued under account A, one under the live account. The user switched to the live
        // account (srv:user-1) since queueing the A items.
        delegate.enqueue(spec("a1").copy(accountId = "srv:user-A"))
        delegate.enqueue(spec("a2").copy(accountId = "srv:user-A"))
        delegate.enqueue(spec("live").copy(accountId = "srv:user-1"))

        delegate.drainNext(awaitSettle = false)

        // The two foreign items are purged (never sent); the live item drains normally.
        assertThat(sent.map { it.localId }).containsExactly("live")
        assertThat(queue).isEmpty()
        assertThat(droppedCounts).containsExactly(2)
    }

    @Test
    fun `drainNext sends items with a null accountId (pre-multi-account) without dropping`() {
        delegate.enqueue(spec("a")) // spec() leaves accountId null

        delegate.drainNext(awaitSettle = false)

        assertThat(sent.map { it.localId }).containsExactly("a")
        assertThat(droppedCounts).isEmpty()
    }

    @Test
    fun `drainNext leaves foreign items untouched (no purge, no signal) while paused`() {
        // A foreign item on a paused queue: the pause is the user parking the queue, so drainNext must
        // not mutate it or fire the "discarded" snackbar. The purge happens later, on resume.
        delegate.enqueue(spec("a").copy(accountId = "srv:user-A"))
        delegate.pause()

        delegate.drainNext()

        assertThat(sent).isEmpty()
        assertThat(queue.map { it.localId }).containsExactly("a")
        assertThat(droppedCounts).isEmpty()
    }

    @Test
    fun `drainNext keeps stamped items when the active account is unresolved`() {
        // A null current account (Warming / logged-out) is "identity not yet known", not "account B".
        // Treating every stamped item as foreign then would wipe the whole queue for no real mismatch.
        val warming = InMemoryActiveAccountProvider(AccountState.Warming)
        val warmingSent = mutableListOf<QueuedMessage>()
        val warmingDropped = mutableListOf<Int>()
        val warmingDelegate = MessageQueueDelegate(
            handle = QueueHandle(stateHandle),
            activeAccountProvider = warming,
            sendWithSpec = { spec, _ -> warmingSent.add(spec) },
            onQueuedDropped = { warmingDropped.add(it) },
        )
        warmingDelegate.enqueue(spec("a").copy(accountId = "srv:user-A"))

        warmingDelegate.drainNext(awaitSettle = false)

        assertThat(warmingSent.map { it.localId }).containsExactly("a")
        assertThat(warmingDropped).isEmpty()
    }
}
