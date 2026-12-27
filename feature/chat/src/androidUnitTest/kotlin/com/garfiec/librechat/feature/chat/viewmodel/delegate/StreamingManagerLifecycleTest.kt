package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.network.ConnectivityObserver
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ChatRepository
import com.garfiec.librechat.core.model.CreatedTurn
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.PendingSteer
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.TitleStreamEvent
import com.garfiec.librechat.core.model.error.StreamErrorType
import com.garfiec.librechat.core.model.response.ChatAbortResponse
import com.garfiec.librechat.core.model.response.ChatStatusResponse
import com.garfiec.librechat.core.model.response.TerminalOutcome
import com.garfiec.librechat.feature.chat.util.AbortFrameFixtures
import com.garfiec.librechat.feature.chat.util.AttachedRun
import com.garfiec.librechat.feature.chat.util.buildActiveMessagePath
import com.garfiec.librechat.feature.chat.viewmodel.ChatStateHandle
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.ConversationMetaState
import com.garfiec.librechat.feature.chat.viewmodel.MessagesState
import com.garfiec.librechat.feature.chat.viewmodel.StreamingHandle
import com.google.common.truth.Truth.assertThat
import io.mockk.MockKAnswerScope
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Covers [StreamingManagerDelegate.onPause]/[StreamingManagerDelegate.onResume] around the
 * stop/abort window. The headline regression: Stop then background is a very common pairing,
 * and the pause handler must NOT cancel the collector that is carrying the aborted final —
 * that frame holds the partial the whole stop design exists to preserve.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StreamingManagerLifecycleTest {

    private val chatRepository = mockk<ChatRepository>(relaxed = true)
    private val comparisonDelegate = mockk<ComparisonModeDelegate>(relaxed = true)
    private val completionDelegate = mockk<SendCompletionDelegate>(relaxed = true)
    private val queueDelegate = mockk<MessageQueueDelegate>(relaxed = true)
    private val host = mockk<StreamingHost>(relaxed = true)
    private val steeringDelegate = mockk<SteeringDelegate>(relaxed = true)
    private val pendingActionDelegate = mockk<PendingActionDelegate>(relaxed = true)

    /**
     * Mirrors what `ChatRepositoryImpl.checkStreamStatus` does: hand the parked steers to the
     * caller's claimer before returning, and empty the list on the returned copy. Stubbing the
     * repository without this would model a server that never hands anything over, which is the
     * one case these tests are not about.
     */
    private fun MockKAnswerScope<ChatStatusResponse, ChatStatusResponse>.claimingStatusAnswer(
        status: ChatStatusResponse,
    ): ChatStatusResponse {
        arg<(List<PendingSteer>) -> Unit>(1)(status.unrecoveredSteers)
        return status.copy(unrecoveredSteers = emptyList())
    }

    private fun message(id: String, isUser: Boolean = false) = Message(
        messageId = id,
        conversationId = "conv-1",
        text = "text-$id",
        isCreatedByUser = isUser,
    )

    private fun streamingState() = ChatUiState(
        conversation = ConversationMetaState(conversationId = "conv-1"),
        content = MessagesState(messages = listOf(message("u1", isUser = true)), isStreaming = true),
    )

    /** What `attachToServerStartedRun` exists for: a conversation open, with nothing streaming. */
    private fun idleState() = ChatUiState(
        conversation = ConversationMetaState(conversationId = "conv-1"),
    )

    /** A generation epoch strictly after any admission the tests below set up. */
    private val successorEpoch = 1_758_000_100_000L

    private fun delegateWith(
        scope: TestScope,
        state: ChatUiState = streamingState(),
    ): Pair<StreamingManagerDelegate, MutableStateFlow<ChatUiState>> {
        val flow = MutableStateFlow(state)
        val root = ChatStateHandle(flow, scope)
        val connectivity = mockk<ConnectivityObserver>(relaxed = true)
        every { connectivity.isConnected } returns flowOf(true)
        val delegate = StreamingManagerDelegate(
            handle = StreamingHandle(root),
            chatRepository = chatRepository,
            activeAccountProvider = mockk<ActiveAccountProvider>(relaxed = true),
            connectivityObserver = connectivity,
            comparisonDelegate = comparisonDelegate,
            liveReply = LiveReplyDelegate(StreamingHandle(root), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true)),
            completionDelegate = completionDelegate,
            queueDelegate = queueDelegate,
            pendingActionDelegate = pendingActionDelegate,
            steeringDelegate = steeringDelegate,
            host = host,
        )
        return delegate to flow
    }

    /** The realistic wire shape: content parts present, no text. See AbortFrameFixtures. */
    private fun abortedFinal() = AbortFrameFixtures.persistedAbortFrame()

    /**
     * THE regression test: stop, background the app, and the aborted final lands while
     * backgrounded. onPause must leave the collector alive (it is carrying the partial), and
     * onResume must recognize the session already ended and touch nothing — the old code wiped
     * streamingContent here, which is exactly the vanishing-partial bug.
     */
    @Test
    fun `stop then background still delivers the partial and resume touches nothing`() =
        runTest(StandardTestDispatcher()) {
            coEvery { chatRepository.abortChat("conv-1", any(), any(), any()) } returns Result.Success(ChatAbortResponse())
            val events = Channel<StreamEvent>(Channel.UNLIMITED)
            val (delegate, _) = delegateWith(this)
            delegate.launchStream(events.receiveAsFlow())

            events.send(StreamEvent.ContentDelta(chunk = "partial answer"))
            runCurrent()
            delegate.stopGeneration()
            runCurrent()

            // User switches apps while the abort is pending.
            delegate.onPause()

            // The frame arrives while backgrounded — the collector must still be there for it.
            events.send(abortedFinal())
            runCurrent()
            verify(exactly = 1) {
                completionDelegate.onFinal(any(), any(), "partial answer", any(), any(), any(), any(), any(), true)
            }

            // Back to the foreground: the session already ended, so resume is a pure no-op —
            // no status check, no state write, no reload.
            delegate.onResume()
            advanceUntilIdle()
            coVerify(exactly = 0) { chatRepository.checkStreamStatus(any(), any()) }
            host.verifyNoReload()
            events.close()
            advanceUntilIdle()
        }

    /** Without a pending stop, backgrounding detaches the collector as before. */
    @Test
    fun `backgrounding without a stop cancels the collector`() = runTest(StandardTestDispatcher()) {
        val events = Channel<StreamEvent>(Channel.UNLIMITED)
        val (delegate, _) = delegateWith(this)
        delegate.launchStream(events.receiveAsFlow())
        runCurrent()

        delegate.onPause()
        runCurrent()

        // Events after the detach go nowhere: the collector is gone.
        events.send(StreamEvent.Final(responseMessage = message("a1")))
        runCurrent()
        verify(exactly = 0) {
            completionDelegate.onFinal(any(), any(), any(), any(), any(), any(), any(), any(), any())
        }
        events.close()
        advanceUntilIdle()
    }

    @Test
    fun `resume with an active server stream reattaches`() = runTest(StandardTestDispatcher()) {
        coEvery { chatRepository.checkStreamStatus("conv-1", any()) } returns ChatStatusResponse(active = true)
        // A live resumed stream: an emptyFlow() would model a stream that completed with neither
        // Final nor Error, which is the 404/EOF case the resume path now tears down.
        val resumed = Channel<StreamEvent>(Channel.UNLIMITED)
        coEvery { chatRepository.resumeStream("conv-1") } returns resumed.receiveAsFlow()
        val events = Channel<StreamEvent>(Channel.UNLIMITED)
        val (delegate, flow) = delegateWith(this)
        delegate.launchStream(events.receiveAsFlow())
        runCurrent()

        delegate.onPause()
        delegate.onResume()
        // runCurrent, not advanceUntilIdle: resumeStream restarts the throttled updater loop,
        // which never idles until reset() cancels it below.
        runCurrent()

        assertThat(flow.value.isStreaming).isTrue()
        coVerify(exactly = 1) { chatRepository.resumeStream("conv-1") }
        // resumeStream started a fresh session; end it so the updater doesn't leak.
        delegate.reset()
        events.close()
        resumed.close()
        advanceUntilIdle()
    }

    /**
     * The stream expired while backgrounded (job completed and was cleaned up server-side):
     * wipe the streaming bubble, hold the queue, and reload — safe here because "expired"
     * means the turn ended in the past, well clear of the emit-then-persist race window.
     */
    @Test
    fun `resume with an expired stream wipes and reloads`() = runTest(StandardTestDispatcher()) {
        coEvery { chatRepository.checkStreamStatus("conv-1", any()) } returns ChatStatusResponse(active = false)
        val events = Channel<StreamEvent>(Channel.UNLIMITED)
        val (delegate, flow) = delegateWith(this)
        delegate.launchStream(events.receiveAsFlow())

        events.send(StreamEvent.ContentDelta(chunk = "stale partial"))
        runCurrent()
        delegate.onPause()
        delegate.onResume()
        advanceUntilIdle()

        assertThat(flow.value.isStreaming).isFalse()
        assertThat(flow.value.streamingContent).isEmpty()
        verify(exactly = 1) { host.reloadEndedRun("conv-1", any()) }
        verify(atLeast = 1) { queueDelegate.pause() }
        events.close()
        advanceUntilIdle()
    }

    /**
     * Stop tapped DURING the resume reattach window. onPause detaches the collector but leaves
     * isStreaming true, so a Stop here POSTs an abort with nothing left to receive the aborted
     * final. The onResume path must NOT run ResumeExpired (which wipes streamingContent and
     * reloads) — a pending abort owns teardown, and its AbortFallback preserves the partial.
     * Regression guard for the reintroduced vanishing-partial bug.
     */
    @Test
    fun `a stop during the resume reattach window preserves the partial`() =
        runTest(StandardTestDispatcher()) {
            coEvery { chatRepository.abortChat("conv-1", any(), any(), any()) } returns Result.Success(ChatAbortResponse())
            val statusGate = CompletableDeferred<ChatStatusResponse>()
            coEvery { chatRepository.checkStreamStatus("conv-1", any()) } coAnswers { statusGate.await() }
            val events = Channel<StreamEvent>(Channel.UNLIMITED)
            val (delegate, flow) = delegateWith(this)
            delegate.launchStream(events.receiveAsFlow())

            events.send(StreamEvent.ContentDelta(chunk = "partial answer"))
            runCurrent()
            // Background (detaches the collector; isStreaming stays true), then foreground: the
            // reattach check parks on the gate.
            delegate.onPause()
            delegate.onResume()
            runCurrent()
            // Stop lands while the status check is still in flight.
            delegate.stopGeneration()
            runCurrent()
            // Server says the job is already gone — the old code would ResumeExpired-wipe here.
            statusGate.complete(ChatStatusResponse(active = false))
            runCurrent()

            // The wipe/reload must NOT have happened; the pending abort owns teardown.
            host.verifyNoReload()

            // The abort's watchdog fires and finalizes locally with the partial intact.
            advanceUntilIdle()
            assertThat(flow.value.isStreaming).isFalse()
            assertThat(flow.value.streamingContent).isEqualTo("partial answer")
            events.close()
            advanceUntilIdle()
        }

    /**
     * Overlapping pause/resume: a resume parks on the status check while a newer stream starts
     * (bumping the session). The stale resume's ResumeExpired must bail on the advanced session
     * instead of wiping the now-current stream's content — the unpinned-session defect (1a).
     */
    @Test
    fun `an overlapping resume does not wipe a newer session`() = runTest(StandardTestDispatcher()) {
        val statusGate = CompletableDeferred<ChatStatusResponse>()
        coEvery { chatRepository.checkStreamStatus("conv-1", any()) } coAnswers { statusGate.await() }
        val events = Channel<StreamEvent>(Channel.UNLIMITED)
        val (delegate, flow) = delegateWith(this)
        delegate.launchStream(events.receiveAsFlow())
        runCurrent()

        // Park a resume on the status check (pins the current, soon-to-be-stale session).
        delegate.onPause()
        delegate.onResume()
        runCurrent()

        // A newer stream starts while the resume is parked — this advances the session.
        val events2 = Channel<StreamEvent>(Channel.UNLIMITED)
        delegate.beginStreaming(isEdit = false)
        delegate.launchStream(events2.receiveAsFlow())
        events2.send(StreamEvent.ContentDelta(chunk = "newer session content"))
        runCurrent()

        // The stale resume finally sees an expired status: it must bail, not wipe/reload the
        // newer live session.
        statusGate.complete(ChatStatusResponse(active = false))
        runCurrent()

        assertThat(flow.value.isStreaming).isTrue()
        host.verifyNoReload()
        events.close()
        events2.close()
        delegate.reset()
        advanceUntilIdle()
    }

    /**
     * `/chat/status` hands back parked steers CLAIM-ON-READ — the server clears them as it
     * answers — so a response the client then discards as stale destroys the user's words. The
     * claim must therefore happen before the staleness guard, not after it.
     */
    @Test
    fun `a stale resume still claims the steers its status read consumed`() =
        runTest(StandardTestDispatcher()) {
            val parked = listOf(PendingSteer(steerId = "s1", text = "also check the logs"))
            val statusGate = CompletableDeferred<ChatStatusResponse>()
            coEvery { chatRepository.checkStreamStatus("conv-1", any()) } coAnswers {
                claimingStatusAnswer(statusGate.await())
            }
            val events = Channel<StreamEvent>(Channel.UNLIMITED)
            val (delegate, _) = delegateWith(this)
            delegate.launchStream(events.receiveAsFlow())
            runCurrent()

            // Park a resume on the status check, then advance the session under it.
            delegate.onPause()
            delegate.onResume()
            runCurrent()
            val events2 = Channel<StreamEvent>(Channel.UNLIMITED)
            delegate.beginStreaming(isEdit = false)
            delegate.launchStream(events2.receiveAsFlow())
            runCurrent()

            statusGate.complete(ChatStatusResponse(active = false, unrecoveredSteers = parked))
            runCurrent()

            verify { steeringDelegate.reclaimParked(parked) }
            events.close()
            events2.close()
            delegate.reset()
            advanceUntilIdle()
        }

    /**
     * The `final` frame's own `pendingSteers` are claim-on-read too, and an `earlyAbort` frame
     * takes one of `handleFinal`'s earliest exits (no conversation, no response message, the
     * whole turn is un-sent). Claiming from inside that function would be skipped on exactly
     * this path, so the claim lives at the dispatch site instead.
     */
    @Test
    fun `an early-abort final still claims the steers riding the frame`() =
        runTest(StandardTestDispatcher()) {
            val parked = listOf(PendingSteer(steerId = "s3", text = "keep it short"))
            val events = Channel<StreamEvent>(Channel.UNLIMITED)
            val (delegate, _) = delegateWith(this)
            delegate.launchStream(events.receiveAsFlow())
            runCurrent()

            events.send(AbortFrameFixtures.earlyAbortFrame().copy(pendingSteers = parked))
            runCurrent()

            // Claimed as a stopped run's report: held as local rows, since the server dead-claims
            // any turn queued behind an aborted run.
            verify { steeringDelegate.reclaimAborted(parked) }
            events.close()
            advanceUntilIdle()
        }

    /**
     * Attaching to a run the server started is the only proof this client gets that the boundaries
     * behind it are done, when the predecessor ended without a `Final`. Without this the queued-turn
     * evidence is never retired and the drain refuses silently forever.
     */
    @Test
    fun `attaching to a server-started run retires the admissions it overtook`() =
        runTest(StandardTestDispatcher()) {
            coEvery { chatRepository.checkStreamStatus("conv-1", any()) } coAnswers {
                claimingStatusAnswer(ChatStatusResponse(active = true, createdAt = successorEpoch))
            }
            val (delegate, _) = delegateWith(this, state = idleState())

            delegate.attachToServerStartedRun()
            advanceUntilIdle()

            verify { queueDelegate.retireAdmissionsBefore(successorEpoch) }
            delegate.reset()
            advanceUntilIdle()
        }

    /**
     * The admitted turn finished inside one poll interval: no run is left to attach to, and the
     * announcement is spent, so this is the only chance to show it and its reply.
     */
    @Test
    fun `attaching after the server-started run already finished loads it`() =
        runTest(StandardTestDispatcher()) {
            coEvery { chatRepository.checkStreamStatus("conv-1", any()) } coAnswers {
                claimingStatusAnswer(ChatStatusResponse(active = false))
            }
            val (delegate, _) = delegateWith(this, state = idleState())

            delegate.attachToServerStartedRun()
            advanceUntilIdle()

            verify(exactly = 1) { host.reloadConversation("conv-1") }
        }

    /** The attach is announced once, so a failed status check is retried rather than dropped. */
    @Test
    fun `a failed status check on attach is retried`() = runTest(StandardTestDispatcher()) {
        var calls = 0
        coEvery { chatRepository.checkStreamStatus("conv-1", any()) } coAnswers {
            if (++calls == 1) throw IllegalStateException("timeout")
            claimingStatusAnswer(ChatStatusResponse(active = true, createdAt = successorEpoch))
        }
        val (delegate, _) = delegateWith(this, state = idleState())

        delegate.attachToServerStartedRun()
        advanceUntilIdle()

        verify { queueDelegate.retireAdmissionsBefore(successorEpoch) }
        delegate.reset()
        advanceUntilIdle()
    }

    /** With every check failing, the turn is loaded as if it had already finished. */
    @Test
    fun `an attach whose status never answers falls back to a reload`() =
        runTest(StandardTestDispatcher()) {
            coEvery { chatRepository.checkStreamStatus("conv-1", any()) } throws
                IllegalStateException("timeout")
            val (delegate, _) = delegateWith(this, state = idleState())

            delegate.attachToServerStartedRun()
            advanceUntilIdle()

            coVerify(exactly = 3) { chatRepository.checkStreamStatus("conv-1", any()) }
            verify(exactly = 1) { host.reloadConversation("conv-1") }
        }

    /** Every conversation open runs this check; an idle conversation must not fetch twice. */
    @Test
    fun `an open that finds no run does not reload`() = runTest(StandardTestDispatcher()) {
        coEvery { chatRepository.checkStreamStatus("conv-1", any()) } coAnswers {
            claimingStatusAnswer(ChatStatusResponse(active = false))
        }
        val (delegate, _) = delegateWith(this, state = idleState())

        delegate.resumeActiveStreamIfNeeded("conv-1")
        advanceUntilIdle()

        host.verifyNoReload()
    }

    /** A just-created chat names itself from the title stream while its first reply is still streaming. */
    @Test
    fun `a handed-off new chat takes its title from the title stream`() = runTest(StandardTestDispatcher()) {
        coEvery { chatRepository.checkStreamStatus("conv-1", any()) } coAnswers {
            claimingStatusAnswer(ChatStatusResponse(active = true))
        }
        every { chatRepository.resumeStream("conv-1") } returns Channel<StreamEvent>().receiveAsFlow()
        every { chatRepository.followTitle("conv-1") } returns
            flowOf(TitleStreamEvent.Title("Alpine trip", setByUser = false), TitleStreamEvent.Ended(settled = true))
        every { host.isHandedOffNewChat } returns true
        val state = idleState().let { it.copy(gates = it.gates.copy(titleStreamSupported = true)) }
        val (delegate, flow) = delegateWith(this, state = state)

        delegate.resumeActiveStreamIfNeeded("conv-1")
        runCurrent()

        assertThat(flow.value.conversationTitle).isEqualTo("Alpine trip")
        delegate.reset()
        advanceUntilIdle()
    }

    /** Backgrounds a live stream, then comes back to a server that reports the run ended as [outcome]. */
    private fun TestScope.returnToEndedRun(outcome: TerminalOutcome?, turnUserMessageId: String? = null): ChatUiState {
        every { pendingActionDelegate.generationEpoch } returns successorEpoch
        coEvery { chatRepository.checkStreamStatus("conv-1", any()) } coAnswers {
            claimingStatusAnswer(ChatStatusResponse(active = false, terminalOutcome = outcome))
        }
        val events = Channel<StreamEvent>(Channel.UNLIMITED)
        val (delegate, flow) = delegateWith(this)
        if (turnUserMessageId != null) delegate.beginStreaming(isEdit = false, optimisticUserMessageId = turnUserMessageId)
        delegate.launchStream(events.receiveAsFlow())
        runCurrent()
        delegate.onPause()
        delegate.onResume()
        advanceUntilIdle()
        events.close()
        return flow.value
    }

    private fun outcome(status: String, userMessageId: String) =
        TerminalOutcome(createdAt = successorEpoch, status = status, userMessageId = userMessageId)

    @Test
    fun `coming back to this turn's failed run shows the reply error like a live failure`() =
        runTest(StandardTestDispatcher()) {
            val failed = outcome(TerminalOutcome.STATUS_ERROR, userMessageId = "u1")

            assertThat(returnToEndedRun(failed, turnUserMessageId = "u1").error).isEqualTo(StreamErrorType.UNRECOGNIZED_MARKER)
        }

    @Test
    fun `a stopped run, another turn's failure or an older server shows no error`() = runTest(StandardTestDispatcher()) {
        val stopped = outcome(TerminalOutcome.STATUS_ABORTED, userMessageId = "u1")
        val otherTurn = outcome(TerminalOutcome.STATUS_ERROR, userMessageId = "u0")

        assertThat(returnToEndedRun(stopped, turnUserMessageId = "u1").error).isNull()
        assertThat(returnToEndedRun(otherTurn, turnUserMessageId = "u1").error).isNull()
        // Nothing finished to read back, so a failed read isn't tried again.
        verify(exactly = 2) { host.reloadConversation("conv-1") }
        assertThat(returnToEndedRun(null, turnUserMessageId = "u1").error).isNull()
        verify(exactly = 1) { host.reloadEndedRun("conv-1", any()) }
    }

    @Test
    fun `coming back to a run the server reports completed drains the queue like its Final`() =
        runTest(StandardTestDispatcher()) {
            returnToEndedRun(TerminalOutcome(createdAt = successorEpoch, status = TerminalOutcome.STATUS_COMPLETE))

            verify(exactly = 1) { queueDelegate.drainNext(any(), successorEpoch) }
            verify(exactly = 0) { queueDelegate.pause() }
            verify(exactly = 1) { host.reloadEndedRun("conv-1", any()) }
        }

    @Test
    fun `coming back to a stopped or failed run holds the queue`() = runTest(StandardTestDispatcher()) {
        returnToEndedRun(TerminalOutcome(createdAt = successorEpoch, status = TerminalOutcome.STATUS_ABORTED))
        returnToEndedRun(TerminalOutcome(createdAt = successorEpoch, status = TerminalOutcome.STATUS_ERROR))

        verify(exactly = 0) { queueDelegate.drainNext(any(), any()) }
        verify(exactly = 2) { queueDelegate.pause() }
    }

    @Test
    fun `another run's completion or none at all holds the queue`() = runTest(StandardTestDispatcher()) {
        returnToEndedRun(TerminalOutcome(createdAt = successorEpoch + 1, status = TerminalOutcome.STATUS_COMPLETE))
        returnToEndedRun(null)

        verify(exactly = 0) { queueDelegate.drainNext(any(), any()) }
        verify(exactly = 2) { queueDelegate.pause() }
    }

    /** A run that started and finished while the client was away still proves the boundaries before it. */
    @Test
    fun `a finished run's outcome retires the admissions it overtook`() = runTest(StandardTestDispatcher()) {
        coEvery { chatRepository.checkStreamStatus("conv-1", any()) } coAnswers {
            claimingStatusAnswer(
                ChatStatusResponse(active = false, terminalOutcome = TerminalOutcome(createdAt = successorEpoch, status = "complete")),
            )
        }
        val (delegate, _) = delegateWith(this, state = idleState())

        delegate.resumeActiveStreamIfNeeded("conv-1")
        advanceUntilIdle()

        verify(exactly = 1) { queueDelegate.retireAdmissionsBefore(successorEpoch) }
    }

    /** Nothing to retire against: a status with no epoch leaves the evidence exactly as it was. */
    @Test
    fun `an epochless status retires nothing`() = runTest(StandardTestDispatcher()) {
        coEvery { chatRepository.checkStreamStatus("conv-1", any()) } coAnswers {
            claimingStatusAnswer(ChatStatusResponse(active = true, createdAt = null))
        }
        val (delegate, _) = delegateWith(this, state = idleState())

        delegate.attachToServerStartedRun()
        advanceUntilIdle()

        verify(exactly = 0) { queueDelegate.retireAdmissionsBefore(any()) }
        delegate.reset()
        advanceUntilIdle()
    }

    /** Same claim-before-guard rule on the conversation-open sibling. */
    @Test
    fun `a stale resumeActiveStreamIfNeeded still claims its parked steers`() =
        runTest(StandardTestDispatcher()) {
            val parked = listOf(PendingSteer(steerId = "s2", text = "use metric units"))
            val statusGate = CompletableDeferred<ChatStatusResponse>()
            coEvery { chatRepository.checkStreamStatus("conv-1", any()) } coAnswers {
                claimingStatusAnswer(statusGate.await())
            }
            val (delegate, _) = delegateWith(this)

            delegate.resumeActiveStreamIfNeeded("conv-1")
            runCurrent()
            // Session advances while the status check is in flight.
            val events = Channel<StreamEvent>(Channel.UNLIMITED)
            delegate.beginStreaming(isEdit = false)
            delegate.launchStream(events.receiveAsFlow())
            runCurrent()

            statusGate.complete(ChatStatusResponse(active = false, unrecoveredSteers = parked))
            runCurrent()

            verify { steeringDelegate.reclaimParked(parked) }
            events.close()
            delegate.reset()
            advanceUntilIdle()
        }

    /**
     * A delayed abort ack from an old session must not cancel a newer session's watchdog. Without
     * the guard, the stale ack clobbers the live watchdog and binds a new one to the dead session,
     * so the newer stream — whose final never arrives — stays wedged (isStreaming stuck true).
     */
    @Test
    fun `a stale abort ack does not cancel the current session's watchdog`() =
        runTest(StandardTestDispatcher()) {
            val staleAck = CompletableDeferred<Result<ChatAbortResponse>>()
            var abortCalls = 0
            coEvery { chatRepository.abortChat("conv-1", any(), any(), any()) } coAnswers {
                abortCalls++
                if (abortCalls == 1) staleAck.await() else Result.Success(ChatAbortResponse())
            }
            val events1 = Channel<StreamEvent>(Channel.UNLIMITED)
            val (delegate, flow) = delegateWith(this)
            delegate.beginStreaming(isEdit = false)
            delegate.launchStream(events1.receiveAsFlow())
            runCurrent()

            // Stop the first stream; its ack is delayed (parks on staleAck).
            delegate.stopGeneration()
            runCurrent()

            // A newer stream starts and is itself stopped — its ack is immediate, arming its watchdog.
            val events2 = Channel<StreamEvent>(Channel.UNLIMITED)
            delegate.beginStreaming(isEdit = false)
            delegate.launchStream(events2.receiveAsFlow())
            events2.send(StreamEvent.ContentDelta(chunk = "second partial"))
            runCurrent()
            delegate.stopGeneration()
            runCurrent()

            // The first stream's delayed ack lands now — it must NOT cancel the newer watchdog.
            staleAck.complete(Result.Success(ChatAbortResponse()))
            runCurrent()

            // The newer session's watchdog still fires and finalizes it with its partial intact.
            advanceUntilIdle()
            assertThat(flow.value.isStreaming).isFalse()
            assertThat(flow.value.streamingContent).isEqualTo("second partial")
            events1.close()
            events2.close()
            advanceUntilIdle()
        }

    /**
     * A transient checkStreamStatus failure on foreground (a network blip, not an actual expiry)
     * must NOT be treated as ResumeExpired — that would wipe the in-progress reply and reload,
     * racing the server's persist. Preserve the partial and do not reload.
     */
    @Test
    fun `a transient resume-check failure preserves the partial instead of wiping`() =
        runTest(StandardTestDispatcher()) {
            coEvery { chatRepository.checkStreamStatus("conv-1", any()) } throws RuntimeException("network blip")
            val events = Channel<StreamEvent>(Channel.UNLIMITED)
            val (delegate, flow) = delegateWith(this)
            delegate.launchStream(events.receiveAsFlow())
            events.send(StreamEvent.ContentDelta(chunk = "half a reply"))
            runCurrent()

            delegate.onPause() // detaches the collector; isStreaming stays true
            delegate.onResume() // checkStreamStatus throws
            advanceUntilIdle()

            assertThat(flow.value.isStreaming).isFalse()
            assertThat(flow.value.streamingContent).isEqualTo("half a reply")
            host.verifyNoReload()
            events.close()
            advanceUntilIdle()
        }

    @Test
    fun `a failed resume check before created un-sends the optimistic turn`() = runTest(StandardTestDispatcher()) {
        coEvery { chatRepository.checkStreamStatus("conv-1", any()) } throws RuntimeException("network blip")
        val events = Channel<StreamEvent>(Channel.UNLIMITED)
        val (delegate, flow) = delegateWith(this)
        delegate.beginStreaming(isEdit = false, optimisticUserMessageId = "u1")
        delegate.launchStream(events.receiveAsFlow())
        runCurrent()

        delegate.onPause()
        delegate.onResume()
        advanceUntilIdle()

        assertThat(flow.value.isStreaming).isFalse()
        verify(exactly = 1) { host.unsendTurn("u1", any()) }
        verify(exactly = 0) { host.reloadConversation(any()) }
        events.close()
        advanceUntilIdle()
    }

    /**
     * resumeActiveStreamIfNeeded (conversation-open sibling of onResume) must defer while a Stop
     * is pending — otherwise it can restart a stream the user just stopped.
     */
    @Test
    fun `resumeActiveStreamIfNeeded defers while a stop is pending`() =
        runTest(StandardTestDispatcher()) {
            val gate = CompletableDeferred<Result<ChatAbortResponse>>()
            coEvery { chatRepository.abortChat("conv-1", any(), any(), any()) } coAnswers { gate.await() }
            val events = Channel<StreamEvent>(Channel.UNLIMITED)
            val (delegate, _) = delegateWith(this)
            delegate.launchStream(events.receiveAsFlow())
            runCurrent()
            delegate.stopGeneration() // abortRequested = true, ack still gated
            runCurrent()

            delegate.resumeActiveStreamIfNeeded("conv-1")
            runCurrent()

            coVerify(exactly = 0) { chatRepository.checkStreamStatus(any(), any()) }
            gate.complete(Result.Success(ChatAbortResponse()))
            events.close()
            advanceUntilIdle()
        }

    @Test
    fun `a continued run's created frame keeps the reply it carries on off the path`() {
        val user = Message(messageId = "u", conversationId = "c", text = "hi", isCreatedByUser = true)
        val stopped = Message(messageId = "r", conversationId = "c", parentMessageId = "u", text = "half")
        val messages = listOf(user, stopped)
        val state = MessagesState(
            messages = messages,
            displayMessages = buildActiveMessagePath(messages),
            isStreaming = true,
            attachedRun = AttachedRun(),
        )
        val created = StreamEvent.Created(
            conversationId = "c",
            messageId = "u",
            parentMessageId = "",
            turn = CreatedTurn(responseMessageId = "r", sourceMessageId = "r", isContinued = true),
        )

        val placed = state.placedBy(created)

        assertThat(placed.attachedRun).isEqualTo(AttachedRun(requestId = "u", responseId = "r"))
        assertThat(placed.displayMessages.map { it.message.messageId }).containsExactly("u")
    }
}
