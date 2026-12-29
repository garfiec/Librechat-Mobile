package com.garfiec.librechat.feature.chat.viewmodel

import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.error.StreamErrorType
import com.garfiec.librechat.core.model.response.ChatStatusResponse
import com.garfiec.librechat.feature.chat.components.AttachedFile
import com.garfiec.librechat.feature.chat.util.AbortFrameFixtures
import com.garfiec.librechat.feature.chat.viewmodel.delegate.PlatformFileHandler
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * A send that fails after the server's `created` milestone (#405). The server emits `created`
 * before it builds the prompt and saves the user message only afterwards, so a failure in between
 * ends a created turn the server never recorded. The post-error reload drops the optimistic
 * bubble and the composer is already cleared, so only the restore keeps the user's text.
 *
 * Also the un-send for a turn that ends before `created` (a failure or a Stop), which
 * `StreamingManagerDelegate` decides on and the ViewModel performs.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelFailedTurnRestoreTest {

    private val testDispatcher = StandardTestDispatcher()
    private val fixture = ChatViewModelTestFixture()
    private val fileHandler = mockk<PlatformFileHandler>(relaxed = true)
    private val stored = MutableStateFlow<List<Message>>(emptyList())

    private val user = Message(
        messageId = "user-1",
        conversationId = CONVERSATION_ID,
        parentMessageId = NO_PARENT,
        text = "Say one word",
        isCreatedByUser = true,
    )
    private val reply = Message(
        messageId = "assistant-1",
        conversationId = CONVERSATION_ID,
        parentMessageId = "user-1",
        text = "Kappa",
        isCreatedByUser = false,
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fixture.stubDefaults()
        with(fixture) {
            every { configRepository.endpointConfigs } returns MutableStateFlow(mapOf(ENDPOINT to EndpointConfig()))
            every { configRepository.availableModels } returns MutableStateFlow(mapOf(ENDPOINT to listOf(MODEL)))
            every { settingsDataStore.selectedMcpServers } returns flowOf(emptySet())
            every { settingsDataStore.enabledTools } returns flowOf(emptySet())
            coEvery { conversationRepository.getConversation(any(), any()) } returns Result.Error(message = "test")
            // buildSendSpec reads the attachment list; the relaxed factory's stub fails the List cast.
            every { platformDelegateFactory.createFileHandler(any()) } returns fileHandler
            every { fileHandler.attachedFiles } returns MutableStateFlow(emptyList())
            every { messageRepository.observeMessages(CONVERSATION_ID) } returns stored
            every { connectivityObserver.isConnected } returns MutableStateFlow(false)
        }
        stored.value = listOf(user, reply)
        coEvery { fixture.messageRepository.getMessages(CONVERSATION_ID, any()) } returns
            Result.Success(listOf(user, reply))
        coEvery { fixture.messageRepository.fetchMessagesFull(CONVERSATION_ID) } returns
            Result.Success(listOf(user, reply))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun kotlinx.coroutines.test.TestScope.sendFailingAfterCreated(
        error: StreamEvent.Error,
        serverAfterFailure: List<Message>,
        tray: List<AttachedFile> = emptyList(),
    ): ChatViewModel = sendStreaming(
        StreamEvent.Created(
            conversationId = CONVERSATION_ID,
            messageId = "server-user-2",
            parentMessageId = "assistant-1",
        ),
        error,
        serverAfterFailure = serverAfterFailure,
        tray = tray,
    )

    private fun kotlinx.coroutines.test.TestScope.sendStreaming(
        vararg events: StreamEvent,
        serverAfterFailure: List<Message> = listOf(user, reply),
        tray: List<AttachedFile> = emptyList(),
    ): ChatViewModel = send(flowOf(*events), serverAfterFailure, tray = tray)

    /**
     * A send the server's middleware refused: the start POST itself throws, the way `ChatApi`
     * raises a `denyRequest` body. The stream never emits, so this reaches the delegate's
     * flow-exception path rather than the in-band error the other cases use.
     */
    private fun kotlinx.coroutines.test.TestScope.sendRefused(
        refusalText: String,
        serverAfterFailure: List<Message>,
        conversationId: String? = CONVERSATION_ID,
        temporary: Boolean = false,
    ): ChatViewModel = send(
        flow { throw ApiException(statusCode = 200, message = "refused", body = refusalText) },
        serverAfterFailure,
        conversationId,
        temporary,
    )

    private fun kotlinx.coroutines.test.TestScope.send(
        stream: Flow<StreamEvent>,
        serverAfterFailure: List<Message>,
        conversationId: String? = CONVERSATION_ID,
        temporary: Boolean = false,
        tray: List<AttachedFile> = emptyList(),
        settle: () -> Unit = { advanceUntilIdle() },
    ): ChatViewModel {
        every { fileHandler.attachedFiles } returns MutableStateFlow(tray)
        every {
            fixture.chatRepository.startChat(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(),
            )
        } returns stream
        conversationId?.let { fixture.selectionHandoff.put(conversationId = it, choice = ModelChoice.Raw(ENDPOINT, MODEL)) }
        val vm = fixture.build(
            defaultDispatcher = testDispatcher,
            initialConversationId = conversationId,
            initialIsTemporary = temporary,
        )
        advanceUntilIdle()
        // The post-error reload: Room then holds whatever the server kept.
        coEvery { fixture.messageRepository.getMessages(CONVERSATION_ID, any()) } coAnswers {
            stored.value = serverAfterFailure
            Result.Success(serverAfterFailure)
        }
        // A temporary chat reads the same server copy into memory only.
        coEvery { fixture.messageRepository.fetchMessagesFull(CONVERSATION_ID) } returns Result.Success(serverAfterFailure)
        // A new chat has no handoff to take its selection from.
        if (conversationId == null) vm.onModelSelected(ENDPOINT, MODEL)
        vm.onInputChanged(TYPED)
        vm.sendMessage()
        settle()
        return vm
    }

    /** An open stream keeps ticking, so the clock moves by a fixed step: it never goes idle. */
    private fun kotlinx.coroutines.test.TestScope.settleOpenStream() {
        advanceTimeBy(1_000)
        runCurrent()
    }

    /** Stop while the start is unanswered: the server has no job to abort and reports none running. */
    private fun kotlinx.coroutines.test.TestScope.stopUnanswered(
        conversationId: String? = CONVERSATION_ID,
        tray: List<AttachedFile> = emptyList(),
    ): ChatViewModel {
        val vm = send(
            MutableSharedFlow(),
            serverAfterFailure = listOf(user, reply),
            conversationId = conversationId,
            tray = tray,
            settle = { settleOpenStream() },
        )
        // Only now: opening the chat reads the status too.
        coEvery { fixture.chatRepository.abortChat(any(), any(), any(), any()) } returns
            Result.Error(message = "Job not found")
        coEvery { fixture.chatRepository.checkStreamStatus(any(), any()) } returns ChatStatusResponse(active = false)
        assertThat(vm.uiState.value.isStreaming).isTrue()
        vm.stopGeneration()
        settleOpenStream()
        return vm
    }

    @Test
    fun `a refusal of the chat's spec opens the model picker`() = runTest(testDispatcher) {
        for (refusal in listOf("Invalid model spec", "Model spec mismatch", "No model spec selected")) {
            val vm = sendRefused(refusal, serverAfterFailure = listOf(user))
            try {
                assertThat(vm.uiState.value.showModelSheet).isTrue()
                assertThat(vm.uiState.value.sendBlockReason).isEqualTo(SendBlockReason.SelectModel)
            } finally {
                vm.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun `any other refusal leaves the model picker closed`() = runTest(testDispatcher) {
        val vm = sendRefused("Illegal model request", serverAfterFailure = listOf(user))
        try {
            assertThat(vm.uiState.value.showModelSheet).isFalse()
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `a created turn the server never saved hands its text back to the composer`() = runTest(testDispatcher) {
        val vm = sendFailingAfterCreated(
            StreamEvent.Error("An error occurred while processing the request: 401"),
            serverAfterFailure = listOf(user, reply),
        )
        try {
            val state = vm.uiState.value
            assertThat(state.isStreaming).isFalse()
            assertThat(state.error).isNotNull()
            assertThat(state.inputText).isEqualTo(TYPED)
            assertThat(state.displayMessages.map { it.message.text }).doesNotContain(TYPED)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `a created turn the server did save stays in the thread and out of the composer`() =
        runTest(testDispatcher) {
            // Saved under the server's own id (rc3+ does not adopt the client's), matched on content.
            val saved = Message(
                messageId = "server-user-2",
                conversationId = CONVERSATION_ID,
                parentMessageId = "assistant-1",
                text = TYPED,
                isCreatedByUser = true,
            )
            val vm = sendFailingAfterCreated(
                StreamEvent.Error("An error occurred while processing the request: 401"),
                serverAfterFailure = listOf(user, reply, saved),
            )
            try {
                val state = vm.uiState.value
                assertThat(state.inputText).isEmpty()
                assertThat(state.displayMessages.map { it.message.text }).contains(TYPED)
            } finally {
                vm.viewModelScope.cancel()
            }
        }

    @Test
    fun `a network error leaves the composer alone - the run may still be live`() = runTest(testDispatcher) {
        val vm = sendFailingAfterCreated(
            StreamEvent.Error("Connection lost", isNetworkError = true),
            serverAfterFailure = listOf(user, reply),
        )
        try {
            assertThat(vm.uiState.value.inputText).isEmpty()
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `a turn that fails before created is un-sent and its text handed back`() = runTest(testDispatcher) {
        val vm = sendStreaming(StreamEvent.Error("Request failed (HTTP 302)"))
        try {
            val state = vm.uiState.value
            assertThat(state.isStreaming).isFalse()
            assertThat(state.error).isNotNull()
            assertThat(state.inputText).isEqualTo(TYPED)
            assertThat(state.displayMessages.map { it.message.text }).doesNotContain(TYPED)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `an early abort restores the optimistic message's own text, not the frame's`() = runTest(testDispatcher) {
        val vm = sendStreaming(AbortFrameFixtures.earlyAbortFrame(userText = "frame text"))
        try {
            val state = vm.uiState.value
            assertThat(state.isStreaming).isFalse()
            assertThat(state.inputText).isEqualTo(TYPED)
            assertThat(state.displayMessages.map { it.message.text }).doesNotContain(TYPED)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `a refusal the server saved stays in the thread under its error, composer empty`() =
        runTest(testDispatcher) {
            // denyRequest persists the refused message, then the error turn carrying the payload.
            val saved = Message(
                messageId = "refused-user",
                conversationId = CONVERSATION_ID,
                parentMessageId = "assistant-1",
                text = TYPED,
                isCreatedByUser = true,
            )
            val errorTurn = Message(
                messageId = "refused-error",
                conversationId = CONVERSATION_ID,
                parentMessageId = "refused-user",
                text = MESSAGE_LIMIT,
                isCreatedByUser = false,
                error = true,
            )
            val vm = sendRefused(MESSAGE_LIMIT, serverAfterFailure = listOf(user, reply, saved, errorTurn))
            try {
                val state = vm.uiState.value
                assertThat(state.isStreaming).isFalse()
                assertThat(state.error).isEqualTo(StreamErrorType.MESSAGE_LIMIT.marker)
                assertThat(state.inputText).isEmpty()
                assertThat(state.displayMessages.map { it.message.text }).contains(TYPED)
            } finally {
                vm.viewModelScope.cancel()
            }
        }

    @Test
    fun `a refusal the server did not save hands the text back`() = runTest(testDispatcher) {
        // A conversation id with no real parent: denyRequest's save gate is closed.
        val vm = sendRefused(MESSAGE_LIMIT, serverAfterFailure = listOf(user, reply))
        try {
            val state = vm.uiState.value
            assertThat(state.error).isEqualTo(StreamErrorType.MESSAGE_LIMIT.marker)
            assertThat(state.inputText).isEqualTo(TYPED)
            assertThat(state.displayMessages.map { it.message.text }).doesNotContain(TYPED)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `a message limit that says how long to wait is told to the user`() = runTest(testDispatcher) {
        // What a v0.8.8 limiter actually sends: getRateLimitReset's fields spread into the payload.
        val vm = sendRefused(MESSAGE_LIMIT_WITH_RETRY, serverAfterFailure = emptyList(), conversationId = null)
        try {
            assertThat(vm.uiState.value.error).isEqualTo(ChatNotice.MESSAGE_LIMIT_RETRY.marker(45L))
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `a refused new chat is un-sent and its text handed back`() = runTest(testDispatcher) {
        val vm = sendRefused(BAN, serverAfterFailure = emptyList(), conversationId = null)
        try {
            val state = vm.uiState.value
            assertThat(state.isStreaming).isFalse()
            assertThat(state.error).isEqualTo(StreamErrorType.BAN.marker)
            assertThat(state.inputText).isEqualTo(TYPED)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `a refused temporary chat keeps the server's copy, like a saved one`() =
        runTest(testDispatcher) {
            // denyRequest saves a temporary chat's refused message too, flagged temporary.
            val saved = Message(
                messageId = "refused-user",
                conversationId = CONVERSATION_ID,
                parentMessageId = "assistant-1",
                text = TYPED,
                isCreatedByUser = true,
            )
            val errorTurn = Message(
                messageId = "refused-error",
                conversationId = CONVERSATION_ID,
                parentMessageId = "refused-user",
                text = MODERATION,
                isCreatedByUser = false,
                error = true,
            )
            val vm = sendRefused(
                MODERATION,
                serverAfterFailure = listOf(user, reply, saved, errorTurn),
                temporary = true,
            )
            try {
                val state = vm.uiState.value
                assertThat(state.error).isEqualTo(StreamErrorType.MODERATION.marker)
                assertThat(state.inputText).isEmpty()
                assertThat(state.displayMessages.map { it.message.text }).contains(TYPED)
            } finally {
                vm.viewModelScope.cancel()
            }
        }

    @Test
    fun `a refusal naming an unknown code is a localizable notice, not English or JSON`() =
        runTest(testDispatcher) {
            val vm = sendRefused(UNKNOWN_REFUSAL, serverAfterFailure = emptyList(), conversationId = null)
            try {
                assertThat(vm.uiState.value.error).isEqualTo(ChatNotice.SEND_REFUSED.marker())
            } finally {
                vm.viewModelScope.cancel()
            }
        }

    /** The 400 the content filter answers a chat POST with (v0.8.9-rc1), as the validator raises it. */
    private fun contentFilterBlock(message: String?) = ApiException(
        statusCode = 400,
        message = message ?: "content_filter_block",
        body = if (message == null) {
            """{"error":"content_filter_block","source":"message","field":"text"}"""
        } else {
            """{"error":"content_filter_block","message":"$message","source":"message","field":"text"}"""
        },
        serverAuthored = true,
    )

    @Test
    fun `a content-filter block shows the filter's sentence and hands the text back`() = runTest(testDispatcher) {
        val sentence = "Submitted content contains a email address. Remove it and try again."
        val vm = send(flow { throw contentFilterBlock(sentence) }, serverAfterFailure = listOf(user, reply))
        try {
            val state = vm.uiState.value
            assertThat(state.isStreaming).isFalse()
            assertThat(state.error).isEqualTo(sentence)
            assertThat(state.inputText).isEqualTo(TYPED)
            assertThat(state.displayMessages.map { it.message.text }).doesNotContain(TYPED)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `a content-filter block with no sentence is a notice, never its code`() = runTest(testDispatcher) {
        val vm = send(flow { throw contentFilterBlock(null) }, serverAfterFailure = listOf(user, reply))
        try {
            assertThat(vm.uiState.value.error).isEqualTo(ChatNotice.CONTENT_BLOCKED.marker())
            assertThat(vm.uiState.value.inputText).isEqualTo(TYPED)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `a start refused because the agent is gone draws its error in the thread`() = runTest(testDispatcher) {
        val gone = ApiException(
            statusCode = 404,
            message = "agent not found",
            body = """{"error":"Not Found","message":"agent not found","type":"agent_not_found"}""",
            serverAuthored = true,
        )
        val vm = send(flow { throw gone }, serverAfterFailure = listOf(user, reply))
        try {
            val state = vm.uiState.value
            assertThat(state.startRefusal).isEqualTo(StreamErrorType.AGENT_NOT_FOUND.marker)
            assertThat(state.error).isNull()
            assertThat(state.inputText).isEqualTo(TYPED)
            // The agent list is re-read, so the next new chat doesn't open on the gone agent.
            coVerify { fixture.agentRepository.invalidateAgents() }
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    /** The sent file goes back beside the text, appended so files staged since stay. */
    private fun assertFileHandedBack(vm: ChatViewModel) {
        assertThat(vm.uiState.value.inputText).isEqualTo(TYPED)
        verify(exactly = 1) { fileHandler.addPreUploadedFiles(listOf(FILE)) }
        verify(exactly = 0) { fileHandler.restoreAttachedFiles(any()) }
    }

    @Test
    fun `a send whose start is refused before created gets its files back`() = runTest(testDispatcher) {
        val vm = send(
            flow { throw ApiException(statusCode = 404, message = "agent not found") },
            serverAfterFailure = emptyList(),
            conversationId = null,
            tray = listOf(FILE),
        )
        try {
            assertFileHandedBack(vm)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `an early abort hands the files back with the text`() = runTest(testDispatcher) {
        val vm = sendStreaming(AbortFrameFixtures.earlyAbortFrame(userText = "frame text"), tray = listOf(FILE))
        try {
            assertFileHandedBack(vm)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `a created turn the server never saved hands its files back`() = runTest(testDispatcher) {
        val vm = sendFailingAfterCreated(
            StreamEvent.Error("An error occurred while processing the request: 401"),
            serverAfterFailure = listOf(user, reply),
            tray = listOf(FILE),
        )
        try {
            assertFileHandedBack(vm)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `a stop the server refused before created un-sends the turn and hands its text back`() =
        runTest(testDispatcher) {
            val vm = stopUnanswered()
            try {
                val state = vm.uiState.value
                assertThat(state.isStreaming).isFalse()
                assertThat(state.displayMessages.map { it.message.text }).doesNotContain(TYPED)
                assertThat(state.inputText).isEqualTo(TYPED)
            } finally {
                vm.viewModelScope.cancel()
            }
        }

    @Test
    fun `the send after an unanswered stop follows the last saved reply`() = runTest(testDispatcher) {
        val vm = stopUnanswered()
        try {
            val parents = mutableListOf<String?>()
            every {
                fixture.chatRepository.startChat(
                    any(), any(), any(), any(), any(), any(), any(), any(), captureNullable(parents), any(),
                    any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                    any(),
                )
            } returns MutableSharedFlow()
            vm.onInputChanged("Another question")
            vm.sendMessage()
            settleOpenStream()

            assertThat(parents).containsExactly("assistant-1")
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `a failed stop of an unanswered new chat hands its text back`() = runTest(testDispatcher) {
        val vm = stopUnanswered(conversationId = null)
        try {
            assertThat(vm.uiState.value.isStreaming).isFalse()
            assertThat(vm.uiState.value.inputText).isEqualTo(TYPED)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `a stop the server refused before created hands the files back`() = runTest(testDispatcher) {
        val vm = stopUnanswered(tray = listOf(FILE))
        try {
            assertFileHandedBack(vm)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    private companion object {
        val FILE = AttachedFile(uri = "notes.pdf", name = "notes.pdf", fileId = "file-1", uploadProgress = 1f)
        const val MESSAGE_LIMIT = """{"type":"message_limit","max":40,"limiter":"ip","windowInMinutes":1}"""
        const val MESSAGE_LIMIT_WITH_RETRY =
            """{"type":"message_limit","max":40,"limiter":"ip","windowInMinutes":1,"resetAt":1,"retryAfterSeconds":45}"""
        const val BAN = """{"type":"ban"}"""
        const val MODERATION = """{"type":"moderation"}"""
        const val UNKNOWN_REFUSAL = """{"type":"some_future_violation"}"""
        const val CONVERSATION_ID = "conv-1"
        const val ENDPOINT = "anthropic"
        const val MODEL = "claude-haiku-4-5"
        const val TYPED = "Twenty sentences, please"
        const val NO_PARENT = "00000000-0000-0000-0000-000000000000"
    }
}
