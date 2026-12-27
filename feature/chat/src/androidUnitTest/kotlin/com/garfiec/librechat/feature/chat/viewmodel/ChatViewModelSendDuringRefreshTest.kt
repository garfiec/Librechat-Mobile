package com.garfiec.librechat.feature.chat.viewmodel

import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.feature.chat.components.AttachedFile
import com.garfiec.librechat.feature.chat.util.AbortFrameFixtures
import com.garfiec.librechat.feature.chat.viewmodel.delegate.PlatformFileHandler
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * A message sent while the open's refresh is still out. The refresh settles while the turn is
 * live: the message stays in the thread until the turn ends, and a failure hands it back.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelSendDuringRefreshTest {

    private val testDispatcher = StandardTestDispatcher()
    private val fixture = ChatViewModelTestFixture()
    private val fileHandler = mockk<PlatformFileHandler>(relaxed = true)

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
            every { messageRepository.observeMessages(CONVERSATION_ID) } returns MutableStateFlow(listOf(user, reply))
            every { connectivityObserver.isConnected } returns MutableStateFlow(false)
        }
        coEvery { fixture.messageRepository.fetchMessagesFull(CONVERSATION_ID) } returns
            Result.Success(listOf(user, reply))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun stubStart(stream: Flow<StreamEvent>) {
        every {
            fixture.chatRepository.startChat(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(),
            )
        } returns stream
    }

    /** The open's refresh, still out: the cached thread shows and the test decides when it settles. */
    private val refresh = CompletableDeferred<Result<List<Message>>>()

    /** The live reply. Closing it with an exception is a start the server refused. */
    private val events = Channel<StreamEvent>(Channel.UNLIMITED)

    /** Opens the cached chat with its [refresh] out and [events] as every turn's stream. */
    private fun midRefresh(
        tray: List<AttachedFile> = emptyList(),
        body: TestScope.(ChatViewModel) -> Unit,
    ) = runTest(testDispatcher) {
        every { fileHandler.attachedFiles } returns MutableStateFlow(tray)
        stubStart(events.receiveAsFlow())
        coEvery { fixture.messageRepository.getMessages(CONVERSATION_ID, any()) } coAnswers { refresh.await() }
        fixture.selectionHandoff.put(conversationId = CONVERSATION_ID, choice = ModelChoice.Raw(ENDPOINT, MODEL))
        val vm = fixture.build(defaultDispatcher = testDispatcher, initialConversationId = CONVERSATION_ID)
        settle()
        assertThat(vm.uiState.value.isRefreshingMessages).isTrue()
        try {
            body(vm)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    private fun TestScope.settle() {
        advanceTimeBy(200)
        runCurrent()
    }

    private fun TestScope.sendTyped(vm: ChatViewModel) {
        vm.onInputChanged(TYPED)
        vm.sendMessage()
        settle()
        assertThat(vm.uiState.value.isStreaming).isTrue()
        assertThat(vm.uiState.value.inputText).isEmpty()
    }

    private fun TestScope.settleRefresh(vm: ChatViewModel, result: Result<List<Message>> = Result.Success(listOf(user, reply))) {
        refresh.complete(result)
        settle()
        assertThat(vm.uiState.value.isRefreshingMessages).isFalse()
        assertThat(vm.uiState.value.isStreaming).isTrue()
    }

    private fun ChatViewModel.thread(): List<String> = uiState.value.displayMessages.map { it.message.text }

    private fun assertHandedBack(vm: ChatViewModel) {
        assertThat(vm.uiState.value.isStreaming).isFalse()
        assertThat(vm.uiState.value.inputText).isEqualTo(TYPED)
        assertThat(vm.thread()).doesNotContain(TYPED)
    }

    @Test
    fun `a message sent while the open refreshes stays when the refresh succeeds`() = midRefresh { vm ->
        sendTyped(vm)
        settleRefresh(vm)
        assertThat(vm.thread()).containsExactly("Say one word", "Kappa", TYPED).inOrder()
    }

    @Test
    fun `a message sent while the open refreshes stays when the refresh fails`() = midRefresh { vm ->
        sendTyped(vm)
        settleRefresh(vm, Result.Error(message = "offline"))
        assertThat(vm.thread()).containsExactly("Say one word", "Kappa", TYPED).inOrder()
    }

    @Test
    fun `a send that fails before created after the refresh settled hands its text back`() = midRefresh { vm ->
        sendTyped(vm)
        settleRefresh(vm)
        events.trySend(StreamEvent.Error("Request failed (HTTP 302)"))
        settle()
        assertHandedBack(vm)
    }

    @Test
    fun `a send that fails after created after the refresh settled hands its text back`() = midRefresh { vm ->
        sendTyped(vm)
        events.trySend(
            StreamEvent.Created(
                conversationId = CONVERSATION_ID,
                messageId = "server-user-2",
                parentMessageId = "assistant-1",
            ),
        )
        settleRefresh(vm)
        events.trySend(StreamEvent.Error("An error occurred while processing the request: 401"))
        settle()
        assertHandedBack(vm)
    }

    @Test
    fun `a send refused after the refresh settled hands its text back`() = midRefresh { vm ->
        sendTyped(vm)
        settleRefresh(vm)
        events.close(ApiException(statusCode = 200, message = "refused", body = MESSAGE_LIMIT))
        settle()
        assertHandedBack(vm)
    }

    @Test
    fun `an early abort after the refresh settled hands the text back`() = midRefresh { vm ->
        sendTyped(vm)
        settleRefresh(vm)
        events.trySend(AbortFrameFixtures.earlyAbortFrame(userText = "frame text"))
        settle()
        assertHandedBack(vm)
    }

    @Test
    fun `a send that fails after the refresh settled gets its files and quotes back`() =
        midRefresh(tray = listOf(FILE)) { vm ->
            vm.openQuoteReply("Kappa")
            vm.submitQuoteReply()
            settle()
            assertThat(vm.uiState.value.pendingQuotes).containsExactly("Kappa")
            sendTyped(vm)
            assertThat(vm.uiState.value.pendingQuotes).isEmpty()
            settleRefresh(vm)
            events.trySend(StreamEvent.Error("Request failed (HTTP 302)"))
            settle()
            assertFileHandedBack(vm)
            assertThat(vm.uiState.value.pendingQuotes).containsExactly("Kappa")
        }

    @Test
    fun `a reply regenerated while the open refreshes stays hidden when it settles`() = midRefresh { vm ->
        vm.regenerateMessage(reply.messageId)
        settle()
        assertThat(vm.thread()).containsExactly("Say one word")
        settleRefresh(vm)
        assertThat(vm.thread()).containsExactly("Say one word")
    }

    @Test
    fun `a pull to refresh that lacks the message being sent keeps it`() = midRefresh { vm ->
        refresh.complete(Result.Success(listOf(user, reply)))
        settle()
        sendTyped(vm)
        vm.refreshMessages()
        settle()
        coVerify { fixture.messageRepository.refreshMessages(CONVERSATION_ID, any(), any()) }
        assertThat(vm.uiState.value.isStreaming).isTrue()
        assertThat(vm.thread()).containsExactly("Say one word", "Kappa", TYPED).inOrder()
    }

    /** The sent file goes back beside the text, appended so files staged since stay. */
    private fun assertFileHandedBack(vm: ChatViewModel) {
        assertThat(vm.uiState.value.inputText).isEqualTo(TYPED)
        verify(exactly = 1) { fileHandler.addPreUploadedFiles(listOf(FILE)) }
        verify(exactly = 0) { fileHandler.restoreAttachedFiles(any()) }
    }

    private companion object {
        val FILE = AttachedFile(uri = "notes.pdf", name = "notes.pdf", fileId = "file-1", uploadProgress = 1f)
        const val MESSAGE_LIMIT = """{"type":"message_limit","max":40,"limiter":"ip","windowInMinutes":1}"""
        const val CONVERSATION_ID = "conv-1"
        const val ENDPOINT = "anthropic"
        const val MODEL = "claude-haiku-4-5"
        const val TYPED = "Twenty sentences, please"
        const val NO_PARENT = "00000000-0000-0000-0000-000000000000"
    }
}
