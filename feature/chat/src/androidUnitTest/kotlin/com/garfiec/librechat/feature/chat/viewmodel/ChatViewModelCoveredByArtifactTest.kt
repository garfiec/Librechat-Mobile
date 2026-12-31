package com.garfiec.librechat.feature.chat.viewmodel

import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.preferences.ChatFontSize
import com.garfiec.librechat.core.model.preferences.ChatHeaderAlignment
import com.garfiec.librechat.core.model.preferences.ChatHeaderContent
import com.garfiec.librechat.core.model.preferences.ContextBarPlacement
import com.garfiec.librechat.core.model.preferences.StarredModelsDisplay
import com.garfiec.librechat.core.model.queuedturn.AgentQueuedTurnReceipt
import com.garfiec.librechat.core.model.queuedturn.QueuedTurnOutcome
import com.garfiec.librechat.core.model.queuedturn.QueuedTurnStatus
import com.garfiec.librechat.core.model.response.ChatStatusResponse
import com.garfiec.librechat.feature.chat.navigation.ArtifactEditor
import com.garfiec.librechat.feature.chat.navigation.ArtifactFullscreen
import com.garfiec.librechat.feature.chat.navigation.ArtifactLibrary
import com.garfiec.librechat.feature.chat.navigation.Chat
import com.garfiec.librechat.feature.chat.navigation.LibraryArtifactCode
import com.garfiec.librechat.feature.chat.navigation.LibraryArtifactEditor
import com.garfiec.librechat.feature.chat.navigation.LibraryArtifactViewer
import com.garfiec.librechat.feature.chat.navigation.NewChat
import com.garfiec.librechat.feature.chat.viewmodel.delegate.PlatformFileHandler
import com.garfiec.librechat.feature.chat.viewmodel.delegate.PlatformTts
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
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
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/** A chat's stream while its screen is stopped under a library artifact, which hears of its new versions from it. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelCoveredByArtifactTest {

    private val testDispatcher = StandardTestDispatcher()
    private val fixture = ChatViewModelTestFixture()
    private val accounts = InMemoryActiveAccountProvider(AccountState.Resolved(AccountId("srv:user-1")))
    private val fileHandler = mockk<PlatformFileHandler>(relaxed = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fixture.stubDefaults()
        with(fixture) {
            every { configRepository.endpointConfigs } returns MutableStateFlow(mapOf(ENDPOINT to EndpointConfig()))
            every { configRepository.availableModels } returns MutableStateFlow(mapOf(ENDPOINT to listOf(MODEL)))
            every { settingsDataStore.selectedMcpServers } returns flowOf(emptySet())
            every { settingsDataStore.enabledTools } returns flowOf(emptySet())
            every { serverDataStore.currentUrlFlow } returns flowOf("https://example.test")
            every { settingsDataStore.chatFontSize } returns flowOf(ChatFontSize.MEDIUM)
            every { settingsDataStore.starredModelsDisplay } returns flowOf(StarredModelsDisplay.OFF)
            every { settingsDataStore.chatHeaderContent } returns flowOf(ChatHeaderContent.TITLE)
            every { settingsDataStore.chatHeaderAlignment } returns flowOf(ChatHeaderAlignment.LEFT)
            every { settingsDataStore.contextBarPlacement } returns flowOf(ContextBarPlacement.OPTIONS_SHEET)
            every { settingsDataStore.contextGaugeExpanded } returns flowOf(false)
            coEvery { conversationRepository.getConversation(any(), any()) } returns Result.Error(message = "test")
            // buildSendSpec reads the attachment list; the relaxed factory's stub fails the List cast.
            every { platformDelegateFactory.createFileHandler(any()) } returns fileHandler
            every { fileHandler.attachedFiles } returns MutableStateFlow(emptyList())
            every { messageRepository.observeMessages(CONVERSATION_ID) } returns MutableStateFlow(emptyList())
            coEvery { messageRepository.getMessages(CONVERSATION_ID, any()) } returns Result.Success(listOf(USER))
        }
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** A chat whose reply streams [events], the way the repository hears of the artifact versions in it. */
    private fun TestScope.chatWithReply(events: Channel<StreamEvent>, isTemporary: Boolean = false): ChatViewModel {
        coEvery { fixture.chatRepository.checkStreamStatus(eq(CONVERSATION_ID), any()) } returns
            ChatStatusResponse(active = !isTemporary)
        every { fixture.chatRepository.resumeStream(CONVERSATION_ID) } answers { events.receiveAsFlow() }
        fixture.shownChat.set(listOf(CHAT))
        val vm = if (isTemporary) {
            startChatReturns(events.receiveAsFlow())
            temporaryChat().apply {
                onInputChanged(USER.text)
                sendMessage()
            }
        } else {
            fixture.build(
                defaultDispatcher = testDispatcher,
                initialConversationId = CONVERSATION_ID,
                activeAccountProvider = accounts,
            )
        }
        settle()
        assertThat(vm.uiState.value.isStreaming).isTrue()
        return vm
    }

    private fun TestScope.settle() {
        advanceTimeBy(STEP_MS)
        runCurrent()
    }

    /** Whether the reply's stream is being read: an event nobody reads stays in the channel. */
    private fun TestScope.isHeard(events: Channel<StreamEvent>): Boolean {
        events.trySend(StreamEvent.ContentDelta(chunk = "x"))
        settle()
        return events.tryReceive().isFailure
    }

    @Test
    fun `a reply goes on under the artifact opened from its chat while the app is in front`() =
        runTest(testDispatcher) {
            val events = Channel<StreamEvent>(Channel.UNLIMITED)
            val vm = chatWithReply(events)
            try {
                val viewer = LibraryArtifactViewer("a1", fromChat = true)
                val code = LibraryArtifactCode("a1", 1)
                fixture.shownChat.set(listOf(CHAT, viewer))
                vm.onStop()
                assertThat(isHeard(events)).isTrue()

                fixture.shownChat.set(listOf(CHAT, viewer, code, LibraryArtifactEditor(code, "index.html")))
                assertThat(isHeard(events)).isTrue()
                verify(exactly = 1) { fixture.replyWatchScheduler.watch(any()) }

                fixture.foreground.set(false)
                settle()
                assertThat(isHeard(events)).isFalse()

                fixture.foreground.set(true)
                settle()
                assertThat(isHeard(events)).isTrue()
                verify(exactly = 0) { fixture.replyWatchScheduler.stop(any()) }

                fixture.shownChat.set(listOf(CHAT))
                vm.onResume()
                assertThat(isHeard(events)).isTrue()
                verify(exactly = 2) { fixture.chatRepository.resumeStream(CONVERSATION_ID) }
            } finally {
                vm.viewModelScope.cancel()
            }
        }

    @Test
    fun `a temporary chat's reply goes on under its artifact and is announced to nobody`() = runTest(testDispatcher) {
        val events = Channel<StreamEvent>(Channel.UNLIMITED)
        val vm = chatWithReply(events, isTemporary = true)
        try {
            fixture.shownChat.set(listOf(CHAT, LibraryArtifactViewer("a1")))
            vm.onStop()

            assertThat(isHeard(events)).isTrue()
            verify(exactly = 0) { fixture.replyWatchScheduler.watch(any()) }
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `a reply is let go once another screen or chat covers its artifact`() = runTest(testDispatcher) {
        val events = Channel<StreamEvent>(Channel.UNLIMITED)
        val vm = chatWithReply(events)
        try {
            val viewer = LibraryArtifactViewer("a1")
            fixture.shownChat.set(listOf(CHAT, viewer))
            vm.onStop()

            fixture.shownChat.set(listOf(CHAT, viewer, Chat("another")))
            settle()
            assertThat(isHeard(events)).isFalse()

            fixture.shownChat.set(listOf(CHAT, viewer))
            settle()
            assertThat(isHeard(events)).isTrue()

            fixture.shownChat.set(listOf(NewChat()))
            settle()
            assertThat(isHeard(events)).isFalse()
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `a reply is not announced to the account switched to`() = runTest(testDispatcher) {
        val events = Channel<StreamEvent>(Channel.UNLIMITED)
        val vm = chatWithReply(events)
        try {
            fixture.shownChat.set(listOf(CHAT, LibraryArtifactViewer("a1")))
            vm.onStop()
            runCurrent()

            accounts.set(AccountId("srv:user-2"))
            fixture.shownChat.set(listOf(NewChat()))
            settle()

            assertThat(isHeard(events)).isFalse()
            verify(exactly = 1) { fixture.replyWatchScheduler.watch(any()) }
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    /** The server owns a queued follow-up: [rows] is what its list says. */
    private fun serverQueues(rows: () -> List<AgentQueuedTurnReceipt>) = with(fixture) {
        every { configRepository.detectedBackend } returns
            MutableStateFlow(DetectedBackend("0.8.8-rc3", BackendBuildClass.RC))
        every { configRepository.detectedBackendVersion } returns MutableStateFlow("0.8.8-rc3")
        every { configRepository.endpointConfigs } returns MutableStateFlow(mapOf(AGENTS to EndpointConfig()))
        every { configRepository.availableModels } returns MutableStateFlow(mapOf(AGENTS to listOf(AGENT_ID)))
        coEvery { queuedTurnRepository.isUnsupported() } returns false
        coEvery { queuedTurnRepository.list(any(), any()) } answers { QueuedTurnOutcome.Committed(rows()) }
        selectionHandoff.put(conversationId = CONVERSATION_ID, choice = ModelChoice.Raw(AGENTS, AGENT_ID))
    }

    @Test
    fun `a queued follow-up that the server starts under the artifact is followed`() = runTest(testDispatcher) {
        var turn = QUEUED_TURN
        serverQueues { listOf(turn) }
        val first = Channel<StreamEvent>(Channel.UNLIMITED)
        val vm = chatWithReply(first)
        try {
            assertThat(vm.uiState.value.messageQueue).hasSize(1)
            vm.onPause()
            fixture.shownChat.set(listOf(CHAT, LibraryArtifactViewer("a1")))
            vm.onStop()

            val second = Channel<StreamEvent>(Channel.UNLIMITED)
            every { fixture.chatRepository.resumeStream(CONVERSATION_ID) } answers { second.receiveAsFlow() }
            first.trySend(StreamEvent.Final())
            settle()
            turn = turn.copy(status = QueuedTurnStatus.ADMITTED, generationCreatedAt = EPOCH + 1)
            advanceTimeBy(POLL_MS)
            settle()

            assertThat(isHeard(second)).isTrue()
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `the server's queue is not asked in the background, and is again on return`() = runTest(testDispatcher) {
        var asked = 0
        serverQueues { listOf(QUEUED_TURN).also { asked++ } }
        val vm = chatWithReply(Channel(Channel.UNLIMITED))
        try {
            vm.onPause()
            fixture.shownChat.set(listOf(CHAT, LibraryArtifactViewer("a1")))
            vm.onStop()
            settle()

            fixture.foreground.set(false)
            settle()
            asked = 0
            advanceTimeBy(POLL_MS * 3)
            assertThat(asked).isEqualTo(0)

            fixture.foreground.set(true)
            settle()
            assertThat(asked).isGreaterThan(0)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `a reply that ends under the artifact is not read aloud, one that ends in the chat is`() = runTest(testDispatcher) {
        val tts = mockk<PlatformTts>(relaxed = true)
        every { fixture.platformDelegateFactory.createTts(any(), any(), any()) } returns tts
        for (isCovered in listOf(true, false)) {
            val events = Channel<StreamEvent>(Channel.UNLIMITED)
            val vm = chatWithReply(events)
            try {
                fixture.shownChat.set(listOf(CHAT, LibraryArtifactViewer("a1")))
                vm.onStop()
                settle()
                if (!isCovered) {
                    fixture.shownChat.set(listOf(CHAT))
                    vm.onResume()
                }
                events.trySend(StreamEvent.ContentDelta(chunk = "The answer."))
                events.trySend(StreamEvent.Final())
                settle()

                assertThat(vm.uiState.value.isStreaming).isFalse()
                verify(exactly = if (isCovered) 0 else 1) { tts.maybeAutoReadResponse(any(), "The answer.") }
            } finally {
                vm.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun `a reply is let go when any other screen covers its chat`() = runTest(testDispatcher) {
        val ownArtifact = ArtifactFullscreen("pier", version = 1, conversationId = CONVERSATION_ID)
        val ownEditor = ArtifactEditor(CONVERSATION_ID, "answer-1", index = 0, openings = listOf("<p>"), title = "Pier")
        listOf(ArtifactLibrary, ownArtifact, ownEditor).forEachIndexed { index, cover ->
            val events = Channel<StreamEvent>(Channel.UNLIMITED)
            val vm = chatWithReply(events)
            try {
                fixture.shownChat.set(listOf(CHAT, cover))
                vm.onStop()
                settle()

                assertThat(isHeard(events)).isFalse()
                verify(exactly = index + 1) { fixture.replyWatchScheduler.watch(any()) }
            } finally {
                vm.viewModelScope.cancel()
            }
        }
    }

    private fun startChatReturns(stream: Flow<StreamEvent>) {
        every {
            fixture.chatRepository.startChat(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(),
            )
        } returns stream
    }

    private fun TestScope.temporaryChat(): ChatViewModel {
        fixture.selectionHandoff.put(conversationId = CONVERSATION_ID, choice = ModelChoice.Raw(ENDPOINT, MODEL))
        val vm = fixture.build(
            defaultDispatcher = testDispatcher,
            initialConversationId = CONVERSATION_ID,
            initialIsTemporary = true,
        )
        advanceUntilIdle()
        return vm
    }

    private companion object {
        const val CONVERSATION_ID = "conv-1"
        const val ENDPOINT = "anthropic"
        const val MODEL = "claude-haiku-4-5"
        const val AGENTS = "agents"
        const val AGENT_ID = "agent_abc"
        const val STEP_MS = 1_000L
        const val POLL_MS = 3_000L
        const val EPOCH = 1_758_000_000_000L
        val QUEUED_TURN = AgentQueuedTurnReceipt(
            queuedTurnId = "qt-1",
            clientRequestId = "request-1",
            conversationId = CONVERSATION_ID,
            parentMessageId = "user-1",
            text = "Make it blue",
            status = QueuedTurnStatus.QUEUED,
            revision = 1,
            position = 1,
            expectedPredecessorCreatedAt = EPOCH,
        )
        val CHAT = Chat(CONVERSATION_ID)
        val USER = Message(
            messageId = "user-1",
            conversationId = CONVERSATION_ID,
            parentMessageId = "00000000-0000-0000-0000-000000000000",
            text = "Make a chart",
            isCreatedByUser = true,
        )
    }
}
