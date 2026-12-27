package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.data.repository.DraftRepository
import com.garfiec.librechat.core.data.repository.MessageRepository
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.ui.components.ModelParameters
import com.garfiec.librechat.feature.chat.util.AbortFrameFixtures
import com.garfiec.librechat.feature.chat.util.applyAbortContract
import com.garfiec.librechat.feature.chat.viewmodel.ChatNotice
import com.garfiec.librechat.feature.chat.viewmodel.ChatStateHandle
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.ComparisonState
import com.garfiec.librechat.feature.chat.viewmodel.ComposerState
import com.garfiec.librechat.feature.chat.viewmodel.ConversationMetaState
import com.garfiec.librechat.feature.chat.viewmodel.FeatureGatesState
import com.garfiec.librechat.feature.chat.viewmodel.MessageTreeHandle
import com.garfiec.librechat.feature.chat.viewmodel.MessagesState
import com.garfiec.librechat.feature.chat.viewmodel.NewChatSelectionHandoff
import com.garfiec.librechat.feature.chat.viewmodel.SendCompletionHandle
import com.garfiec.librechat.feature.chat.viewmodel.VoiceState
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Covers [SendCompletionDelegate.onFinal]'s aborted-turn decisions against realistic frames
 * ([AbortFrameFixtures]): what gets cached, what gets saved, and which title path runs. The
 * frames are passed through `applyAbortContract` first, exactly as `handleFinal` does.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SendCompletionDelegateTest {

    private val conversationRepository = mockk<ConversationRepository>(relaxed = true)
    private val messageRepository = mockk<MessageRepository>(relaxed = true)
    private val draftRepository = mockk<DraftRepository>(relaxed = true)
    private val modelDelegate = mockk<ModelSelectionDelegate>(relaxed = true)
    private val tts = mockk<PlatformTts>(relaxed = true)
    private val replyEnds = mutableListOf<String?>()
    private var spoken = false
    private val reloadConversation = mockk<(String) -> Unit>(relaxed = true)
    private val selectionHandoff = NewChatSelectionHandoff()

    private fun optimisticUserMessage() = Message(
        messageId = AbortFrameFixtures.USER_MESSAGE_ID,
        conversationId = AbortFrameFixtures.CONVERSATION_ID,
        text = "hi",
        isCreatedByUser = true,
        sender = "User",
        createdAt = "t0",
    )

    private fun baseState(isComparison: Boolean = false) = ChatUiState(
        conversation = ConversationMetaState(conversationId = AbortFrameFixtures.CONVERSATION_ID),
        content = MessagesState(messages = listOf(optimisticUserMessage()), isStreaming = true),
        comparisonState = ComparisonState(isEnabled = isComparison),
    )

    private fun delegateWith(
        scope: TestScope,
        state: ChatUiState = baseState(),
    ): Pair<SendCompletionDelegate, MutableStateFlow<ChatUiState>> {
        val flow = MutableStateFlow(state)
        val root = ChatStateHandle(flow, scope)
        every { modelDelegate.conversationModelResolved } returns true
        val delegate = SendCompletionDelegate(
            handle = SendCompletionHandle(root),
            conversationRepository = conversationRepository,
            messageRepository = messageRepository,
            draftRepository = draftRepository,
            modelDelegate = modelDelegate,
            treeDelegate = MessageTreeDelegate(MessageTreeHandle(root)), // real: the finalize matters here
            tts = tts,
            selectionHandoff = selectionHandoff,
            reloadConversation = reloadConversation,
            awaitsSpokenReply = { spoken },
            onReplyEnd = { replyEnds += it },
        )
        return delegate to flow
    }

    private fun SendCompletionDelegate.finalArrives(event: StreamEvent.Final, isComparison: Boolean = false) {
        onFinal(
            event = event,
            conversationId = AbortFrameFixtures.CONVERSATION_ID,
            completedResponseText = "partial answer",
            shouldAutoRead = false,
            isNewConversation = false,
            isHandedOffNewChat = false,
            isComparison = isComparison,
            originAccount = null,
            aborted = event.aborted,
        )
    }

    @Test
    fun `auto-read skips a legacy thinking block in the streamed text`() = runTest(StandardTestDispatcher()) {
        val (delegate, _) = delegateWith(this)

        delegate.onFinal(
            event = StreamEvent.Final(),
            conversationId = null,
            completedResponseText = ":::thinking\nworking it out\n:::\nThe answer.",
            shouldAutoRead = true,
            isNewConversation = false,
            isHandedOffNewChat = false,
            isComparison = false,
            originAccount = null,
        )

        verify(exactly = 1) { tts.maybeAutoReadResponse(any(), "The answer.") }
    }

    @Test
    fun `a whole reply ends under the id it is read with, a cut-short one under none`() = runTest(StandardTestDispatcher()) {
        val (delegate, _) = delegateWith(this)
        fun end(reply: Message, aborted: Boolean = false) = delegate.onFinal(
            event = StreamEvent.Final(responseMessage = reply),
            conversationId = null,
            completedResponseText = "The answer.",
            shouldAutoRead = true,
            isNewConversation = false,
            isHandedOffNewChat = false,
            isComparison = false,
            originAccount = null,
            aborted = aborted,
        )
        val reply = Message(messageId = "reply-1", conversationId = "c", text = "The answer.")

        end(reply)
        end(reply, aborted = true)
        end(reply.copy(unfinished = true))
        end(reply.copy(error = true))

        assertThat(replyEnds).containsExactly("reply-1", null, null, null).inOrder()
    }

    @Test
    fun `auto-read stays silent when the streamed text is only reasoning`() = runTest(StandardTestDispatcher()) {
        val (delegate, _) = delegateWith(this)

        delegate.onFinal(
            event = StreamEvent.Final(),
            conversationId = null,
            completedResponseText = ":::thinking\nworking it out\n:::",
            shouldAutoRead = true,
            isNewConversation = false,
            isHandedOffNewChat = false,
            isComparison = false,
            originAccount = null,
        )

        verify(exactly = 0) { tts.maybeAutoReadResponse(any(), any()) }
    }

    @Test
    fun `auto-read reads under the reply's own id, so the reply shows Stop`() = runTest(StandardTestDispatcher()) {
        val (delegate, _) = delegateWith(this)

        delegate.onFinal(
            event = StreamEvent.Final(
                responseMessage = Message(
                    messageId = "reply-1",
                    conversationId = AbortFrameFixtures.CONVERSATION_ID,
                    text = "The answer.",
                ),
            ),
            conversationId = null,
            completedResponseText = "The answer.",
            shouldAutoRead = true,
            isNewConversation = false,
            isHandedOffNewChat = false,
            isComparison = false,
            originAccount = null,
        )

        verify(exactly = 1) { tts.maybeAutoReadResponse("reply-1", "The answer.") }
    }

    @Test
    fun `auto-read stays silent while the user is dictating or typing`() = runTest(StandardTestDispatcher()) {
        val composing = listOf(
            baseState().copy(voice = VoiceState(isRecording = true)),
            baseState().copy(voice = VoiceState(isTranscribing = true)),
            baseState().copy(composer = ComposerState(inputText = "my next question")),
        )
        for (state in composing) {
            val (delegate, _) = delegateWith(this, state)
            delegate.onFinal(
                event = StreamEvent.Final(),
                conversationId = null,
                completedResponseText = "The answer.",
                shouldAutoRead = true,
                isNewConversation = false,
                isHandedOffNewChat = false,
                isComparison = false,
                originAccount = null,
            )
        }

        verify(exactly = 0) { tts.maybeAutoReadResponse(any(), any()) }
    }

    @Test
    fun `a new chat hands its parameters to the chat it opens`() = runTest(StandardTestDispatcher()) {
        val sent = ModelParameters.DEFAULT.copy(temperature = 0.3f)
        val (delegate, _) = delegateWith(
            this,
            baseState().let { it.copy(selection = it.selection.copy(modelParameters = sent)) },
        )

        delegate.onConversationCreated("c-new", isNewConversation = true, originAccount = null)

        assertThat(selectionHandoff.take("c-new")?.modelParameters).isEqualTo(sent)
    }

    @Test
    fun `a new chat started by voice tells the chat it opens`() = runTest(StandardTestDispatcher()) {
        spoken = true
        val (delegate, _) = delegateWith(this)

        delegate.onConversationCreated("c-new", isNewConversation = true, originAccount = null)

        assertThat(selectionHandoff.take("c-new")?.awaitsSpokenReply).isTrue()
    }

    @Test
    fun `a created frame that comes again keeps what the first one handed over`() = runTest(StandardTestDispatcher()) {
        spoken = true
        val (delegate, _) = delegateWith(this)

        repeat(2) { delegate.onConversationCreated("c-new", isNewConversation = true, originAccount = null) }

        assertThat(selectionHandoff.take("c-new")?.awaitsSpokenReply).isTrue()
    }

    @Test
    fun `a new chat sent without a workspace hands the notice to the chat it opens`() = runTest(StandardTestDispatcher()) {
        val (delegate, _) = delegateWith(
            this,
            baseState().copy(error = ChatNotice.CODE_WORKSPACE_SENT_WITHOUT.marker()),
        )

        delegate.onConversationCreated("c-new", isNewConversation = true, originAccount = null)

        assertThat(selectionHandoff.take("c-new")?.sentWithoutWorkspaceNotice).isTrue()
    }

    @Test
    fun `a new chat that kept its landing keeps the workspace notice there`() = runTest(StandardTestDispatcher()) {
        val (delegate, _) = delegateWith(
            this,
            baseState(isComparison = true).copy(error = ChatNotice.CODE_WORKSPACE_SENT_WITHOUT.marker()),
        )

        delegate.onConversationCreated("c-new", isNewConversation = true, originAccount = null)

        assertThat(selectionHandoff.take("c-new")?.sentWithoutWorkspaceNotice).isFalse()
    }

    @Test
    fun `a persisted abort caches the full turn with merged instances`() = runTest(StandardTestDispatcher()) {
        val (delegate, _) = delegateWith(this)

        delegate.finalArrives(AbortFrameFixtures.persistedAbortFrame().applyAbortContract())
        advanceUntilIdle()

        val turn = slot<List<Message>>()
        coVerify(exactly = 1) { messageRepository.cacheMessages(capture(turn), any()) }
        assertThat(turn.captured.map { it.messageId })
            .containsExactly(AbortFrameFixtures.USER_MESSAGE_ID, AbortFrameFixtures.RESPONSE_MESSAGE_ID)
            .inOrder()
        // The cached request is the merged copy, not the frame's skeletal one.
        assertThat(turn.captured.first().sender).isEqualTo("User")
        assertThat(turn.captured.first().createdAt).isEqualTo("t0")
        // The cached response carries the rebuilt text, matching the server's saved row.
        assertThat(turn.captured.last().text).isEqualTo("partial answer")
    }

    @Test
    fun `an unpersisted abort caches only the user message`() = runTest(StandardTestDispatcher()) {
        val (delegate, flow) = delegateWith(this)

        // applyAbortContract drops the response the server never saved; only the user turn —
        // which IS persisted on a non-early abort — reaches the cache.
        delegate.finalArrives(AbortFrameFixtures.contentlessAbortFrame().applyAbortContract())
        advanceUntilIdle()

        val turn = slot<List<Message>>()
        coVerify(exactly = 1) { messageRepository.cacheMessages(capture(turn), any()) }
        assertThat(turn.captured.map { it.messageId }).containsExactly(AbortFrameFixtures.USER_MESSAGE_ID)
        // And no phantom assistant bubble in the tree for the next send to parent onto.
        assertThat(flow.value.messages.map { it.messageId })
            .containsExactly(AbortFrameFixtures.USER_MESSAGE_ID)
    }

    @Test
    fun `an aborted turn never saves the stub conversation and re-reads the title network-first`() =
        runTest(StandardTestDispatcher()) {
            coEvery { conversationRepository.refreshConversationIfSaved(any(), any()) } returns
                Result.Success(Conversation(conversationId = AbortFrameFixtures.CONVERSATION_ID, title = "Real Title"))
            val (delegate, flow) = delegateWith(this)

            delegate.finalArrives(AbortFrameFixtures.persistedAbortFrame().applyAbortContract())
            advanceUntilIdle()

            // The frame's conversation is a stub with the hardcoded 'New Chat' title — saving it
            // would overwrite the real row (title, endpoint, model) in Room.
            coVerify(exactly = 0) { conversationRepository.saveConversation(any(), any()) }
            // Title: never generate for a stopped turn; re-read network-first (an immediate-mode
            // title that finished before the Stop exists server-side while the cache still holds
            // the placeholder).
            coVerify(exactly = 0) { conversationRepository.generateTitle(any(), any()) }
            coVerify(exactly = 1) { conversationRepository.refreshConversationIfSaved(any(), any()) }
            assertThat(flow.value.conversation.conversationTitle).isEqualTo("Real Title")
        }

    /**
     * The server's title save is gated on the request's unwind, so the first post-abort read
     * races it and can return the placeholder — the on-device symptom was a stopped first turn
     * reverting from its TitleUpdate-delivered title to "New Chat". The re-read must retry past
     * the placeholder; the retry that finds the real title also re-upserts, healing the row the
     * racing read poisoned.
     */
    @Test
    fun `the aborted title re-read retries past the placeholder`() = runTest(StandardTestDispatcher()) {
        coEvery { conversationRepository.refreshConversationIfSaved(any(), any()) } returnsMany listOf(
            Result.Success(Conversation(conversationId = AbortFrameFixtures.CONVERSATION_ID, title = "New Chat")),
            Result.Success(Conversation(conversationId = AbortFrameFixtures.CONVERSATION_ID, title = "Real Title")),
        )
        val (delegate, flow) = delegateWith(this)

        delegate.finalArrives(AbortFrameFixtures.persistedAbortFrame().applyAbortContract())
        advanceUntilIdle()

        assertThat(flow.value.conversation.conversationTitle).isEqualTo("Real Title")
        coVerify(exactly = 2) { conversationRepository.refreshConversationIfSaved(any(), any()) }
    }

    /**
     * When every read returns the placeholder (the Stop genuinely cancelled title generation
     * in flight), the in-memory title — possibly already delivered via the TitleUpdate SSE
     * event — must not be downgraded to "New Chat".
     */
    @Test
    fun `a placeholder-only title re-read never downgrades the in-memory title`() =
        runTest(StandardTestDispatcher()) {
            coEvery { conversationRepository.refreshConversationIfSaved(any(), any()) } returns
                Result.Success(Conversation(conversationId = AbortFrameFixtures.CONVERSATION_ID, title = "New Chat"))
            val state = baseState().let {
                it.copy(conversation = it.conversation.copy(conversationTitle = "History of Computing Essay"))
            }
            val (delegate, flow) = delegateWith(this, state)

            delegate.finalArrives(AbortFrameFixtures.persistedAbortFrame().applyAbortContract())
            advanceUntilIdle()

            assertThat(flow.value.conversation.conversationTitle).isEqualTo("History of Computing Essay")
            coVerify(exactly = 3) { conversationRepository.refreshConversationIfSaved(any(), any()) }
        }

    /** The post-final cache-first read can return the row cached at `created`, before the title existed. */
    @Test
    fun `a placeholder row read after a completed final keeps the shown title`() = runTest(StandardTestDispatcher()) {
        coEvery { conversationRepository.getConversation(any(), any()) } returns
            Result.Success(Conversation(conversationId = AbortFrameFixtures.CONVERSATION_ID, title = "New Chat"))
        val state = baseState().let { it.copy(conversation = it.conversation.copy(conversationTitle = "Generated Title")) }
        val (delegate, flow) = delegateWith(this, state)

        delegate.finalArrives(StreamEvent.Final())
        advanceUntilIdle()

        coVerify(exactly = 1) { conversationRepository.getConversation(any(), any()) }
        assertThat(flow.value.conversation.conversationTitle).isEqualTo("Generated Title")
    }

    /** The placeholder guard only refuses a downgrade: a final carrying a new real title still wins. */
    @Test
    fun `a completed final with a new real title replaces the shown one`() = runTest(StandardTestDispatcher()) {
        val finalConversation =
            Conversation(conversationId = AbortFrameFixtures.CONVERSATION_ID, title = "Renamed Elsewhere")
        coEvery { conversationRepository.getConversation(any(), any()) } returns Result.Success(finalConversation)
        val state = baseState().let { it.copy(conversation = it.conversation.copy(conversationTitle = "Generated Title")) }
        val (delegate, flow) = delegateWith(this, state)

        delegate.finalArrives(StreamEvent.Final(conversation = finalConversation))
        advanceUntilIdle()

        coVerify(exactly = 1) { conversationRepository.saveConversation(finalConversation, any()) }
        assertThat(flow.value.conversation.conversationTitle).isEqualTo("Renamed Elsewhere")
    }

    private fun settledErrorFrame() = StreamEvent.Final(
        conversation = Conversation(conversationId = AbortFrameFixtures.CONVERSATION_ID),
        requestMessage = optimisticUserMessage(),
        responseMessage = Message(
            messageId = "resp-err",
            conversationId = AbortFrameFixtures.CONVERSATION_ID,
            parentMessageId = AbortFrameFixtures.USER_MESSAGE_ID,
            text = "The run failed",
            error = true,
            isCreatedByUser = false,
        ),
        settledError = true,
    )

    @Test
    fun `an error turn the server never saved is shown but not stored`() = runTest(StandardTestDispatcher()) {
        val (delegate, flow) = delegateWith(this, baseState().copy(gates = FeatureGatesState(backendVersion = "0.8.9-rc1")))

        delegate.finalArrives(settledErrorFrame())
        advanceUntilIdle()

        assertThat(flow.value.messages.map { it.messageId }).contains("resp-err")
        coVerify(exactly = 0) { conversationRepository.saveConversation(any(), any()) }
        coVerify(exactly = 0) { messageRepository.cacheMessages(any(), any()) }
        coVerify(exactly = 0) { conversationRepository.generateTitle(any(), any()) }
    }

    /** A pre-rc1 server never stamps lastResponseAt, so its settled error is the saved turn it always was. */
    @Test
    fun `a settled error from a pre-rc1 server is stored as before`() = runTest(StandardTestDispatcher()) {
        val (delegate, flow) = delegateWith(this, baseState().copy(gates = FeatureGatesState(backendVersion = "0.8.8")))

        delegate.finalArrives(settledErrorFrame())
        advanceUntilIdle()

        assertThat(flow.value.messages.map { it.messageId }).contains("resp-err")
        coVerify(exactly = 1) { conversationRepository.saveConversation(any(), any()) }
        coVerify(exactly = 1) { messageRepository.cacheMessages(any(), any()) }
    }

    @Test
    fun `a stopped comparison turn finalizes in memory instead of reloading`() =
        runTest(StandardTestDispatcher()) {
            val (delegate, _) = delegateWith(this, baseState(isComparison = true))

            delegate.finalArrives(
                AbortFrameFixtures.persistedAbortFrame().applyAbortContract(),
                isComparison = true,
            )
            advanceUntilIdle()

            // The reload would race the server's post-frame persistence (emit-then-save) and
            // return the conversation without the partial — the vanishing-partial bug in
            // comparison clothes.
            verify(exactly = 0) { reloadConversation(any()) }
            coVerify(exactly = 1) { messageRepository.cacheMessages(any(), any()) }
        }

    @Test
    fun `a clean comparison final still reconciles via reload`() = runTest(StandardTestDispatcher()) {
        val (delegate, _) = delegateWith(this, baseState(isComparison = true))

        delegate.finalArrives(
            StreamEvent.Final(
                requestMessage = optimisticUserMessage(),
                responseMessage = AbortFrameFixtures.abortedResponse().copy(unfinished = false),
            ),
            isComparison = true,
        )
        advanceUntilIdle()

        verify(exactly = 1) { reloadConversation(AbortFrameFixtures.CONVERSATION_ID) }
        coVerify(exactly = 0) { messageRepository.cacheMessages(any(), any()) }
    }

    @Test
    fun `a clean comparison final shows the reply before the reload lands`() = runTest(StandardTestDispatcher()) {
        val (delegate, flow) = delegateWith(this, baseState(isComparison = true))
        val reply = AbortFrameFixtures.abortedResponse().copy(unfinished = false)

        delegate.finalArrives(
            StreamEvent.Final(requestMessage = optimisticUserMessage(), responseMessage = reply),
            isComparison = true,
        )
        advanceUntilIdle()

        // The panes draw their frozen lane text in this message's place until the attributed
        // copy arrives; with no reply in the path both would end scrolled to the question.
        assertThat(flow.value.displayMessages.map { it.message.messageId }).contains(reply.messageId)
        assertThat(flow.value.justSettledMessageId).isEqualTo(reply.messageId)
    }

    @Test
    fun `a temporary chat never caches even on a persisted abort`() = runTest(StandardTestDispatcher()) {
        val state = baseState().let {
            it.copy(conversation = it.conversation.copy(isTemporaryChat = true))
        }
        val (delegate, _) = delegateWith(this, state)

        delegate.finalArrives(AbortFrameFixtures.persistedAbortFrame().applyAbortContract())
        advanceUntilIdle()

        // SECURITY: temp-chat data-at-rest guard — no Room writes, no conversation save.
        coVerify(exactly = 0) { messageRepository.cacheMessages(any(), any()) }
        coVerify(exactly = 0) { conversationRepository.saveConversation(any(), any()) }
    }
}
