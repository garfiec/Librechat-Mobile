package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.EndpointConstants
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.network.ConnectivityObserver
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ChatRepository
import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.model.endpoint.EndpointDispatch
import com.garfiec.librechat.core.model.error.UserKeyError
import com.garfiec.librechat.core.model.response.ChatAbortResponse
import com.garfiec.librechat.feature.chat.util.AbortFrameFixtures
import com.garfiec.librechat.feature.chat.util.buildActiveMessagePath
import com.garfiec.librechat.feature.chat.viewmodel.ChatStateHandle
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.ConversationMetaState
import com.garfiec.librechat.feature.chat.viewmodel.MessagesState
import com.garfiec.librechat.feature.chat.viewmodel.ModelChoice
import com.garfiec.librechat.feature.chat.viewmodel.ModelSelectionState
import com.garfiec.librechat.feature.chat.viewmodel.QueuedMessage
import com.garfiec.librechat.feature.chat.viewmodel.StreamingHandle
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Covers the [StreamingManagerDelegate] termination chokepoint: every stream session ends
 * through exactly one `endStream(reason)`. Pins the session latch (a session cannot end twice,
 * and a stale end from stream N cannot touch stream N+1), the abort watchdog, and the identical
 * teardown the two legacy error paths produce.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StreamingManagerEndStreamTest {

    private val chatRepository = mockk<ChatRepository>(relaxed = true)
    private val comparisonDelegate = mockk<ComparisonModeDelegate>(relaxed = true)
    private val completionDelegate = mockk<SendCompletionDelegate>(relaxed = true)
    private val queueDelegate = mockk<MessageQueueDelegate>(relaxed = true)
    private val host = mockk<StreamingHost>(relaxed = true)

    /**
     * Shared so a test can assert whether the connectivity observer was started — that is the only
     * externally visible consequence of a stream end being flagged as a network failure. JUnit4
     * builds a fresh test instance per method, so this stays per-test state.
     */
    private val connectivityObserver = mockk<ConnectivityObserver>(relaxed = true)

    private fun message(id: String, parentId: String? = null, isUser: Boolean = false) = Message(
        messageId = id,
        conversationId = "conv-1",
        parentMessageId = parentId,
        text = "text-$id",
        isCreatedByUser = isUser,
    )

    private fun streamingState() = ChatUiState(
        conversation = ConversationMetaState(conversationId = "conv-1"),
        content = MessagesState(messages = listOf(message("u1", isUser = true)), isStreaming = true),
    )

    private fun delegateWith(
        scope: TestScope,
        state: ChatUiState = streamingState(),
    ): Pair<StreamingManagerDelegate, MutableStateFlow<ChatUiState>> {
        val flow = MutableStateFlow(state)
        val root = ChatStateHandle(flow, scope)
        val connectivity = connectivityObserver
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
            pendingActionDelegate = mockk(relaxed = true),
            steeringDelegate = mockk(relaxed = true),
            host = host,
        )
        return delegate to flow
    }

    /** A queued send's spec, sent to [choice]; nothing else about it matters here. */
    private fun queuedTurn(choice: ModelChoice) = QueuedMessage(
        localId = "q1",
        text = "hi",
        choice = choice,
        dispatch = EndpointDispatch(endpointType = null, key = null, modelDisplayLabel = null),
    )

    /** The realistic wire shape: content parts present, no text. See AbortFrameFixtures. */
    private fun abortedFinal() = AbortFrameFixtures.persistedAbortFrame()

    /**
     * The abort was acked but the SSE socket silently died: the frame never lands. Without the
     * watchdog, isStreaming stays true and abortRequested suppresses every further Stop until
     * the 120s SSE stall timeout — a wedged composer.
     */
    @Test
    fun `the watchdog stops the stream locally when the aborted final never arrives`() =
        runTest(StandardTestDispatcher()) {
            coEvery { chatRepository.abortChat("conv-1", any(), any(), any()) } returns Result.Success(ChatAbortResponse())
            val events = Channel<StreamEvent>(Channel.UNLIMITED)
            val (delegate, flow) = delegateWith(this)
            delegate.launchStream(events.receiveAsFlow())

            events.send(StreamEvent.ContentDelta(chunk = "half an answer"))
            runCurrent()
            delegate.stopGeneration()
            runCurrent()

            // Nothing yet: the watchdog window is still open.
            assertThat(flow.value.isStreaming).isTrue()

            advanceTimeBy(15_001)
            runCurrent()

            // Local stop: partial preserved, queue held, and — critically — no refetch that
            // could race the server's post-frame persistence.
            assertThat(flow.value.isStreaming).isFalse()
            assertThat(flow.value.streamingContent).isEqualTo("half an answer")
            host.verifyNoReload()
            verify { comparisonDelegate.endStreaming(clearContent = false) }
            verify(atLeast = 1) { queueDelegate.pause() }
            events.close()
            advanceUntilIdle()
        }

    @Test
    fun `a local stop of a resumed stream brings back the reply's saved partial`() =
        runTest(StandardTestDispatcher()) {
            coEvery { chatRepository.abortChat("conv-1", any(), any(), any()) } returns Result.Success(ChatAbortResponse())
            val partial = message("r1", parentId = "u1").copy(unfinished = true)
            val messages = listOf(message("u1", isUser = true), partial)
            val state = streamingState().let {
                it.copy(content = it.content.copy(messages = messages, displayMessages = buildActiveMessagePath(messages)))
            }
            val events = Channel<StreamEvent>(Channel.UNLIMITED)
            val (delegate, flow) = delegateWith(this, state)
            delegate.launchStream(events.receiveAsFlow())

            events.send(StreamEvent.Sync(aggregatedContent = emptyList(), responseMessageId = "r1"))
            runCurrent()
            assertThat(flow.value.displayMessages.map { it.message.messageId }).containsExactly("u1")

            delegate.stopGeneration()
            advanceTimeBy(15_001)
            runCurrent()

            assertThat(flow.value.isStreaming).isFalse()
            assertThat(flow.value.displayMessages.map { it.message.messageId }).containsExactly("u1", "r1").inOrder()
            host.verifyNoReload()
            events.close()
            advanceUntilIdle()
        }

    /** The server moved the turn under completions this screen never loaded: its Final reloads them. */
    @Test
    fun `a turn the server re-parented reloads the chat at its final`() = runTest(StandardTestDispatcher()) {
        val events = Channel<StreamEvent>(Channel.UNLIMITED)
        val (delegate, _) = delegateWith(this)
        delegate.launchStream(events.receiveAsFlow())

        events.send(StreamEvent.Created(conversationId = "conv-1", messageId = "", parentMessageId = "wakeup-reply"))
        events.send(StreamEvent.Final(responseMessage = message("r1", parentId = "u1")))
        runCurrent()

        verify(exactly = 1) { host.reloadConversation("conv-1") }
        events.close()
        advanceUntilIdle()
    }

    @Test
    fun `a turn the server kept where it was sent reloads nothing at its final`() = runTest(StandardTestDispatcher()) {
        val events = Channel<StreamEvent>(Channel.UNLIMITED)
        val (delegate, _) = delegateWith(this)
        delegate.launchStream(events.receiveAsFlow())

        events.send(StreamEvent.Created(conversationId = "conv-1", messageId = "", parentMessageId = ""))
        events.send(StreamEvent.Final(responseMessage = message("r1", parentId = "u1")))
        runCurrent()

        host.verifyNoReload()
        verify(exactly = 1) { queueDelegate.drainNext(any(), any()) }
        events.close()
        advanceUntilIdle()
    }

    /** Upstream `endedWithoutSummary`: a failed manual compaction holds the queue as a stop does. */
    @Test
    fun `a final whose manual compaction failed holds the queue`() = runTest(StandardTestDispatcher()) {
        val events = Channel<StreamEvent>(Channel.UNLIMITED)
        val (delegate, _) = delegateWith(this)
        delegate.launchStream(events.receiveAsFlow())

        val failed = MessageContentPart(type = ContentType.ERROR, initiatedBy = "user")
        events.send(StreamEvent.Final(responseMessage = message("r1", parentId = "u1").copy(content = listOf(failed))))
        runCurrent()

        verify(atLeast = 1) { queueDelegate.pause() }
        verify(exactly = 0) { queueDelegate.drainNext(any(), any()) }
        events.close()
        advanceUntilIdle()
    }

    @Test
    fun `the aborted final disarms the watchdog`() = runTest(StandardTestDispatcher()) {
        coEvery { chatRepository.abortChat("conv-1", any(), any(), any()) } returns Result.Success(ChatAbortResponse())
        val events = Channel<StreamEvent>(Channel.UNLIMITED)
        val (delegate, _) = delegateWith(this)
        delegate.launchStream(events.receiveAsFlow())

        delegate.stopGeneration()
        runCurrent()
        events.send(abortedFinal())
        runCurrent()

        // Well past the watchdog window: had it survived the final, its AbortFallback teardown
        // would have run (visible as an endStreaming(clearContent = false) call).
        advanceTimeBy(30_000)
        runCurrent()

        verify(exactly = 1) {
            completionDelegate.onFinal(any(), any(), any(), any(), any(), any(), any(), any(), true)
        }
        verify(exactly = 0) { comparisonDelegate.endStreaming(clearContent = false) }
        host.verifyNoReload()
        events.close()
        advanceUntilIdle()
    }

    /**
     * A session can only end once. The abort POST fails *after* the aborted final already
     * finalized the turn (its HTTP response timed out while the frame won the race): the late
     * AbortFallback must be a structural no-op, not a second teardown that wipes the finalized
     * state or fires a racing reload.
     */
    @Test
    fun `a late abort failure after the final is a no-op`() = runTest(StandardTestDispatcher()) {
        val gate = CompletableDeferred<Result<ChatAbortResponse>>()
        coEvery { chatRepository.abortChat("conv-1", any(), any(), any()) } coAnswers { gate.await() }
        val events = Channel<StreamEvent>(Channel.UNLIMITED)
        val (delegate, flow) = delegateWith(this)
        delegate.launchStream(events.receiveAsFlow())

        events.send(StreamEvent.ContentDelta(chunk = "half an answer"))
        runCurrent()
        delegate.stopGeneration()
        runCurrent()
        // The frame lands first...
        events.send(abortedFinal())
        runCurrent()
        // ...then the abort POST comes back failed.
        gate.complete(Result.Error(message = "timeout"))
        runCurrent()

        // The Finalized path cleared streamingContent; an AbortFallback teardown would have
        // rewritten it with the buffered partial. It must not have.
        assertThat(flow.value.streamingContent).isEmpty()
        verify(exactly = 0) { comparisonDelegate.endStreaming(clearContent = false) }
        host.verifyNoReload()
        events.close()
        advanceUntilIdle()
    }

    /**
     * The session counter, not just the watchdog-job cancel, protects a new stream: a delayed
     * abort failure from stream N landing after stream N+1 started must not tear down N+1.
     */
    @Test
    fun `a stale end from a previous stream cannot touch the new one`() =
        runTest(StandardTestDispatcher()) {
            val gate = CompletableDeferred<Result<ChatAbortResponse>>()
            coEvery { chatRepository.abortChat("conv-1", any(), any(), any()) } coAnswers { gate.await() }
            val (delegate, flow) = delegateWith(this)

            delegate.stopGeneration()
            runCurrent()

            // A new stream starts before the abort POST resolves.
            flow.value = streamingState()
            delegate.beginStreaming(isEdit = false)
            runCurrent()

            // Stream N's abort failure finally lands.
            gate.complete(Result.Error(message = "Job not found"))
            runCurrent()

            // Stream N+1 untouched: no teardown state write, no queue pause beyond stream N's.
            assertThat(flow.value.isStreaming).isTrue()
            verify(exactly = 0) { comparisonDelegate.endStreaming(any()) }
            host.verifyNoReload()
            // beginStreaming started the throttled updater; end it so the scope can settle.
            delegate.reset()
            advanceUntilIdle()
        }

    /** The two legacy error paths — in-band Error event and flow exception — now tear down identically. */
    @Test
    fun `an error event preserves the partial and reloads`() = runTest(StandardTestDispatcher()) {
        val events = Channel<StreamEvent>(Channel.UNLIMITED)
        val (delegate, flow) = delegateWith(this)
        delegate.launchStream(events.receiveAsFlow())

        events.send(StreamEvent.ContentDelta(chunk = "half an answer"))
        events.send(StreamEvent.Error(message = "boom"))
        advanceUntilIdle()

        assertThat(flow.value.isStreaming).isFalse()
        assertThat(flow.value.streamingContent).isEqualTo("half an answer")
        assertThat(flow.value.error).isEqualTo("boom")
        verify(atLeast = 1) { queueDelegate.pause() }
        verify(exactly = 0) { queueDelegate.drainNext(any(), any()) }
        verify(exactly = 1) { host.reloadConversation("conv-1") }
        events.close()
        advanceUntilIdle()
    }

    /**
     * A send rejected before the server's `created` milestone persisted nothing — not even the user
     * message — so the turn is un-sent and the text handed back, exactly as an early abort does. The
     * restore itself is the ViewModel's (ChatViewModelFailedTurnRestoreTest); this pins the decision.
     *
     * Without this the typed text simply vanishes: on a new chat the optimistic bubble is never even
     * rendered (screenState stays LANDING until `created`), and on an existing conversation the
     * reload rebuilds the path without it, leaving nothing to retry from. An access gateway
     * rejecting the request (issue #287) arrives as an ordinary transport failure well before
     * `created`.
     */
    @Test
    fun `a send that dies before created has the host un-send the turn`() =
        runTest(StandardTestDispatcher()) {
            val events = Channel<StreamEvent>(Channel.UNLIMITED)
            val (delegate, flow) = delegateWith(this)
            delegate.beginStreaming(isEdit = false, optimisticUserMessageId = "u1")
            delegate.launchStream(events.receiveAsFlow())

            events.send(StreamEvent.Error(message = "Request failed (HTTP 302)"))
            runCurrent()

            verify(exactly = 1) { host.unsendTurn("u1", any()) }
            // The failure is still reported — un-sending is not the same as swallowing it.
            assertThat(flow.value.error).isEqualTo("Request failed (HTTP 302)")

            events.close()
            delegate.reset()
            advanceUntilIdle()
        }

    /**
     * Past `created` the server owns the turn, so a later failure must NOT remove the user message —
     * it is a persisted row, and un-sending it would desync the client from the server's tree.
     */
    @Test
    fun `a failure after created leaves the turn in place`() = runTest(StandardTestDispatcher()) {
        val events = Channel<StreamEvent>(Channel.UNLIMITED)
        val (delegate, _) = delegateWith(this)
        delegate.beginStreaming(isEdit = false, optimisticUserMessageId = "u1")
        delegate.launchStream(events.receiveAsFlow())

        events.send(
            StreamEvent.Created(conversationId = "conv-1", messageId = "m1", parentMessageId = "u1"),
        )
        events.send(StreamEvent.Error(message = "boom"))
        runCurrent()

        verify(exactly = 0) { host.unsendTurn(any(), any()) }

        events.close()
        delegate.reset()
        advanceUntilIdle()
    }

    /**
     * The server sends `no_user_key` as a bare `{type}`; the snackbar still has to say which key is
     * missing and open that endpoint's sheet, so the error names the endpoint the turn was sent to.
     */
    @Test
    fun `a key error without an endpoint names the endpoint the turn was sent to`() =
        runTest(StandardTestDispatcher()) {
            val events = Channel<StreamEvent>(Channel.UNLIMITED)
            val state = streamingState().copy(
                selection = ModelSelectionState(choice = ModelChoice.Raw("OpenRouter", "meta/llama")),
            )
            val (delegate, _) = delegateWith(this, state)
            delegate.beginStreaming(isEdit = false, optimisticUserMessageId = "u1")
            delegate.launchStream(events.receiveAsFlow())

            events.send(StreamEvent.Error(message = """{"type":"no_user_key"}"""))
            runCurrent()

            verify(exactly = 1) { host.emitUserKeyError(UserKeyError.NoUserKey("OpenRouter")) }

            events.close()
            delegate.reset()
            advanceUntilIdle()
        }

    @Test
    fun `an agent turn's key error names the agent's provider`() = runTest(StandardTestDispatcher()) {
        val events = Channel<StreamEvent>(Channel.UNLIMITED)
        val state = streamingState().copy(
            selection = ModelSelectionState(
                choice = ModelChoice.Raw(EndpointConstants.AGENTS, "agent_1"),
                agents = listOf(Agent(id = "agent_1", provider = "anthropic")),
            ),
        )
        val (delegate, _) = delegateWith(this, state)
        delegate.beginStreaming(isEdit = false, optimisticUserMessageId = "u1")
        delegate.launchStream(events.receiveAsFlow())

        events.send(StreamEvent.Error(message = """{"type":"invalid_user_key"}"""))
        runCurrent()

        verify(exactly = 1) { host.emitUserKeyError(UserKeyError.InvalidUserKey("anthropic")) }

        events.close()
        delegate.reset()
        advanceUntilIdle()
    }

    /**
     * A queued or drained send carries its own spec, and the composer may have moved on since: the
     * error names the endpoint the turn went to, not the live selection.
     */
    @Test
    fun `a queued turn's key error names the queued endpoint, not the live selection`() =
        runTest(StandardTestDispatcher()) {
            val events = Channel<StreamEvent>(Channel.UNLIMITED)
            val state = streamingState().copy(
                selection = ModelSelectionState(choice = ModelChoice.Raw("anthropic", "claude-sonnet")),
            )
            val (delegate, _) = delegateWith(this, state)
            delegate.beginStreaming(
                isEdit = false,
                optimisticUserMessageId = "u1",
                turnSpec = queuedTurn(ModelChoice.Raw("OpenRouter", "meta/llama")),
            )
            delegate.launchStream(events.receiveAsFlow())

            events.send(StreamEvent.Error(message = """{"type":"no_user_key"}"""))
            runCurrent()

            verify(exactly = 1) { host.emitUserKeyError(UserKeyError.NoUserKey("OpenRouter")) }

            events.close()
            delegate.reset()
            advanceUntilIdle()
        }

    @Test
    fun `a queued agent turn's key error names the queued agent's provider`() = runTest(StandardTestDispatcher()) {
        val events = Channel<StreamEvent>(Channel.UNLIMITED)
        val state = streamingState().copy(
            selection = ModelSelectionState(
                choice = ModelChoice.Raw(EndpointConstants.AGENTS, "agent_live"),
                agents = listOf(
                    Agent(id = "agent_live", provider = "anthropic"),
                    Agent(id = "agent_queued", provider = "OpenRouter"),
                ),
            ),
        )
        val (delegate, _) = delegateWith(this, state)
        delegate.beginStreaming(
            isEdit = false,
            optimisticUserMessageId = "u1",
            turnSpec = queuedTurn(ModelChoice.Raw(EndpointConstants.AGENTS, "agent_queued")),
        )
        delegate.launchStream(events.receiveAsFlow())

        events.send(StreamEvent.Error(message = """{"type":"no_user_key"}"""))
        runCurrent()

        verify(exactly = 1) { host.emitUserKeyError(UserKeyError.NoUserKey("OpenRouter")) }

        events.close()
        delegate.reset()
        advanceUntilIdle()
    }

    /**
     * Regenerate / continue / edit-AI re-submit a message the server already has, so they mint no
     * optimistic id — and a failure there must never remove the existing user turn.
     */
    @Test
    fun `a resubmitted turn is never un-sent on failure`() = runTest(StandardTestDispatcher()) {
        val events = Channel<StreamEvent>(Channel.UNLIMITED)
        val (delegate, _) = delegateWith(this)
        delegate.beginStreaming(isEdit = true)
        delegate.launchStream(events.receiveAsFlow())

        events.send(StreamEvent.Error(message = "boom"))
        runCurrent()

        verify(exactly = 0) { host.unsendTurn(any(), any()) }

        events.close()
        delegate.reset()
        advanceUntilIdle()
    }

    /**
     * The chat stream is collected directly, not through `safeApiCall`, so it is the one place a
     * raw exception message could reach the UI. Ktor composes those from the request URL, so an
     * access gateway's redirect — query string and `meta=` JWT included — would render verbatim in
     * the chat's own error snackbar.
     *
     * The in-band `StreamEvent.Error` path deliberately still shows the server's own wording: the
     * server wrote that for a person, whereas an exception's message is written for a developer.
     */
    @Test
    fun `a transport exception's raw message never reaches the error banner`() =
        runTest(StandardTestDispatcher()) {
            val leaky = "Expected response body of the type 'class User' but was 'class Source'\n" +
                "In response from `https://team.cloudflareaccess.com/cdn-cgi/access/login/" +
                "chat.example.com?meta=eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiJ9`"
            val (delegate, state) = delegateWith(this)

            delegate.launchStream(flow { throw IllegalStateException(leaky) })
            advanceUntilIdle()

            val shown = state.value.error.orEmpty()
            assertThat(shown).isNotEmpty() // the failure is still reported...
            assertThat(shown).doesNotContain("cloudflareaccess") // ...just not like this
            assertThat(shown).doesNotContain("meta=")
            assertThat(shown).doesNotContain("eyJ")
            assertThat(shown).doesNotContain("Expected response body")
        }

    /**
     * Only a network-flagged end starts the connectivity observer, and that observer is what resumes
     * the stream when the connection comes back — so the flag must be derived from the failure, not
     * hardcoded, or a dropped connection never re-arms the one path auto-reconnect exists for.
     */
    @Test
    fun `a dropped connection arms auto-reconnect`() = runTest(StandardTestDispatcher()) {
        val (delegate, _) = delegateWith(this)

        delegate.launchStream(flow { throw java.io.IOException("Connection reset by peer") })
        advanceUntilIdle()

        verify(atLeast = 1) { connectivityObserver.isConnected }
    }

    /** ...and a failure that is NOT the network must not, or every error would poll connectivity. */
    @Test
    fun `a non-network failure does not arm auto-reconnect`() = runTest(StandardTestDispatcher()) {
        val (delegate, _) = delegateWith(this)

        delegate.launchStream(flow { throw IllegalStateException("malformed frame") })
        advanceUntilIdle()

        verify(exactly = 0) { connectivityObserver.isConnected }
    }

    @Test
    fun `a flow exception preserves the partial and reloads`() = runTest(StandardTestDispatcher()) {
        val (delegate, flow) = delegateWith(this)
        delegate.launchStream(
            flow {
                emit(StreamEvent.ContentDelta(chunk = "half an answer"))
                throw IllegalStateException("boom")
            },
        )
        advanceUntilIdle()

        assertThat(flow.value.isStreaming).isFalse()
        assertThat(flow.value.streamingContent).isEqualTo("half an answer")
        assertThat(flow.value.error).isNotEmpty()
        assertThat(flow.value.error).doesNotContain("boom")
        verify(atLeast = 1) { queueDelegate.pause() }
        verify(exactly = 0) { queueDelegate.drainNext(any(), any()) }
        verify(exactly = 1) { host.reloadConversation("conv-1") }
    }
}

/** Neither kind of reload: an ending that keeps what is on screen must not refetch over it. */
internal fun StreamingHost.verifyNoReload() {
    verify(exactly = 0) { reloadConversation(any()) }
    verify(exactly = 0) { reloadEndedRun(any(), any()) }
}
