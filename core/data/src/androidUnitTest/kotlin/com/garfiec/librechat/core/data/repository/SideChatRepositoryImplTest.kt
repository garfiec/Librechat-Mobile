package com.garfiec.librechat.core.data.repository

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.SideChatCleanupStore
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.request.CreateMessageRequest
import com.garfiec.librechat.core.model.request.ForkConversationRequest
import com.garfiec.librechat.core.model.request.NO_PARENT
import com.garfiec.librechat.core.model.response.ForkConversationResponse
import com.garfiec.librechat.core.network.api.ConversationsApi
import com.garfiec.librechat.core.network.api.MessagesApi
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Collections

class SideChatRepositoryImplTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val account = AccountId("srv:user")
    private val accounts = InMemoryActiveAccountProvider().apply { set(account) }
    private val messagesApi = mockk<MessagesApi>()
    private val conversationsApi = mockk<ConversationsApi>(relaxed = true)
    private val chatRepository = mockk<ChatRepository>()
    private val writes: MutableList<Pair<String, CreateMessageRequest>> = Collections.synchronizedList(mutableListOf())
    private val bootstrapTemporary = slot<Boolean>()
    private val bootstrapProject = mutableListOf<String?>()
    private var ids = 0

    private val settings = SideChatTurnSettings(endpoint = "anthropic", model = "claude", chatProjectId = "proj-1")

    private val source = listOf(
        raw("u1", NO_PARENT, user = true, text = "Plan a trip"),
        raw("a1", "u1", user = false, text = "Here is a plan", toolOutput = "full output"),
        raw("u2", "a1", user = true, text = "Day 2?"),
        raw("a2", "u2", user = false, text = "Sintra"),
        raw("other", "u1", user = false, text = "A sibling reply"),
    )

    private fun TestScope.repository(): Pair<SideChatRepositoryImpl, SideChatCleanupStore> {
        val store = SideChatCleanupStore(
            PreferenceDataStoreFactory.create(scope = backgroundScope) { tmp.newFile("side.preferences_pb") },
        )
        coEvery { messagesApi.getRawMessages("main") } returns source
        coEvery { messagesApi.createMessage(any(), any()) } answers { writes += firstArg<String>() to secondArg() }
        stubBootstrap(StreamEvent.Final(conversation = Conversation(conversationId = "copy-1")))
        val repo = SideChatRepositoryImpl(
            messagesApi = messagesApi,
            conversationsApi = conversationsApi,
            chatRepository = chatRepository,
            cleanupStore = store,
            activeAccountProvider = accounts,
            dispatcher = StandardTestDispatcher(testScheduler),
            newId = { "new-${++ids}" },
        )
        return repo to store
    }

    private fun stubBootstrap(end: StreamEvent) {
        every {
            chatRepository.startChat(
                text = any(), conversationId = any(), endpoint = any(), endpointType = any(), key = any(),
                modelDisplayLabel = any(), model = any(), userMessageId = any(), parentMessageId = any(),
                agentId = any(), overrideParentMessageId = any(), responseMessageId = any(), isEdited = any(),
                isRegenerate = any(), compact = any(), isContinued = any(), webSearch = any(), files = any(),
                addedConvo = any(), ephemeralAgent = any(), isTemporary = capture(bootstrapTemporary),
                modelParams = any(), quotes = any(), spec = any(), chatProjectId = captureNullable(bootstrapProject),
                manualSkills = any(), editedContent = any(), reasoningOverride = any(), codeWorkspace = any(),
            )
        } returns flowOf(StreamEvent.Created("copy-1", "", ""), end)
    }

    @Test
    fun `a copy is a temporary chat holding the active path, chained under the root with new ids`() = runTest {
        val (repo, store) = repository()

        val copy = (repo.createCopy("main", "a2", settings) as Result.Success).data

        assertThat(bootstrapTemporary.captured).isTrue()
        assertThat(bootstrapProject.single()).isEqualTo("proj-1")
        val byParent = writes.map { it.second }.associateBy { it.parentMessageId }
        val chain = generateSequence(byParent[NO_PARENT]) { byParent[it.messageId] }.toList()
        assertThat(chain.map { it.text }).containsExactly("Plan a trip", "Here is a plan", "Day 2?", "Sintra").inOrder()
        assertThat(writes.map { it.first }.toSet()).containsExactly("copy-1")
        assertThat(chain.all { it.conversationId == "copy-1" && it.isTemporary }).isTrue()
        assertThat(chain.map { it.messageId }).containsNoneOf("u1", "a1", "u2", "a2")
        assertThat(copy).isEqualTo(SideChatCopy(account, "copy-1", chain.last().messageId, "a2", isFork = false))
        assertThat(store.pending(account)).containsExactly("copy-1")
    }

    @Test
    fun `the copy carries each message's content, files and quotes as stored`() = runTest {
        val (repo, _) = repository()

        repo.createCopy("main", "a2", settings)

        val question = writes.map { it.second }.single { it.text == source[0]["text"]?.jsonPrimitive?.content }
        assertThat(question.quotes).isEqualTo(source[0]["quotes"])
        val reply = writes.map { it.second }.single { it.text == "Here is a plan" }
        assertThat(reply.content).isEqualTo(source[1]["content"])
        assertThat(reply.files).isEqualTo(source[1]["files"])
        assertThat(reply.isCreatedByUser).isFalse()
        assertThat(reply.sender).isEqualTo("Claude")
    }

    @Test
    fun `a server without the message route gets an archived fork instead`() = runTest {
        val (repo, store) = repository()
        coEvery { messagesApi.createMessage(any(), any()) } throws ApiException(404, "Not Found")
        val fork = slot<ForkConversationRequest>()
        coEvery { conversationsApi.forkConversation(capture(fork)) } returns ForkConversationResponse(
            conversation = Conversation(conversationId = "fork-1"),
            messages = listOf(message("f1", NO_PARENT), message("f2", "f1")),
        )

        val copy = (repo.createCopy("main", "a2", settings) as Result.Success).data

        coVerify { conversationsApi.deleteConversation("copy-1") }
        coVerify { conversationsApi.archive("fork-1", true) }
        assertThat(fork.captured.messageId).isEqualTo("a2")
        assertThat(fork.captured.option).isEqualTo("directPath")
        assertThat(copy).isEqualTo(SideChatCopy(account, "fork-1", "f2", "a2", isFork = true))
        assertThat(store.pending(account)).containsExactly("fork-1")
    }

    @Test
    fun `a failed write deletes the half-made copy and reports the failure`() = runTest {
        val (repo, store) = repository()
        coEvery { messagesApi.createMessage(any(), match { it.text == "Sintra" }) } throws ApiException(500, "boom")

        val result = repo.createCopy("main", "a2", settings)

        assertThat(result).isInstanceOf(Result.Error::class.java)
        coVerify { conversationsApi.deleteConversation("copy-1") }
        coVerify(exactly = 0) { conversationsApi.forkConversation(any()) }
        assertThat(store.pending(account)).isEmpty()
    }

    @Test
    fun `a copy cut short by an account switch is kept for its own account's sweep`() = runTest {
        val (repo, store) = repository()
        coEvery { messagesApi.createMessage(any(), any()) } answers {
            accounts.set(AccountId("srv:someone-else"))
            throw ApiException(500, "boom")
        }

        assertThat(repo.createCopy("main", "a2", settings)).isInstanceOf(Result.Error::class.java)

        coVerify(exactly = 0) { conversationsApi.deleteConversation(any()) }
        assertThat(store.pending(account)).containsExactly("copy-1")
    }

    @Test
    fun `a bootstrap turn that fails writes nothing`() = runTest {
        val (repo, store) = repository()
        stubBootstrap(StreamEvent.Error("model refused"))

        val result = repo.createCopy("main", "a2", settings)

        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat(writes).isEmpty()
        assertThat(store.pending(account)).isEmpty()
    }

    @Test
    fun `a tip that isn't on the server makes no copy`() = runTest {
        val (repo, _) = repository()

        val result = repo.createCopy("main", "missing", settings)

        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat(writes).isEmpty()
    }

    @Test
    fun `a grown chat is appended under the copy's head`() = runTest {
        val (repo, _) = repository()
        val copy = SideChatCopy(account, "copy-1", "head-1", "a1", isFork = false)

        val updated = (repo.updateCopy(copy, "main", "a2", settings) as Result.Success).data

        val byParent = writes.map { it.second }.associateBy { it.parentMessageId }
        val appended = generateSequence(byParent["head-1"]) { byParent[it.messageId] }.toList()
        assertThat(appended.map { it.text }).containsExactly("Day 2?", "Sintra").inOrder()
        assertThat(writes).hasSize(2)
        assertThat(updated.headMessageId).isEqualTo(appended.last().messageId)
        assertThat(updated.sourceHeadMessageId).isEqualTo("a2")
        coVerify(exactly = 0) { conversationsApi.deleteConversation(any()) }
    }

    @Test
    fun `a tip on another branch makes a new copy and keeps the old one for its side threads`() = runTest {
        val (repo, _) = repository()
        val copy = SideChatCopy(account, "old-copy", "head-1", "a2", isFork = false)

        val updated = (repo.updateCopy(copy, "main", "other", settings) as Result.Success).data

        coVerify(exactly = 0) { conversationsApi.deleteConversation("old-copy") }
        assertThat(updated.conversationId).isEqualTo("copy-1")
        assertThat(writes.map { it.second.text }).containsExactly("Plan a trip", "A sibling reply")
    }

    @Test
    fun `the same tip leaves the copy as it is`() = runTest {
        val (repo, _) = repository()
        val copy = SideChatCopy(account, "copy-1", "head-1", "a2", isFork = false)

        assertThat((repo.updateCopy(copy, "main", "a2", settings) as Result.Success).data).isSameInstanceAs(copy)
        assertThat(writes).isEmpty()
    }

    @Test
    fun `another account's copy is left for its own sweep`() = runTest {
        val (repo, store) = repository()
        store.add(account, "copy-1")
        accounts.set(AccountId("srv:someone-else"))

        repo.discard(SideChatCopy(account, "copy-1", "h", "a2", isFork = false))

        coVerify(exactly = 0) { conversationsApi.deleteConversation(any()) }
        assertThat(store.pending(account)).containsExactly("copy-1")
    }

    @Test
    fun `the sweep deletes leftovers and keeps those the server couldn't delete`() = runTest {
        val (repo, store) = repository()
        store.add(account, "gone")
        store.add(account, "offline")
        coEvery { conversationsApi.deleteConversation("offline") } throws ApiException(503, "down")

        repo.sweepLeftovers()

        assertThat(store.pending(account)).containsExactly("offline")
    }

    private fun raw(id: String, parent: String, user: Boolean, text: String, toolOutput: String? = null): JsonObject =
        buildJsonObject {
            put("messageId", id)
            put("parentMessageId", parent)
            put("conversationId", "main")
            put("isCreatedByUser", user)
            put("text", text)
            put("sender", if (user) "User" else "Claude")
            if (user) put("quotes", JsonArray(listOf(buildJsonObject { put("text", "Day 2: Évora") })))
            if (toolOutput != null) {
                put(
                    "content",
                    JsonArray(
                        listOf(
                            buildJsonObject {
                                put("type", "tool_call")
                                put("tool_call", buildJsonObject { put("name", "search"); put("output", toolOutput) })
                            },
                        ),
                    ),
                )
                put("files", JsonArray(listOf(buildJsonObject { put("file_id", "file-1") })))
            }
            put("unknownServerField", JsonPrimitive(1))
        }

    private fun message(id: String, parent: String) = Message(messageId = id, conversationId = "fork-1", parentMessageId = parent)
}
