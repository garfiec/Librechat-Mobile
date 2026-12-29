package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ChatRepository
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.data.repository.SideChatCopy
import com.garfiec.librechat.core.data.repository.SideChatRepository
import com.garfiec.librechat.core.data.repository.SideChatTurnSettings
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.preferences.SideChatStorage
import com.garfiec.librechat.core.model.request.ForkOption
import com.garfiec.librechat.core.model.response.ForkConversationResponse
import com.garfiec.librechat.feature.chat.viewmodel.SideChatError
import com.garfiec.librechat.feature.chat.viewmodel.SideChatPhase
import com.google.common.truth.Truth.assertThat
import io.mockk.Ordering
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Instant

class SideChatDelegateTest {

    private val account = AccountId("srv:user")
    private val repository = mockk<SideChatRepository>(relaxed = true)
    private val chatRepository = mockk<ChatRepository>(relaxed = true)
    private val conversationRepository = mockk<ConversationRepository>()
    private val settings = SideChatTurnSettings(endpoint = "anthropic", model = "claude", webSearch = true)
    private val firstCopy = SideChatCopy(account, "copy-1", "head-1", "a2", isFork = false)
    private var tip: String? = "a2"
    private val answeredAt = Instant.fromEpochSeconds(1_800_000_000)

    /** Every side turn's request, in order: (conversationId, parentMessageId, isTemporary, chatProjectId, webSearch). */
    private val sent = mutableListOf<List<Any?>>()
    private val sentQuotes = mutableListOf<List<String>?>()
    private var replies = mutableListOf<() -> Flow<StreamEvent>>()

    private fun TestScope.delegate(): SideChatDelegate {
        every { conversationRepository.observeConversation("main") } returns
            flowOf(Conversation(conversationId = "main", chatProjectId = "proj-1"))
        coEvery { repository.createCopy(any(), any(), any()) } returns Result.Success(firstCopy)
        every {
            chatRepository.startChat(
                text = any(), conversationId = any(), endpoint = any(), endpointType = any(), key = any(),
                modelDisplayLabel = any(), model = any(), userMessageId = any(), parentMessageId = any(),
                agentId = any(), overrideParentMessageId = any(), responseMessageId = any(), isEdited = any(),
                isRegenerate = any(), compact = any(), isContinued = any(), webSearch = any(), files = any(),
                addedConvo = any(), ephemeralAgent = any(), isTemporary = any(), modelParams = any(), quotes = any(),
                spec = any(), chatProjectId = any(), manualSkills = any(), editedContent = any(),
                reasoningOverride = any(), codeWorkspace = any(),
            )
        } answers {
            sent += listOf(arg<String?>(1), arg<String?>(8), arg<Boolean>(20), arg<String?>(24), arg<Boolean>(16))
            sentQuotes += arg<List<String>?>(22)
            replies.removeFirstOrNull()?.invoke() ?: reply("r${sent.size}")
        }
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        return SideChatDelegate(
            scope = TestScope(dispatcher),
            cleanupScope = TestScope(dispatcher),
            repository = repository,
            chatRepository = chatRepository,
            conversationRepository = conversationRepository,
            activeAccountProvider = InMemoryActiveAccountProvider().apply { set(account) },
            conversationId = { "main" },
            tipMessageId = { tip },
            turnSettings = { settings },
            now = { answeredAt },
        )
    }

    private fun reply(id: String): Flow<StreamEvent> = flowOf(
        StreamEvent.Created("copy-1", "", "", generationCreatedAt = 7L),
        StreamEvent.ContentDelta("Belém"),
        StreamEvent.Final(
            requestMessage = Message(messageId = "q-$id", conversationId = "copy-1", text = "q", isCreatedByUser = true),
            responseMessage = Message(messageId = id, conversationId = "copy-1", parentMessageId = "q-$id", text = "Belém"),
        ),
    )

    @Test
    fun `the first question makes a copy in the chat's project and asks there under its head`() = runTest {
        val side = delegate()

        side.ask("  Which neighbourhood is note 7?  ")

        coVerify { repository.createCopy("main", "a2", settings.copy(chatProjectId = "proj-1")) }
        assertThat(sent.single()).containsExactly("copy-1", "head-1", true, null, true).inOrder()
        val state = side.state.value
        assertThat(state.turns.map { it.messageId }).containsExactly("q-r1", "r1").inOrder()
        assertThat(state.phase).isEqualTo(SideChatPhase.IDLE)
        assertThat(state.pendingQuestion).isNull()
        assertThat(state.streamingText).isEmpty()
    }

    @Test
    fun `a follow-up continues the side thread in the same copy`() = runTest {
        val side = delegate()
        side.ask("first")

        side.ask("second")

        coVerify(exactly = 1) { repository.createCopy(any(), any(), any()) }
        coVerify(exactly = 0) { repository.updateCopy(any(), any(), any(), any()) }
        assertThat(sent[1][1]).isEqualTo("r1")
        assertThat(side.state.value.turns).hasSize(4)
    }

    @Test
    fun `a new side chat brings the copy up to the chat's latest reply`() = runTest {
        val side = delegate()
        side.ask("first")
        tip = "a3"
        val updated = firstCopy.copy(headMessageId = "head-2", sourceHeadMessageId = "a3")
        coEvery { repository.updateCopy(firstCopy, "main", "a3", any()) } returns Result.Success(updated)

        side.newSideChat()
        side.ask("second")

        assertThat(sent[1][1]).isEqualTo("head-2")
        assertThat(side.state.value.turns.map { it.messageId }).containsExactly("q-r2", "r2").inOrder()
    }

    @Test
    fun `an earlier side chat stays to switch back to, and continues its own thread`() = runTest {
        val side = delegate()
        side.ask("first")
        coEvery { repository.updateCopy(firstCopy, "main", "a2", any()) } returns Result.Success(firstCopy)
        side.newSideChat()
        side.ask("second")
        val firstId = side.state.value.others.single().id

        side.selectSideChat(firstId)
        side.ask("follow-up")

        val state = side.state.value
        assertThat(state.currentId).isEqualTo(firstId)
        assertThat(state.others.map { it.title }).containsExactly("q")
        assertThat(state.turns.map { it.messageId }).containsExactly("q-r1", "r1", "q-r3", "r3").inOrder()
        assertThat(sent[2][1]).isEqualTo("r1")
    }

    @Test
    fun `switching away from an empty side chat drops it`() = runTest {
        val side = delegate()
        side.ask("first")
        side.newSideChat()

        side.selectSideChat(side.state.value.others.single().id)

        assertThat(side.state.value.others).isEmpty()
        assertThat(side.state.value.turns).hasSize(2)
    }

    @Test
    fun `a replaced copy is kept for the side chats in it and deleted with the rest`() = runTest {
        val side = delegate()
        side.ask("first")
        tip = "elsewhere"
        val replacement = SideChatCopy(account, "copy-2", "head-9", "elsewhere", isFork = false)
        coEvery { repository.updateCopy(firstCopy, "main", "elsewhere", any()) } returns Result.Success(replacement)
        side.newSideChat()
        side.ask("second")

        side.release()

        coVerify { repository.discard(firstCopy) }
        coVerify { repository.discard(replacement) }
    }

    @Test
    fun `a side chat turns read-only once the chat's latest reply changes, and stays so`() = runTest {
        val side = delegate()
        side.ask("first")
        assertThat(side.state.value.lastActivity).isEqualTo(answeredAt)

        tip = "a3"
        side.onTipChanged("a3")
        assertThat(side.state.value.readOnly).isTrue()

        tip = "a2"
        side.onTipChanged("a2")
        side.ask("second")

        assertThat(side.state.value.readOnly).isTrue()
        assertThat(sent).hasSize(1)
    }

    @Test
    fun `a question asked after the chat moved on is refused before the change is reported`() = runTest {
        val side = delegate()
        side.ask("first")
        tip = "a3"

        side.ask("second")

        assertThat(side.state.value.readOnly).isTrue()
        assertThat(sent).hasSize(1)
    }

    @Test
    fun `parked side chats turn read-only too, and the switcher lists when and whether`() = runTest {
        val side = delegate()
        side.ask("first")
        side.newSideChat()

        side.onTipChanged("a3")

        val parked = side.state.value.others.single()
        assertThat(parked.readOnly).isTrue()
        assertThat(parked.lastActivity).isEqualTo(answeredAt)
        assertThat(side.state.value.readOnly).isFalse()
    }

    @Test
    fun `an empty side chat, or a missing tip, never turns read-only`() = runTest {
        val side = delegate()
        side.onTipChanged("a3")
        assertThat(side.state.value.readOnly).isFalse()

        tip = "a3"
        side.ask("first")
        side.onTipChanged(null)

        assertThat(side.state.value.readOnly).isFalse()
    }

    @Test
    fun `a reply that lands after the chat moved on leaves the side chat read-only`() = runTest {
        val side = delegate()
        replies += {
            flow {
                tip = "a3"
                emitAll(reply("r1"))
            }
        }

        side.ask("first")

        assertThat(side.state.value.turns).hasSize(2)
        assertThat(side.state.value.readOnly).isTrue()
    }

    @Test
    fun `a passage asked about opens the side chat and goes with the next question only`() = runTest {
        val side = delegate()

        assertThat(side.askBeside(" a passage ")).isTrue()
        side.askBeside("a passage")
        assertThat(side.state.value.open).isTrue()
        assertThat(side.state.value.quotes).containsExactly("a passage")

        side.ask("why?")
        side.ask("and then?")

        assertThat(sentQuotes).containsExactly(listOf("a passage"), null).inOrder()
        assertThat(side.state.value.quotes).isEmpty()
    }

    @Test
    fun `a passage asked about after the chat moved on starts a new side chat`() = runTest {
        val side = delegate()
        side.ask("first")
        tip = "a3"

        side.askBeside("a passage")

        assertThat(side.state.value.readOnly).isFalse()
        assertThat(side.state.value.turns).isEmpty()
        assertThat(side.state.value.quotes).containsExactly("a passage")
        assertThat(side.state.value.others).hasSize(1)
    }

    @Test
    fun `a failed question gives its passages back, and a full question takes no more`() = runTest {
        val side = delegate()
        coEvery { repository.createCopy(any(), any(), any()) } returns Result.Error(message = "nope")
        side.askBeside("p1")
        side.ask("why?")
        assertThat(side.state.value.quotes).containsExactly("p1")

        (2..10).forEach { assertThat(side.askBeside("p$it")).isTrue() }
        assertThat(side.askBeside("p11")).isFalse()
        assertThat(side.state.value.quotes).hasSize(10)
    }

    @Test
    fun `a copy that can't be made gives the question back`() = runTest {
        val side = delegate()
        coEvery { repository.createCopy(any(), any(), any()) } returns Result.Error(message = "nope")

        side.ask("Which neighbourhood?")

        assertThat(sent).isEmpty()
        assertThat(side.state.value.error).isEqualTo(SideChatError.NOT_STARTED)
        assertThat(side.state.value.failedQuestion).isEqualTo("Which neighbourhood?")
        assertThat(side.state.value.phase).isEqualTo(SideChatPhase.IDLE)
    }

    @Test
    fun `the concurrent-message limit reads as busy`() = runTest {
        val side = delegate()
        replies += { flow { throw ApiException(200, "refused", body = """{"type":"concurrent","limit":2}""") } }

        side.ask("Which neighbourhood?")

        assertThat(side.state.value.error).isEqualTo(SideChatError.BUSY)
        assertThat(side.state.value.failedQuestion).isEqualTo("Which neighbourhood?")
    }

    @Test
    fun `a copy the concurrent-message limit refused reads as busy`() = runTest {
        val side = delegate()
        val refusal = ApiException(200, "refused", body = """{"type":"concurrent","limit":2}""")
        coEvery { repository.createCopy(any(), any(), any()) } returns Result.Error(exception = refusal, message = "refused")

        side.ask("Which neighbourhood?")

        assertThat(side.state.value.error).isEqualTo(SideChatError.BUSY)
        assertThat(side.state.value.failedQuestion).isEqualTo("Which neighbourhood?")
    }

    @Test
    fun `a stream error fails the turn and keeps the side thread where it was`() = runTest {
        val side = delegate()
        side.ask("first")
        replies += { flowOf(StreamEvent.Error("model refused")) }

        side.ask("second")
        side.ask("third")

        assertThat(side.state.value.turns).hasSize(4)
        assertThat(sent[2][1]).isEqualTo("r1")
    }

    @Test
    fun `the sheet opens only with a reply to ask about, and a new side chat keeps it open`() = runTest {
        val side = delegate()
        tip = null
        side.open()
        assertThat(side.state.value.open).isFalse()

        tip = "a2"
        side.open()
        side.ask("first")
        side.newSideChat()
        assertThat(side.state.value.open).isTrue()
        assertThat(side.state.value.turns).isEmpty()

        side.close()
        assertThat(side.state.value.open).isFalse()
    }

    @Test
    fun `no finished reply means no side chat`() = runTest {
        val side = delegate()
        tip = null

        side.ask("anything")

        coVerify(exactly = 0) { repository.createCopy(any(), any(), any()) }
        assertThat(side.state.value.phase).isEqualTo(SideChatPhase.IDLE)
    }

    @Test
    fun `stop names the side turn's run only once the server started it`() = runTest {
        val side = delegate()
        replies += { flow { awaitCancellation() } }
        side.ask("first")
        side.stop()
        coVerify(exactly = 0) { chatRepository.abortChat(any(), any(), any(), any()) }
        side.release()

        replies += {
            flow {
                emit(StreamEvent.Created("copy-1", "", "", generationCreatedAt = 7L))
                awaitCancellation()
            }
        }
        val second = delegate()
        second.ask("again")
        second.stop()

        coVerify { chatRepository.abortChat("copy-1", true, 7L, any()) }
    }

    @Test
    fun `leaving the chat while a side reply runs stops it, then deletes the copy`() = runTest {
        replies += {
            flow {
                emit(StreamEvent.Created("copy-1", "", "", generationCreatedAt = 7L))
                awaitCancellation()
            }
        }
        val side = delegate()
        side.ask("first")

        side.release()

        coVerify(ordering = Ordering.ORDERED) {
            chatRepository.abortChat("copy-1", true, 7L, any())
            repository.discard(firstCopy)
        }
    }

    @Test
    fun `leaving the chat deletes the copy`() = runTest {
        val side = delegate()
        side.ask("first")

        side.release()

        coVerify { repository.discard(firstCopy) }
        verify(exactly = 1) {
            chatRepository.startChat(
                text = any(), conversationId = any(), endpoint = any(), endpointType = any(), key = any(),
                modelDisplayLabel = any(), model = any(), userMessageId = any(), parentMessageId = any(),
                agentId = any(), overrideParentMessageId = any(), responseMessageId = any(), isEdited = any(),
                isRegenerate = any(), compact = any(), isContinued = any(), webSearch = any(), files = any(),
                addedConvo = any(), ephemeralAgent = any(), isTemporary = any(), modelParams = any(), quotes = any(),
                spec = any(), chatProjectId = any(), manualSkills = any(), editedContent = any(),
                reasoningOverride = any(), codeWorkspace = any(),
            )
        }
    }

    @Test
    fun `the first side chats of two visits to a chat are told apart`() = runTest {
        assertThat(delegate().state.value.currentId).isNotEqualTo(delegate().state.value.currentId)
    }

    private fun stubFork(vararg ids: String) {
        val left = ids.toMutableList()
        coEvery { conversationRepository.forkConversation("main", any(), ForkOption.DIRECT_PATH) } answers {
            val id = left.removeAt(0)
            Result.Success(
                ForkConversationResponse(
                    Conversation(conversationId = id),
                    listOf(
                        Message(messageId = "$id-u", conversationId = id, text = "q", isCreatedByUser = true),
                        Message(messageId = "$id-a", conversationId = id, parentMessageId = "$id-u", text = "a"),
                    ),
                ),
            )
        }
    }

    @Test
    fun `a saved side chat is a fork that outlives the chat moving on and being left`() = runTest {
        val side = delegate()
        stubFork("fork-1")
        side.setStorage(SideChatStorage.SAVED)
        side.ask("first")
        tip = "a3"
        side.onTipChanged("a3")
        side.ask("second")

        assertThat(sent.map { it.take(3) })
            .containsExactly(listOf("fork-1", "fork-1-a", false), listOf("fork-1", "r1", false)).inOrder()
        assertThat(side.state.value.readOnly).isFalse()
        assertThat(side.openAsMain()).isEqualTo("fork-1")

        side.release()
        coVerify(exactly = 0) { repository.createCopy(any(), any(), any()) }
        coVerify(exactly = 0) { repository.discard(any()) }
    }

    @Test
    fun `each saved side chat is its own fork, and a failed first question reuses its fork`() = runTest {
        val side = delegate()
        stubFork("fork-1", "fork-2")
        side.setStorage(SideChatStorage.SAVED)
        replies += { flowOf(StreamEvent.Error("model refused")) }
        side.ask("first")
        assertThat(side.openAsMain()).isNull()
        side.ask("first again")
        side.newSideChat()
        side.ask("other")

        assertThat(sent.map { it[0] }).containsExactly("fork-1", "fork-1", "fork-2").inOrder()
    }

    @Test
    fun `a change of storage leaves a started side chat as it is`() = runTest {
        val side = delegate()
        stubFork("fork-1")
        side.ask("first")
        side.setStorage(SideChatStorage.SAVED)
        assertThat(side.state.value.saved).isFalse()
        assertThat(side.openAsMain()).isNull()

        side.newSideChat()
        assertThat(side.state.value.saved).isTrue()
        assertThat(side.state.value.storageChoice).isEqualTo(SideChatStorage.SAVED)
        side.ask("second")
        side.setStorage(SideChatStorage.TEMPORARY)
        side.selectSideChat(side.state.value.others.single().id)
        assertThat(side.state.value.saved).isFalse()
        assertThat(side.state.value.storageChoice).isEqualTo(SideChatStorage.TEMPORARY)
        assertThat(side.state.value.others.single().saved).isTrue()

        assertThat(sent.map { it[0] }).containsExactly("copy-1", "fork-1").inOrder()
        side.release()
        coVerify(exactly = 1) { repository.discard(firstCopy) }
    }

    @Test
    fun `a passage asked about after the chat moved on starts a new saved side chat`() = runTest {
        val side = delegate()
        stubFork("fork-1")
        side.setStorage(SideChatStorage.SAVED)
        side.ask("first")
        tip = "a3"

        side.askBeside("a passage")

        assertThat(side.state.value.turns).isEmpty()
        assertThat(side.state.value.others.single().readOnly).isFalse()
    }

    @Test
    fun `a saved side reply is marked seen only when it ends in an open sheet on screen`() = runTest {
        val side = delegate()
        stubFork("fork-1")
        coEvery { conversationRepository.stampReply(any(), any()) } returns Unit
        coEvery { conversationRepository.markSeen(any(), any()) } returns Result.Success(true)
        val stamped = Conversation(conversationId = "fork-1", lastResponseAt = answeredAt)
        val answer = Message(messageId = "r", conversationId = "fork-1", text = "a")
        val final = StreamEvent.Final(conversation = stamped, responseMessage = answer)
        repeat(2) { replies += { flowOf(final) } }
        side.setStorage(SideChatStorage.SAVED)
        side.onVisibilityChanged(true)
        side.ask("in a closed sheet")
        coVerify(exactly = 0) { conversationRepository.markSeen(any(), any()) }

        side.open()
        side.ask("in an open one")

        coVerify(exactly = 2) { conversationRepository.stampReply(stamped, account) }
        coVerify(exactly = 1) { conversationRepository.markSeen("fork-1", answeredAt) }
    }

    @Test
    fun `a saved side chat whose first question is refused as busy leaves no fork behind`() = runTest {
        val side = delegate()
        stubFork("fork-1", "fork-2")
        coEvery { conversationRepository.delete(any()) } returns Result.Success(Unit)
        replies += { flow { throw ApiException(429, "busy", body = """{"type":"concurrent"}""") } }
        side.setStorage(SideChatStorage.SAVED)
        side.ask("first")
        assertThat(side.state.value.error).isEqualTo(SideChatError.BUSY)
        coVerify(exactly = 1) { conversationRepository.delete("fork-1") }

        side.ask("first")
        assertThat(sent.last()[0]).isEqualTo("fork-2")
    }

    @Test
    fun `a chat with no cached row, as a temporary one, is looked up without caching it`() = runTest {
        val side = delegate()
        every { conversationRepository.observeConversation("main") } returns flowOf(null)
        coEvery { conversationRepository.fetchConversationUncached("main") } returns
            Result.Success(Conversation(conversationId = "main", chatProjectId = "proj-2"))

        side.ask("first")

        coVerify { repository.createCopy("main", "a2", settings.copy(chatProjectId = "proj-2")) }
        coVerify(exactly = 0) { conversationRepository.getConversation(any(), any()) }
    }
}
