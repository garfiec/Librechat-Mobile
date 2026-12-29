package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.data.repository.DraftRepository
import com.garfiec.librechat.core.data.repository.MessageRepository
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.request.NO_PARENT
import com.garfiec.librechat.feature.chat.util.AttachedRun
import com.garfiec.librechat.feature.chat.util.branchSelectionFor
import com.garfiec.librechat.feature.chat.util.buildActiveMessagePath
import com.garfiec.librechat.feature.chat.viewmodel.ChatStateHandle
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.ConversationLoadHandle
import com.garfiec.librechat.feature.chat.viewmodel.ConversationMetaState
import com.garfiec.librechat.feature.chat.viewmodel.MessageTreeHandle
import com.garfiec.librechat.feature.chat.viewmodel.MessagesState
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.coroutines.CoroutineContext

/**
 * `loadConversation`'s `onSettled` (what Keep and continue waits on before it continues), and how its
 * Room reconcile settles a just-finalized turn or one still streaming.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ConversationLoadSettleTest {

    @Test
    fun `a load that replaces another before it settles runs its onSettled`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(dispatcher + Job())
        val fetches = ArrayDeque<CompletableDeferred<Unit>>()
        val messageRepository = mockk<MessageRepository>(relaxed = true)
        every { messageRepository.observeMessages(CONVERSATION_ID) } returns MutableStateFlow(emptyList<Message>())
        coEvery { messageRepository.getMessages(CONVERSATION_ID, any()) } coAnswers {
            CompletableDeferred<Unit>().also(fetches::addLast).await()
            Result.Success(emptyList())
        }
        val flow = MutableStateFlow(ChatUiState(conversation = ConversationMetaState(conversationId = CONVERSATION_ID)))
        val delegate = conversationLoadDelegate(ChatStateHandle(flow, scope), messageRepository, dispatcher)
        var settled = 0

        delegate.loadConversation(CONVERSATION_ID) { settled++ }
        runCurrent()
        // Another load (a stream end, a refresh) takes over while the first fetch is still out.
        delegate.loadConversation(CONVERSATION_ID)
        runCurrent()
        assertThat(settled).isEqualTo(0)

        fetches.last().complete(Unit)
        runCurrent()

        assertThat(settled).isEqualTo(1)
        scope.cancel()
    }

    @Test
    fun `a regenerate that finalizes over a pin stays on the new reply through the Room write`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(dispatcher + Job())
        val rows = listOf(
            message("u1", parentId = null, isUser = true),
            message("u2", parentId = null, isUser = true),
            message("a1", parentId = "u1"),
            message("a2", parentId = "u1"),
        )
        val reply = message("a3", parentId = "u1")
        val room = MutableStateFlow(rows)
        val messageRepository = mockk<MessageRepository>(relaxed = true)
        every { messageRepository.observeMessages(CONVERSATION_ID) } returns room
        coEvery { messageRepository.getMessages(CONVERSATION_ID, any()) } returns Result.Success(rows)
        val flow = MutableStateFlow(
            ChatUiState(
                conversation = ConversationMetaState(conversationId = CONVERSATION_ID),
                content = MessagesState(
                    messages = rows,
                    activeBranches = branchSelectionFor(rows, "a1")!!,
                    isStreaming = true,
                ),
            ),
        )
        val root = ChatStateHandle(flow, scope)
        val loader = conversationLoadDelegate(root, messageRepository, dispatcher)
        val tree = MessageTreeDelegate(MessageTreeHandle(root))
        loader.loadConversation(CONVERSATION_ID)
        runCurrent()

        tree.finalizeChatDisplay(StreamEvent.Final(responseMessage = reply))
        // Every emission until the user pages again, unconflated: one frame on the old reply is the flash.
        val shown = mutableListOf<List<String>>()
        val recording = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            flow.collect { state -> shown += state.displayMessages.map { it.message.messageId } }
        }
        runCurrent()
        // Room has not caught up with the turn yet: the finished reply must still be the one shown.
        assertThat(flow.value.displayMessages.map { it.message.messageId }).containsExactly("u1", "a3").inOrder()
        assertThat(flow.value.messages.map { it.messageId }).contains("a3")

        room.value = rows + reply
        runCurrent()
        assertThat(flow.value.displayMessages.map { it.message.messageId }).containsExactly("u1", "a3").inOrder()
        assertThat(flow.value.activeBranches).isEqualTo(mapOf(NO_PARENT to 0))
        recording.cancel()
        assertThat(shown).isNotEmpty()
        assertThat(shown.map { it.lastOrNull() }.distinct()).containsExactly("a3")

        // Paging back afterwards is the user's pin again, not undone by the turn that just settled.
        tree.switchBranch("u1", 0)
        runCurrent()
        assertThat(flow.value.displayMessages.map { it.message.messageId }).containsExactly("u1", "a1").inOrder()
        scope.cancel()
    }

    @Test
    fun `a turn finalized while the fetch was out is cached again after it`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(dispatcher + Job())
        val sent = message("u1", parentId = null, isUser = true)
        val turn = CachedTurn(listOf(sent, message("a1", parentId = "u1")), AccountId("srv:user-1"))
        var cached: CachedTurn? = null
        val messageRepository = mockk<MessageRepository>(relaxed = true)
        every { messageRepository.observeMessages(CONVERSATION_ID) } returns MutableStateFlow(emptyList<Message>())
        coEvery { messageRepository.getMessages(CONVERSATION_ID, any()) } coAnswers {
            cached = turn
            Result.Success(listOf(sent))
        }
        val flow = MutableStateFlow(ChatUiState(conversation = ConversationMetaState(conversationId = CONVERSATION_ID)))
        val delegate = conversationLoadDelegate(
            ChatStateHandle(flow, scope),
            messageRepository,
            dispatcher,
            lastCachedTurn = { cached },
        )

        delegate.loadConversation(CONVERSATION_ID)
        runCurrent()

        coVerifyOrder {
            messageRepository.getMessages(CONVERSATION_ID, any())
            messageRepository.cacheMessages(turn.messages, turn.originAccount)
        }
        scope.cancel()
    }

    @Test
    fun `a temporary chat's load shows the server's thread and writes nothing to Room`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(dispatcher + Job())
        val sent = message("u1", parentId = null, isUser = true)
        // The server re-mints the user message's id.
        val onServer = listOf(
            message("u1-server", parentId = null, isUser = true),
            message("a1", parentId = "u1-server"),
        )
        val messageRepository = mockk<MessageRepository>(relaxed = true)
        coEvery { messageRepository.fetchMessagesFull(CONVERSATION_ID) } returns Result.Success(onServer)
        val flow = MutableStateFlow(temporaryState(listOf(sent)))
        val delegate = conversationLoadDelegate(ChatStateHandle(flow, scope), messageRepository, dispatcher)
        var settled = 0

        delegate.loadConversation(CONVERSATION_ID) { settled++ }
        runCurrent()

        assertThat(flow.value.displayMessages.map { it.message.messageId }).containsExactly("u1-server", "a1").inOrder()
        assertThat(settled).isEqualTo(1)
        coVerify(exactly = 0) { messageRepository.getMessages(any(), any()) }
        coVerify(exactly = 0) { messageRepository.refreshMessages(any(), any(), any()) }
        coVerify(exactly = 0) { messageRepository.cacheMessages(any(), any()) }
        verify(exactly = 0) { messageRepository.observeMessages(any()) }
        scope.cancel()
    }

    @Test
    fun `a temporary chat's failed regenerate puts the previous reply back`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(dispatcher + Job())
        val rows = listOf(message("u1", parentId = null, isUser = true), message("a1", parentId = "u1"))
        val messageRepository = mockk<MessageRepository>(relaxed = true)
        coEvery { messageRepository.fetchMessagesFull(CONVERSATION_ID) } returns Result.Error(message = "offline")
        // The regenerate anchored the path at its parent, and the stream then failed.
        val flow = MutableStateFlow(temporaryState(rows, displayed = rows.take(1)))
        val delegate = conversationLoadDelegate(ChatStateHandle(flow, scope), messageRepository, dispatcher)

        delegate.loadConversation(CONVERSATION_ID)
        runCurrent()

        assertThat(flow.value.displayMessages.map { it.message.messageId }).containsExactly("u1", "a1").inOrder()
        scope.cancel()
    }

    @Test
    fun `a temporary chat's read that a Final overtook is dropped`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(dispatcher + Job())
        val sent = message("u1", parentId = null, isUser = true)
        val answer = CompletableDeferred<Unit>()
        val messageRepository = mockk<MessageRepository>(relaxed = true)
        coEvery { messageRepository.fetchMessagesFull(CONVERSATION_ID) } coAnswers {
            answer.await()
            Result.Success(listOf(sent))
        }
        val flow = MutableStateFlow(temporaryState(listOf(sent)))
        val root = ChatStateHandle(flow, scope)
        val delegate = conversationLoadDelegate(root, messageRepository, dispatcher)
        var settled = 0
        delegate.loadConversation(CONVERSATION_ID) { settled++ }
        runCurrent()

        MessageTreeDelegate(MessageTreeHandle(root))
            .finalizeChatDisplay(StreamEvent.Final(requestMessage = sent, responseMessage = message("a1", parentId = "u1")))
        answer.complete(Unit)
        runCurrent()

        assertThat(flow.value.displayMessages.map { it.message.messageId }).containsExactly("u1", "a1").inOrder()
        assertThat(settled).isEqualTo(1)
        scope.cancel()
    }

    @Test
    fun `a sent message stays on screen when Room emits again before the server saved it`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(dispatcher + Job())
        val saved = listOf(message("u1", parentId = null, isUser = true), message("a1", parentId = "u1"))
        val sent = message("u2", parentId = "a1", isUser = true)
        val room = MutableSharedFlow<List<Message>>(replay = 1).apply { tryEmit(saved) }
        val messageRepository = mockk<MessageRepository>(relaxed = true)
        every { messageRepository.observeMessages(CONVERSATION_ID) } returns room
        coEvery { messageRepository.getMessages(CONVERSATION_ID, any()) } returns Result.Success(saved)
        val flow = stateWith(saved)
        val delegate = conversationLoadDelegate(ChatStateHandle(flow, scope), messageRepository, dispatcher)
        delegate.loadConversation(CONVERSATION_ID)
        runCurrent()
        fun shown() = flow.value.displayMessages.map { it.message.messageId }

        flow.value = flow.value.copy(
            content = flow.value.content.copy(
                messages = saved + sent,
                displayMessages = buildActiveMessagePath(saved + sent),
                isStreaming = true,
            ),
        )
        // Another chat's write makes Room emit this chat's rows again.
        room.emit(saved)
        runCurrent()
        room.emit(saved.toList())
        runCurrent()
        assertThat(shown()).containsExactly("u1", "a1", "u2").inOrder()

        // The server's copy carries an id of its own and takes the sent one's place.
        room.emit(saved + sent.copy(messageId = "u2-server"))
        runCurrent()
        assertThat(shown()).containsExactly("u1", "a1", "u2-server").inOrder()
        scope.cancel()
    }

    @Test
    fun `an assistants conversation is marked as on a retired endpoint`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(dispatcher + Job())
        val conversations = mockk<ConversationRepository>(relaxed = true)
        coEvery { conversations.getConversation(CONVERSATION_ID, null) } returns
            Result.Success(Conversation(conversationId = CONVERSATION_ID, endpoint = "assistants", model = "gpt-4o"))
        val flow = MutableStateFlow(ChatUiState(conversation = ConversationMetaState(conversationId = CONVERSATION_ID)))
        val delegate = conversationLoadDelegate(
            ChatStateHandle(flow, scope),
            mockk(relaxed = true),
            dispatcher,
            conversations,
        )

        delegate.loadConversationModel(CONVERSATION_ID)
        runCurrent()

        assertThat(flow.value.conversation.endpointRetired).isTrue()
        scope.cancel()
    }

    /** What each server read of an ended run's thread answers, in order; the last answer repeats. */
    private class EndedRunReads(vararg val answers: Result<List<Message>>) {
        var count = 0
        fun next() = answers[minOf(count++, answers.lastIndex)]
    }

    private fun failure(status: Int?) =
        Result.Error(status?.let { ApiException(statusCode = it, message = "no") } ?: IllegalStateException("offline"))

    private fun endedRunRepository(room: MutableStateFlow<List<Message>>, reads: EndedRunReads) =
        mockk<MessageRepository>(relaxed = true).also { repository ->
            every { repository.observeMessages(CONVERSATION_ID) } returns room
            coEvery { repository.refreshMessages(CONVERSATION_ID, any(), any()) } coAnswers {
                reads.next().also { if (it is Result.Success) room.value = it.data }
            }
        }

    private fun stateWith(messages: List<Message>) = MutableStateFlow(
        ChatUiState(
            conversation = ConversationMetaState(conversationId = CONVERSATION_ID),
            content = MessagesState(messages = messages, displayMessages = buildActiveMessagePath(messages)),
        ),
    )

    @Test
    fun `an ended run whose first read fails shows its reply from a retry`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(dispatcher + Job())
        val asked = listOf(message("u1", parentId = null, isUser = true))
        val reads = EndedRunReads(failure(null), Result.Success(asked + message("a1", parentId = "u1")))
        val flow = stateWith(asked)
        val delegate =
            conversationLoadDelegate(ChatStateHandle(flow, scope), endedRunRepository(MutableStateFlow(asked), reads), dispatcher)

        delegate.loadConversation(CONVERSATION_ID, endedRun = EndedRun(null))
        runCurrent()
        assertThat(flow.value.displayMessages.map { it.message.messageId }).containsExactly("u1")
        advanceTimeBy(30_001)

        assertThat(flow.value.displayMessages.map { it.message.messageId }).containsExactly("u1", "a1").inOrder()
        advanceTimeBy(120_000)
        assertThat(reads.count).isEqualTo(2)
        scope.cancel()
    }

    @Test
    fun `an ended run is read twice more at most, and once when refused`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        for ((status, expected) in listOf<Pair<Int?, Int>>(null to 3, 503 to 3, 401 to 1, 403 to 1, 404 to 1)) {
            val scope = CoroutineScope(dispatcher + Job())
            val reads = EndedRunReads(failure(status))
            val delegate = conversationLoadDelegate(
                ChatStateHandle(stateWith(emptyList()), scope),
                endedRunRepository(MutableStateFlow(emptyList()), reads),
                dispatcher,
            )
            delegate.loadConversation(CONVERSATION_ID, endedRun = EndedRun(null))
            advanceTimeBy(300_000)
            assertThat(reads.count).isEqualTo(expected)
            scope.cancel()
        }
    }

    @Test
    fun `an ended run's retry leaves the thread alone once another reply streams`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(dispatcher + Job())
        val reads = EndedRunReads(failure(null))
        val flow = stateWith(emptyList())
        val delegate =
            conversationLoadDelegate(ChatStateHandle(flow, scope), endedRunRepository(MutableStateFlow(emptyList()), reads), dispatcher)

        delegate.loadConversation(CONVERSATION_ID, endedRun = EndedRun(null))
        runCurrent()
        flow.value = flow.value.copy(content = flow.value.content.copy(isStreaming = true))
        advanceTimeBy(120_000)

        assertThat(reads.count).isEqualTo(1)
        scope.cancel()
    }

    /**
     * A chat reopened from Room whose fetch is still out while [live], a turn this screen runs, streams.
     * [settle] is that fetch settling with [read] in Room; the emission is built on [compute].
     */
    private inner class LiveTurn(
        testScope: TestScope,
        live: MessagesState,
        compute: CoroutineDispatcher? = null,
    ) {
        private val dispatcher = StandardTestDispatcher(testScope.testScheduler)
        val scope = CoroutineScope(dispatcher + Job())
        private val fetch = CompletableDeferred<Unit>()
        private val room = MutableStateFlow(live.messages)
        val flow = MutableStateFlow(
            ChatUiState(conversation = ConversationMetaState(conversationId = CONVERSATION_ID), content = live),
        )
        private val messageRepository = mockk<MessageRepository>(relaxed = true) {
            every { observeMessages(CONVERSATION_ID) } returns room
            coEvery { getMessages(CONVERSATION_ID, any()) } coAnswers {
                fetch.await()
                Result.Success(room.value)
            }
        }
        val shown get() = flow.value.displayMessages.map { it.message.messageId }

        init {
            conversationLoadDelegate(ChatStateHandle(flow, scope), messageRepository, compute ?: dispatcher)
                .loadConversation(CONVERSATION_ID)
        }

        fun settle(read: List<Message>) {
            room.value = read
            fetch.complete(Unit)
        }
    }

    /** [rows] with a turn live: the path is cut at [anchor], as every start of a turn leaves it. */
    private fun streaming(
        rows: List<Message>,
        anchor: String,
        branches: Map<String, Int> = emptyMap(),
        attachedRun: AttachedRun? = null,
    ) = MessagesState(
        messages = rows,
        displayMessages = buildActiveMessagePath(rows, branches, anchor),
        activeBranches = branches,
        isStreaming = true,
        attachedRun = attachedRun,
    )

    private val saved = listOf(message("u1", parentId = null, isUser = true), message("a1", parentId = "u1"))
    private val sent = message("sent", parentId = "a1", isUser = true)

    @Test
    fun `the server's copy of the sent message replaces it and ends the path, over a pin`() = runTest {
        val rows = saved + message("u2", parentId = "a1", isUser = true) + message("a2", parentId = "u2")
        val turn = LiveTurn(this, streaming(rows + sent, "sent", branches = mapOf("a1" to 0)))

        turn.settle(rows + sent.copy(messageId = "sent-server"))
        runCurrent()

        assertThat(turn.shown).containsExactly("u1", "a1", "sent-server").inOrder()
        assertThat(turn.flow.value.messages.map { it.messageId }).doesNotContain("sent")
        turn.scope.cancel()
    }

    @Test
    fun `a retry with its original's parent and text is not taken for the original`() = runTest {
        val original = message("u2", parentId = "a1", isUser = true)
        val rows = saved + original + message("a2", parentId = "u2")
        val turn = LiveTurn(this, streaming(rows + original.copy(messageId = "retry"), "retry"))

        turn.settle(rows)
        runCurrent()

        assertThat(turn.shown).containsExactly("u1", "a1", "retry").inOrder()
        turn.scope.cancel()
    }

    @Test
    fun `a sent message whose parent is not in the read is shown after the history`() = runTest {
        // Sent right after a message that failed and was never saved.
        val failed = message("failed", parentId = "a1", isUser = true)
        val next = message("next", parentId = "failed", isUser = true)
        val turn = LiveTurn(this, streaming(saved + failed + next, "next"))

        turn.settle(saved)
        runCurrent()

        assertThat(turn.shown).containsExactly("u1", "a1", "next").inOrder()
        assertThat(turn.flow.value.messages.map { it.messageId }).containsExactly("u1", "a1", "next").inOrder()
        turn.scope.cancel()
    }

    @Test
    fun `a sent message stays, once, when the screen re-attached to its run`() = runTest {
        val turn = LiveTurn(
            this,
            streaming(saved + sent, "sent", attachedRun = AttachedRun(requestId = "sent-server", responseId = "reply")),
        )

        turn.settle(saved)
        runCurrent()

        assertThat(turn.shown).containsExactly("u1", "a1", "sent").inOrder()
        assertThat(turn.flow.value.messages.map { it.messageId }).containsExactly("u1", "a1", "sent").inOrder()
        turn.scope.cancel()
    }

    /** Runs [turn]'s settled read to the end, making [change] just before the screen's [step]th turn to run. */
    private fun TestScope.settleRacing(
        turn: LiveTurn,
        compute: ArrayDeque<Runnable>,
        step: Int,
        change: () -> Unit,
    ) {
        turn.settle(saved)
        runCurrent()
        var steps = 0
        while (compute.isNotEmpty()) {
            while (compute.isNotEmpty()) compute.removeFirst().run()
            if (++steps == step) change()
            runCurrent()
        }
        assertThat(steps).isAtLeast(step)
    }

    @Test
    fun `a message sent while a read is being built into a path stays`() = runTest {
        for (step in 1..2) {
            val compute = ArrayDeque<Runnable>()
            val idle = MessagesState(messages = saved, displayMessages = buildActiveMessagePath(saved))
            val turn = LiveTurn(this, idle, queueing(compute))

            settleRacing(turn, compute, step) {
                turn.flow.update { it.copy(content = streaming(saved + sent, "sent")) }
            }

            assertThat(turn.shown).containsExactly("u1", "a1", "sent").inOrder()
            turn.scope.cancel()
        }
    }

    @Test
    fun `a message un-sent while a read is being built into a path does not come back`() = runTest {
        for (step in 1..2) {
            val compute = ArrayDeque<Runnable>()
            val turn = LiveTurn(this, streaming(saved + sent, "sent"), queueing(compute))

            settleRacing(turn, compute, step) {
                MessageTreeDelegate(MessageTreeHandle(ChatStateHandle(turn.flow, turn.scope))).unsendOptimisticTurn("sent")
            }

            assertThat(turn.shown).containsExactly("u1", "a1").inOrder()
            assertThat(turn.flow.value.messages.map { it.messageId }).containsExactly("u1", "a1").inOrder()
            turn.scope.cancel()
        }
    }

    @Test
    fun `a handed-off message is shown once after a read that lacks it`() = runTest {
        val seed = message("seed", parentId = null, isUser = true)
        val turn = LiveTurn(this, streaming(listOf(seed), "seed").copy(pendingResumeUserMessage = seed))

        turn.settle(emptyList())
        runCurrent()

        assertThat(turn.shown).containsExactly("seed")
        assertThat(turn.flow.value.messages.map { it.messageId }).containsExactly("seed")
        turn.scope.cancel()
    }

    @Test
    fun `a recovered stream over an older reply shows the newer turn a read brings`() = runTest {
        val turn = LiveTurn(this, streaming(saved, "a1"))

        turn.settle(saved + message("u2", parentId = "a1", isUser = true) + message("a2", parentId = "u2"))
        runCurrent()

        assertThat(turn.shown).containsExactly("u1", "a1", "u2", "a2").inOrder()
        turn.scope.cancel()
    }

    /** A dispatcher whose work runs only when the test takes it off [queue]. */
    private fun queueing(queue: ArrayDeque<Runnable>) = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queue.addLast(block)
        }
    }

    private fun conversationLoadDelegate(
        root: ChatStateHandle,
        messageRepository: MessageRepository,
        dispatcher: CoroutineDispatcher,
        conversationRepository: ConversationRepository = mockk(relaxed = true),
        lastCachedTurn: () -> CachedTurn? = { null },
    ) = ConversationLoadDelegate(
        handle = ConversationLoadHandle(root),
        messageRepository = messageRepository,
        conversationRepository = conversationRepository,
        draftRepository = mockk<DraftRepository>(relaxed = true),
        defaultDispatcher = dispatcher,
        applyConversationModel = { false },
        onModelLoadSettled = {},
        rehydrateComparison = {},
        onMessagesSettled = {},
        currentModelSpecs = { null },
        currentAccountId = { "srv:user-1" },
        lastCachedTurn = lastCachedTurn,
    )

    private fun temporaryState(messages: List<Message>, displayed: List<Message> = messages) = ChatUiState(
        conversation = ConversationMetaState(conversationId = CONVERSATION_ID, isTemporaryChat = true),
        content = MessagesState(messages = messages, displayMessages = buildActiveMessagePath(displayed)),
    )

    private fun message(id: String, parentId: String?, isUser: Boolean = false) = Message(
        messageId = id,
        conversationId = CONVERSATION_ID,
        parentMessageId = parentId,
        text = "msg-$id",
        isCreatedByUser = isUser,
    )

    private companion object {
        const val CONVERSATION_ID = "conv-1"
    }
}
