package com.garfiec.librechat.core.data.prefetch

import com.garfiec.librechat.core.common.conversation.OpenConversationRegistry
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.lifecycle.ForegroundSignal
import com.garfiec.librechat.core.common.network.isPrefetch
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.AppPreferences
import com.garfiec.librechat.core.data.datastore.PreferenceStore
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.data.db.dao.ConversationDao
import com.garfiec.librechat.core.data.db.dao.MessageDao
import com.garfiec.librechat.core.data.db.dao.PrefetchCandidate
import com.garfiec.librechat.core.data.db.dao.PrefetchWatermarkDao
import com.garfiec.librechat.core.data.db.entity.PrefetchWatermarkEntity
import com.garfiec.librechat.core.data.mapper.toEntity
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.data.repository.MessageRepository
import com.garfiec.librechat.core.data.repository.ToolCallPartRef
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.content.AgentToolCall
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.model.prefetch.PrefetchDepth
import com.garfiec.librechat.core.network.client.ServerUrlProvider
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration.Companion.hours

/**
 * The prefetcher's behaviour under load and failure, on virtual time.
 *
 * These are the properties that decide whether the feature is a good citizen rather than whether it
 * works: how hard it leans on the server, what it does when told to slow down, and when it gives up.
 * All of them are invisible in a functional test that only asks whether the cache got warm.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PrefetchEngineTest {

    private val account = AccountId("srv:user-a")

    private val conversationDao = mockk<ConversationDao>(relaxed = true)
    private val messageDao = mockk<MessageDao>(relaxed = true)
    private val watermarkDao = mockk<PrefetchWatermarkDao>(relaxed = true)
    private val messageRepository = mockk<MessageRepository>()
    private val conversationRepository = mockk<ConversationRepository>()
    private val configRepository = mockk<ConfigRepository>(relaxed = true)
    private val agentRepository = mockk<AgentRepository>(relaxed = true)
    private val openConversationRegistry = OpenConversationRegistry()
    private val settingsDataStore = mockk<SettingsDataStore>(relaxed = true)
    private val preferenceStore = mockk<PreferenceStore>(relaxed = true)
    private val attachmentWarmer = mockk<AttachmentWarmer>(relaxed = true)
    private val serverUrlProvider = object : ServerUrlProvider {
        override fun getBaseUrl(): String = "https://chat.example.com"
    }

    // Foreground by default: pacing differs between the two, so every test that isn't about pacing
    // should exercise the polite gap the user actually sees.
    private val foregroundSignal = ForegroundSignal().apply { set(true) }

    @Before
    fun setup() {
        coEvery { conversationRepository.loadNextPage(any(), any(), any(), any(), any(), any()) } returns
            Result.Success(null)
        coEvery { configRepository.fetchEndpoints() } returns Result.Success(emptyMap())
        coEvery { configRepository.fetchModels() } returns Result.Success(emptyMap())
        coEvery { agentRepository.getAgents(any()) } returns Result.Success(emptyList())
        coEvery { watermarkDao.allForAccount(any()) } returns emptyList()
        coEvery { conversationDao.pinnedForPrefetch(any()) } returns emptyList()
        coEvery { conversationDao.conversationIdsOlderThan(any(), any()) } returns emptyList()
        every { preferenceStore.observe(AppPreferences.PrefetchAttachments) } returns flowOf(false)
        every { preferenceStore.observe(AppPreferences.PrefetchDepthSetting) } returns flowOf(PrefetchDepth.DEFAULT)
        every { attachmentWarmer.isSupported } returns false
        // Explicitly "never refreshed". A relaxed mock answers 0L here, not null, and against
        // runTest's clock — which starts at 0 — that reads as "refreshed this instant" and silently
        // skips the list stage in every test that isn't about the skip.
        coEvery { settingsDataStore.prefetchListRefreshedAt(any()) } returns null
    }

    private fun TestScope.engine() = PrefetchEngine(
        conversationDao = conversationDao,
        messageDao = messageDao,
        watermarkDao = watermarkDao,
        messageRepository = messageRepository,
        conversationRepository = conversationRepository,
        configRepository = configRepository,
        agentRepository = agentRepository,
        policy = PrefetchPolicy(),
        openConversationRegistry = openConversationRegistry,
        attachmentWarmer = attachmentWarmer,
        settingsDataStore = settingsDataStore,
        preferenceStore = preferenceStore,
        serverUrlProvider = serverUrlProvider,
        foregroundSignal = foregroundSignal,
        ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        // The scheduler's own time source, so elapsedNow() follows virtual time.
        timeSource = testScheduler.timeSource,
        nowMillis = { currentTime },
    )

    private fun stubRecent(vararg ids: String) {
        coEvery { conversationDao.recentForPrefetch(any(), any()) } returns
            ids.mapIndexed { index, id -> PrefetchCandidate(id, updatedAt = 100L + index, pinned = false) }
    }

    private fun rateLimited(retryAfterSeconds: Long?) = Result.Error(
        exception = ApiException(
            statusCode = 429,
            message = "slow down",
            retryAfterSeconds = retryAfterSeconds,
        ),
    )

    /**
     * The prologue is what a short pass spends itself on. At the deepest setting it is eight pages,
     * and a user who idles in bursts would re-pay it every time and never reach the message stage.
     */
    @Test
    fun `a list refresh completed moments ago is not repeated`() = runTest {
        coEvery { settingsDataStore.prefetchListRefreshedAt(any()) } returns currentTime
        stubRecent("a")
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } returns Result.Success(emptyList())

        engine().run(account)

        coVerify(exactly = 0) { conversationRepository.loadNextPage(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `an old list refresh is repeated`() = runTest {
        coEvery { settingsDataStore.prefetchListRefreshedAt(any()) } returns
            currentTime - 1.hours.inWholeMilliseconds
        stubRecent("a")
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } returns Result.Success(emptyList())

        engine().run(account)

        coVerify(atLeast = 1) { conversationRepository.loadNextPage(any(), any(), any(), any(), any(), any()) }
    }

    /**
     * Recording a partial run would let the skip suppress the very refresh that never finished,
     * leaving selection reading timestamps the list stage never brought up to date.
     */
    @Test
    fun `a list refresh cut short is not recorded`() = runTest {
        coEvery { settingsDataStore.prefetchListRefreshedAt(any()) } returns null
        coEvery { conversationRepository.loadNextPage(any(), any(), any(), any(), any(), any()) } returns
            Result.Error(exception = ApiException(statusCode = 500, message = "boom"))
        stubRecent("a")
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } returns Result.Success(emptyList())

        engine().run(account)

        coVerify(exactly = 0) { settingsDataStore.recordPrefetchListRefreshed(any(), any()) }
    }

    @Test
    fun `a completed list refresh is recorded`() = runTest {
        coEvery { settingsDataStore.prefetchListRefreshedAt(any()) } returns null
        stubRecent("a")
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } returns Result.Success(emptyList())

        engine().run(account)

        coVerify(exactly = 1) { settingsDataStore.recordPrefetchListRefreshed(account.value, any()) }
    }

    @Test
    fun `pacing waits five times the observed latency between requests`() = runTest {
        stubRecent("a", "b")
        val callTimes = mutableListOf<Long>()
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } coAnswers {
            callTimes += currentTime
            delay(REQUEST_MILLIS)
            Result.Success(emptyList<Message>())
        }

        engine().run(account)

        assertThat(callTimes).hasSize(2)
        assertThat(callTimes[1] - callTimes[0])
            .isEqualTo(REQUEST_MILLIS + REQUEST_MILLIS * PrefetchEngine.PACE_FACTOR)
    }

    /**
     * Off screen the proportional gap is what would make a pass outlive the window it was given, so
     * it collapses to the floor. This is the difference between a scheduled run warming the whole
     * configured depth and warming a fraction of it.
     */
    @Test
    fun `pacing holds only the floor when the app is off screen`() = runTest {
        foregroundSignal.set(false)
        stubRecent("a", "b")
        val callTimes = mutableListOf<Long>()
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } coAnswers {
            callTimes += currentTime
            delay(REQUEST_MILLIS)
            Result.Success(emptyList<Message>())
        }

        engine().run(account)

        assertThat(callTimes).hasSize(2)
        assertThat(callTimes[1] - callTimes[0]).isEqualTo(REQUEST_MILLIS + PrefetchEngine.MIN_PACE_MILLIS)
    }

    /**
     * Read live, not captured once per pass: someone who opens the app mid-pass is competing with it
     * for the connection from that moment, not from the next one.
     */
    @Test
    fun `returning to the foreground restores the polite gap within the same pass`() = runTest {
        foregroundSignal.set(false)
        stubRecent("a", "b", "c")
        val callTimes = mutableListOf<Long>()
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } coAnswers {
            callTimes += currentTime
            // The user comes back while the first request is in flight.
            if (callTimes.size == 1) foregroundSignal.set(true)
            delay(REQUEST_MILLIS)
            Result.Success(emptyList<Message>())
        }

        engine().run(account)

        assertThat(callTimes).hasSize(3)
        assertThat(callTimes[1] - callTimes[0])
            .isEqualTo(REQUEST_MILLIS + REQUEST_MILLIS * PrefetchEngine.PACE_FACTOR)
    }

    /**
     * The engine calls the ordinary repositories, so the exemption has to be applied by the engine
     * itself. Without it the first request counts as user activity, closes the gate that permits the
     * pass, and the prefetcher deadlocks against itself — silently.
     */
    @Test
    fun `every prefetch request runs marked as prefetch work`() = runTest {
        stubRecent("a")
        // A real fake, not a mock: MockK invokes `coAnswers` through its own continuation, which does
        // not carry the caller's coroutine context — so a mock here would report "unmarked" no matter
        // what the engine does, and this test would fail on correct code.
        val recordingRepository = MarkerRecordingMessageRepository()
        val engine = PrefetchEngine(
            conversationDao = conversationDao,
            messageDao = messageDao,
            watermarkDao = watermarkDao,
            messageRepository = recordingRepository,
            conversationRepository = conversationRepository,
            configRepository = configRepository,
            agentRepository = agentRepository,
            policy = PrefetchPolicy(),
            openConversationRegistry = openConversationRegistry,
            attachmentWarmer = attachmentWarmer,
            settingsDataStore = settingsDataStore,
            preferenceStore = preferenceStore,
            serverUrlProvider = serverUrlProvider,
        foregroundSignal = foregroundSignal,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            timeSource = testScheduler.timeSource,
            nowMillis = { currentTime },
        )

        engine.run(account)

        assertThat(recordingRepository.sawMarker).isTrue()
    }

    private fun previewedMessage(
        id: String,
        createdAt: String,
        vararg calls: AgentToolCall,
        unfinished: Boolean = false,
    ) = Message(
        messageId = id,
        conversationId = "a",
        createdAt = createdAt,
        unfinished = unfinished,
        content = calls.map { MessageContentPart(type = ContentType.TOOL_CALL, toolCall = it) },
    )

    private fun previewCall(id: String, outputLength: Int = 5_000) =
        AgentToolCall(id = id, output = "cut", outputTruncated = true, outputLength = outputLength)

    @Test
    fun `a warmed chat's previewed calls are fetched in full and stored, newest first, skipping what is held`() = runTest {
        stubRecent("a")
        val messages = listOf(
            previewedMessage("old", "2026-01-01", previewCall("o1")),
            previewedMessage(
                "new",
                "2026-02-01",
                previewCall("n1"),
                previewCall("held"),
                previewCall("huge", outputLength = 900_000),
            ),
            previewedMessage("live", "2026-03-01", previewCall("l1"), unfinished = true),
        )
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } returns Result.Success(messages)
        coEvery { messageRepository.storedToolCallPartSizes("a", account) } returns
            mapOf(ToolCallPartRef("new", "held", null, null) to 10L)
        val fetched = mutableListOf<String>()
        coEvery { messageRepository.getToolCallPart("a", any(), any(), any(), any(), any()) } coAnswers {
            fetched += arg<String>(3)
            Result.Success(AgentToolCall(id = arg(3), output = "full"))
        }
        coEvery { messageRepository.storeToolCallParts(any(), any(), any()) } returns Unit

        engine().run(account)

        assertThat(fetched).containsExactly("n1", "o1").inOrder()
        coVerify(exactly = 1) {
            messageRepository.storeToolCallParts(
                "a",
                mapOf(ToolCallPartRef("new", "n1", null, null) to AgentToolCall(id = "n1", output = "full")),
                account,
            )
        }
        coVerify(exactly = 0) { messageRepository.getToolCallPart(any(), "new", 2, any(), any(), any()) }
    }

    @Test
    fun `a chat with many previewed calls fetches only its share`() = runTest {
        stubRecent("a")
        val calls = (1..30).map { previewCall("c$it") }.toTypedArray()
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } returns
            Result.Success(listOf(previewedMessage("m", "2026-01-01", *calls)))
        coEvery { messageRepository.storedToolCallPartSizes(any(), any()) } returns emptyMap()
        coEvery { messageRepository.getToolCallPart(any(), any(), any(), any(), any(), any()) } returns
            Result.Success(AgentToolCall(id = "x", output = "full"))
        coEvery { messageRepository.storeToolCallParts(any(), any(), any()) } returns Unit

        engine().run(account)

        coVerify(exactly = 12) { messageRepository.getToolCallPart(any(), any(), any(), any(), any(), any()) }
    }

    /** Watermarks "a" as warmed against the version [stubRecent] gives it, so it is not stale. */
    private fun stubWarm(vararg ids: String) {
        coEvery { watermarkDao.allForAccount(any()) } returns ids.map {
            PrefetchWatermarkEntity(account.value, it, warmedConversationUpdatedAt = 100L, warmedAt = 0L)
        }
    }

    private fun fetchedCallIds(): MutableList<String> {
        val fetched = mutableListOf<String>()
        coEvery { messageRepository.getToolCallPart(any(), any(), any(), any(), any(), any()) } coAnswers {
            fetched += arg<String>(3)
            Result.Success(AgentToolCall(id = arg(3), output = "full"))
        }
        coEvery { messageRepository.storedToolCallPartSizes(any(), any()) } returns emptyMap()
        coEvery { messageRepository.storeToolCallParts(any(), any(), any()) } returns Unit
        return fetched
    }

    @Test
    fun `a chat cut short by the budget is watermarked and its calls finish from the cache next pass`() = runTest {
        stubRecent("a")
        val calls = (1..20).map { previewCall("c$it") }.toTypedArray()
        val messages = listOf(previewedMessage("m", "2026-01-01", *calls))
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } returns Result.Success(messages)
        val fetched = fetchedCallIds()
        val engine = engine()

        engine.run(account)
        assertThat(fetched).hasSize(12)
        // The messages are cached, so the chat is marked warm despite the calls left over.
        coVerify(exactly = 1) { watermarkDao.upsert(any()) }

        // Not stale any more: the next pass reads the cached messages instead of downloading them.
        stubWarm("a")
        coEvery { messageDao.messagesForAccount("a", account.value) } returns messages.map { it.toEntity() }
        engine.run(account)
        coVerify(exactly = 1) { messageRepository.refreshMessages(any(), any(), any()) }
        assertThat(fetched).hasSize(20)
        assertThat(fetched.toSet()).hasSize(20)

        // Done: a third pass touches neither the cache nor the server.
        engine.run(account)
        coVerify(exactly = 1) { messageDao.messagesForAccount(any(), any()) }
        assertThat(fetched).hasSize(20)
    }

    @Test
    fun `left-over calls go before a stale chat's`() = runTest {
        stubRecent("a")
        val callsA = (1..20).map { previewCall("a$it") }.toTypedArray()
        val messagesA = listOf(previewedMessage("ma", "2026-01-01", *callsA))
        coEvery { messageRepository.refreshMessages("a", any(), any()) } returns Result.Success(messagesA)
        coEvery { messageRepository.refreshMessages("b", any(), any()) } returns
            Result.Success(listOf(previewedMessage("mb", "2026-01-01", previewCall("b1"))))
        val fetched = fetchedCallIds()
        val engine = engine()
        engine.run(account)

        // "a" is warm with calls pending; "b" is new.
        stubRecent("a", "b")
        stubWarm("a")
        coEvery { messageDao.messagesForAccount("a", account.value) } returns messagesA.map { it.toEntity() }
        fetched.clear()
        engine.run(account)

        assertThat(fetched).hasSize(9)
        assertThat(fetched.take(8).all { it.startsWith("a") }).isTrue()
        assertThat(fetched.last()).isEqualTo("b1")
        coVerify(exactly = 1) { messageRepository.refreshMessages("a", any(), any()) }
    }

    @Test
    fun `a pending chat that changed again is downloaded afresh, not read from the cache`() = runTest {
        stubRecent("a")
        val calls = (1..20).map { previewCall("c$it") }.toTypedArray()
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } returns
            Result.Success(listOf(previewedMessage("m", "2026-01-01", *calls)))
        val fetched = fetchedCallIds()
        val engine = engine()

        // No watermark matches on either pass: the chat is stale both times.
        engine.run(account)
        engine.run(account)

        coVerify(exactly = 2) { messageRepository.refreshMessages("a", any(), any()) }
        coVerify(exactly = 0) { messageDao.messagesForAccount(any(), any()) }
        assertThat(fetched.toSet()).hasSize(20)
    }

    @Test
    fun `the open chat's left-over calls wait until it is closed`() = runTest {
        stubRecent("a")
        val calls = (1..20).map { previewCall("c$it") }.toTypedArray()
        val messages = listOf(previewedMessage("m", "2026-01-01", *calls))
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } returns Result.Success(messages)
        coEvery { messageDao.messagesForAccount("a", account.value) } returns messages.map { it.toEntity() }
        val fetched = fetchedCallIds()
        val engine = engine()
        engine.run(account)
        stubWarm("a")

        openConversationRegistry.set("a")
        engine.run(account)
        assertThat(fetched).hasSize(12)

        openConversationRegistry.set(null)
        engine.run(account)
        assertThat(fetched).hasSize(20)
    }

    @Test
    fun `a pending chat that left the warm set is let go`() = runTest {
        stubRecent("a")
        val calls = (1..20).map { previewCall("c$it") }.toTypedArray()
        val messages = listOf(previewedMessage("m", "2026-01-01", *calls))
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } returns Result.Success(messages)
        val fetched = fetchedCallIds()
        val engine = engine()
        engine.run(account)

        stubRecent("other")
        stubWarm("other")
        engine.run(account)
        stubRecent("a")
        stubWarm("a")
        engine.run(account)

        coVerify(exactly = 0) { messageDao.messagesForAccount(any(), any()) }
        assertThat(fetched).hasSize(12)
    }

    @Test
    fun `a call that was not kept is not asked again, and an omitted transcript is never asked`() = runTest {
        stubRecent("a")
        val transcript = AgentToolCall(id = "sub", subagentContentOmitted = true, subagentContentParts = 400)
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } returns
            Result.Success(listOf(previewedMessage("m", "2026-01-01", previewCall("big"), transcript)))
        // Nothing is ever kept: the call is over the per-call cap, say.
        coEvery { messageRepository.storedToolCallPartSizes(any(), any()) } returns emptyMap()
        val fetched = mutableListOf<String>()
        coEvery { messageRepository.getToolCallPart(any(), any(), any(), any(), any(), any()) } coAnswers {
            fetched += arg<String>(3)
            Result.Success(AgentToolCall(id = arg(3), output = "full"))
        }
        coEvery { messageRepository.storeToolCallParts(any(), any(), any()) } returns Unit

        val engine = engine()
        engine.run(account)
        engine.run(account)

        assertThat(fetched).containsExactly("big")
    }

    private class MarkerRecordingMessageRepository : MessageRepository {
        var sawMarker: Boolean = false
            private set

        override suspend fun refreshMessages(
            conversationId: String,
            originAccount: AccountId?,
            toolPreviews: Boolean,
        ): Result<List<Message>> {
            sawMarker = coroutineContext.isPrefetch()
            return Result.Success(emptyList())
        }

        override fun observeMessages(conversationId: String) = throw UnsupportedOperationException()
        override suspend fun getArtifactMessage(conversationId: String, messageId: String, originAccount: AccountId?) =
            throw UnsupportedOperationException()
        override suspend fun editArtifact(
            messageId: String,
            request: com.garfiec.librechat.core.model.EditArtifactRequest,
            originAccount: AccountId?,
        ) = throw UnsupportedOperationException()
        override suspend fun eventChatSources(conversationIds: Collection<String>) = throw UnsupportedOperationException()
        override suspend fun getPlayground(conversationId: String) = throw UnsupportedOperationException()
        override suspend fun insertPlayground(
            conversationId: String,
            request: com.garfiec.librechat.core.model.playground.PlaygroundInsertRequest,
        ) = throw UnsupportedOperationException()
        override suspend fun getMessages(conversationId: String, toolPreviews: Boolean) =
            throw UnsupportedOperationException()
        override suspend fun fetchMessagesFull(conversationId: String) = throw UnsupportedOperationException()
        override suspend fun getToolCallPart(
            conversationId: String,
            messageId: String,
            partIndex: Int,
            toolCallId: String,
            stepId: String?,
            agentId: String?,
        ) = throw UnsupportedOperationException()
        override suspend fun getSubagentAttachmentCalls(
            conversationId: String,
            messageId: String,
            files: List<com.garfiec.librechat.core.model.response.SubagentAttachmentFile>,
        ) = throw UnsupportedOperationException()
        override suspend fun storedToolCallParts(conversationId: String, refs: List<ToolCallPartRef>) =
            emptyMap<ToolCallPartRef, AgentToolCall>()
        override suspend fun storeToolCallParts(
            conversationId: String,
            parts: Map<ToolCallPartRef, AgentToolCall>,
            originAccount: AccountId?,
        ) = Unit
        override suspend fun storedToolCallPartSizes(conversationId: String, originAccount: AccountId?) =
            emptyMap<ToolCallPartRef, Long>()
        override suspend fun cacheMessages(messages: List<Message>, originAccount: AccountId?) = Unit
        override suspend fun deleteMessage(conversationId: String, messageId: String, originAccount: AccountId?) =
            throw UnsupportedOperationException()

        override suspend fun updateFeedback(
            conversationId: String,
            messageId: String,
            feedback: com.garfiec.librechat.core.model.MinimalFeedback?,
        ) = throw UnsupportedOperationException()

        override suspend fun updateMessageText(conversationId: String, messageId: String, text: String) =
            throw UnsupportedOperationException()

        override suspend fun updateMessageContentPart(
            conversationId: String,
            messageId: String,
            index: Int,
            text: String,
        ) = throw UnsupportedOperationException()

        override suspend fun branchMessage(conversationId: String, messageId: String, agentId: String?) =
            throw UnsupportedOperationException()

        override suspend fun getOwnerTexts(conversationId: String, messageIds: List<String>) =
            throw UnsupportedOperationException()
    }

    /** A 429 means "slower", not "broken": the server is answering, it is just asking us to wait. */
    @Test
    fun `a rate limit waits the server's retry-after and does not stop the pass`() = runTest {
        stubRecent("a", "b")
        val callTimes = mutableListOf<Long>()
        var first = true
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } coAnswers {
            callTimes += currentTime
            if (first) {
                first = false
                rateLimited(retryAfterSeconds = 7)
            } else {
                Result.Success(emptyList<Message>())
            }
        }

        engine().run(account)

        assertThat(callTimes).hasSize(2)
        assertThat(callTimes[1] - callTimes[0]).isEqualTo(7_000L)
    }

    /**
     * Three 429s in a row must not be mistaken for a broken server — otherwise a busy server that is
     * politely throttling us turns the feature off until the app restarts.
     */
    @Test
    fun `repeated rate limits never trip the breaker`() = runTest {
        stubRecent("a", "b", "c", "d")
        var calls = 0
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } coAnswers {
            calls++
            rateLimited(retryAfterSeconds = 1)
        }

        engine().run(account)

        assertThat(calls).isEqualTo(4)
    }

    @Test
    fun `the pass stops after three consecutive failures`() = runTest {
        stubRecent("a", "b", "c", "d", "e")
        var calls = 0
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } coAnswers {
            calls++
            Result.Error(exception = ApiException(statusCode = 500, message = "boom"))
        }

        engine().run(account)

        assertThat(calls).isEqualTo(PrefetchEngine.MAX_CONSECUTIVE_FAILURES)
    }

    /** "Consecutive" has to mean consecutive, or a flaky server eventually trips the breaker anyway. */
    @Test
    fun `a success resets the failure count`() = runTest {
        stubRecent("a", "b", "c", "d", "e")
        var calls = 0
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } coAnswers {
            calls++
            // fail, fail, succeed, fail, fail — never three in a row.
            if (calls == 3) Result.Success(emptyList<Message>()) else Result.Error(exception = ApiException(500, "boom"))
        }

        engine().run(account)

        assertThat(calls).isEqualTo(5)
    }

    /**
     * The breaker is keyed by account rather than a flag, so a switch or a re-login starts clean
     * while repeated gate flips within one session do not keep retrying a dead server.
     */
    @Test
    fun `a tripped breaker holds for its account and not for another`() = runTest {
        stubRecent("a", "b", "c", "d")
        var calls = 0
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } coAnswers {
            calls++
            Result.Error(exception = ApiException(statusCode = 500, message = "boom"))
        }
        val engine = engine()

        engine.run(account)
        val afterFirstPass = calls
        engine.run(account)
        val afterSecondPass = calls
        engine.run(AccountId("srv:user-b"))

        assertThat(afterFirstPass).isEqualTo(PrefetchEngine.MAX_CONSECUTIVE_FAILURES)
        assertThat(afterSecondPass).isEqualTo(afterFirstPass)
        assertThat(calls).isGreaterThan(afterSecondPass)
    }

    @Test
    fun `a warmed conversation records the version it was warmed against`() = runTest {
        coEvery { conversationDao.recentForPrefetch(any(), any()) } returns
            listOf(PrefetchCandidate("a", updatedAt = 4_242L, pinned = false))
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } returns Result.Success(emptyList())

        val watermark = slot<PrefetchWatermarkEntity>()
        coEvery { watermarkDao.upsert(capture(watermark)) } returns Unit

        engine().run(account)

        // The conversation's updatedAt, not the time of the warm: only the former can answer
        // "has the server changed since?".
        assertThat(watermark.captured.warmedConversationUpdatedAt).isEqualTo(4_242L)
        assertThat(watermark.captured.accountId).isEqualTo(account.value)
    }

    @Test
    fun `pruning drops stale message rows together with their watermarks`() = runTest {
        stubRecent("recent")
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } returns Result.Success(emptyList())
        coEvery { conversationDao.conversationIdsOlderThan(any(), any()) } returns listOf("ancient")

        engine().run(account)

        coVerify(exactly = 1) { messageDao.deleteForConversations(account.value, listOf("ancient")) }
        // Without this the rows just deleted still look warm and are never fetched again.
        coVerify(exactly = 1) { watermarkDao.deleteFor(account.value, listOf("ancient")) }
    }

    @Test
    fun `pruning spares the open conversation and everything still eligible`() = runTest {
        stubRecent("eligible")
        openConversationRegistry.set("open")
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } returns Result.Success(emptyList())
        coEvery { conversationDao.conversationIdsOlderThan(any(), any()) } returns
            listOf("eligible", "open", "genuinely-stale")

        engine().run(account)

        coVerify(exactly = 1) { messageDao.deleteForConversations(account.value, listOf("genuinely-stale")) }
    }

    // --- Run state, which is what the settings readout reports ---

    @Test
    fun `run state reports progress through the warm set and settles back to idle`() = runTest {
        stubRecent("a", "b")
        val observed = mutableListOf<PrefetchRunState>()
        val engine = engine()
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } coAnswers {
            observed += engine.runState.value.state
            Result.Success(emptyList())
        }

        engine.run(account)

        assertThat(observed).containsExactly(
            PrefetchRunState.WarmingMessages(completed = 0, total = 2),
            PrefetchRunState.WarmingMessages(completed = 1, total = 2),
        ).inOrder()
        assertThat(engine.runState.value.state).isEqualTo(PrefetchRunState.Idle)
    }

    @Test
    fun `the configured depth bounds the conversations selected`() = runTest {
        every { preferenceStore.observe(AppPreferences.PrefetchDepthSetting) } returns flowOf(70)
        coEvery { conversationDao.recentForPrefetch(any(), any()) } returns emptyList()

        engine().run(account)

        coVerify { conversationDao.recentForPrefetch(account.value, 70) }
    }

    @Test
    fun `a deeper setting pages the conversation list further`() = runTest {
        every { preferenceStore.observe(AppPreferences.PrefetchDepthSetting) } returns flowOf(PrefetchDepth.MAX)
        coEvery { conversationDao.recentForPrefetch(any(), any()) } returns emptyList()
        coEvery { conversationRepository.loadNextPage(any(), any(), any(), any(), any(), any()) } returns
            Result.Success("next-cursor")

        engine().run(account)

        coVerify(exactly = PrefetchPolicy().listPagesFor(PrefetchDepth.MAX)) {
            conversationRepository.loadNextPage(any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `paging stops when the server runs out of conversations`() = runTest {
        every { preferenceStore.observe(AppPreferences.PrefetchDepthSetting) } returns flowOf(PrefetchDepth.MAX)
        coEvery { conversationDao.recentForPrefetch(any(), any()) } returns emptyList()

        engine().run(account)

        coVerify(exactly = 1) {
            conversationRepository.loadNextPage(any(), any(), any(), any(), any(), any())
        }
    }

    /**
     * A pass with nothing stale must be reported as idle, not as working. The two are the states the
     * readout exists to tell apart, and the list refresh runs either way.
     */
    @Test
    fun `a pass with nothing stale ends idle`() = runTest {
        coEvery { conversationDao.recentForPrefetch(any(), any()) } returns emptyList()
        val engine = engine()

        engine.run(account)

        assertThat(engine.runState.value.state).isEqualTo(PrefetchRunState.Idle)
    }

    @Test
    fun `the breaker tripping is published and outlives the pass`() = runTest {
        stubRecent("a", "b", "c", "d")
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } returns
            Result.Error(exception = ApiException(statusCode = 500, message = "boom"))
        val engine = engine()

        engine.run(account)
        assertThat(engine.runState.value.state).isEqualTo(PrefetchRunState.Stopped)

        // Still stopped on the next attempt: the breaker is what makes this state worth surfacing,
        // since nothing clears it on its own.
        engine.run(account)
        assertThat(engine.runState.value.state).isEqualTo(PrefetchRunState.Stopped)
    }

    @Test
    fun `a manual reset lets a later pass run again`() = runTest {
        stubRecent("a", "b", "c")
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } returns
            Result.Error(exception = ApiException(statusCode = 500, message = "boom"))
        val engine = engine()
        engine.run(account)

        engine.resetForManualRun(account)
        assertThat(engine.runState.value.state).isEqualTo(PrefetchRunState.Idle)

        coEvery { messageRepository.refreshMessages(any(), any(), any()) } returns Result.Success(emptyList())
        engine.run(account)

        coVerify(atLeast = 1) { watermarkDao.upsert(any()) }
    }

    /** Resetting another account's state must not revive this one. */
    @Test
    fun `a manual reset is scoped to one account`() = runTest {
        stubRecent("a", "b", "c")
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } returns
            Result.Error(exception = ApiException(statusCode = 500, message = "boom"))
        val engine = engine()
        engine.run(account)

        engine.resetForManualRun(AccountId("srv:someone-else"))

        assertThat(engine.runState.value.state).isEqualTo(PrefetchRunState.Stopped)
    }

    /**
     * The run state is read by a settings screen that outlives any one session, so it has to say
     * whose state it is. Without the tag, an account whose server failed hands its verdict to
     * whichever account is active next.
     */
    @Test
    fun `run state is tagged with the account it describes`() = runTest {
        stubRecent("a", "b", "c", "d")
        coEvery { messageRepository.refreshMessages(any(), any(), any()) } returns
            Result.Error(exception = ApiException(statusCode = 500, message = "boom"))
        val engine = engine()

        engine.run(account)

        assertThat(engine.runState.value.accountId).isEqualTo(account.value)
        assertThat(engine.runState.value.stateFor(account.value)).isEqualTo(PrefetchRunState.Stopped)
        // Anyone else sees Idle, not a failure report about an account that never failed.
        assertThat(engine.runState.value.stateFor("srv:someone-else")).isEqualTo(PrefetchRunState.Idle)
    }

    /**
     * Marking the stage warmed before its requests land turns "once per process" into "attempted
     * once per process": the gate closing mid-stage is the ordinary way a pass ends, and it would
     * retire reference data for the life of the process.
     */
    @Test
    fun `reference data is only marked warmed once its requests land`() = runTest {
        stubRecent()
        coEvery { configRepository.fetchEndpoints() } returns
            Result.Error(exception = ApiException(statusCode = 500, message = "boom"))
        val engine = engine()

        engine.run(account)
        coEvery { configRepository.fetchEndpoints() } returns Result.Success(emptyMap())
        engine.run(account)

        // Twice: the failed attempt did not retire the stage.
        coVerify(exactly = 2) { configRepository.fetchEndpoints() }
    }

    @Test
    fun `reference data is warmed once per account when it succeeds`() = runTest {
        stubRecent()
        val engine = engine()

        engine.run(account)
        engine.run(account)

        coVerify(exactly = 1) { configRepository.fetchEndpoints() }
    }

    /** "Warm now" advertises a retry, so it has to clear the once-per-process mark too. */
    @Test
    fun `a manual reset re-arms the reference data warm`() = runTest {
        stubRecent()
        val engine = engine()
        engine.run(account)

        engine.resetForManualRun(account)
        engine.run(account)

        coVerify(exactly = 2) { configRepository.fetchEndpoints() }
    }

    /** The list refresh publishes its own rate limit; unpublished, the pass would read as "Working". */
    @Test
    fun `a rate limit during the list refresh is published`() = runTest {
        val observed = mutableListOf<PrefetchRunState>()
        coEvery { conversationRepository.loadNextPage(any(), any(), any(), any(), any(), any()) } coAnswers {
            rateLimited(retryAfterSeconds = 5)
        }
        val engine = engine()
        val job = launch {
            engine.runState.collect { observed += it.state }
        }

        engine.run(account)
        job.cancel()

        assertThat(observed).contains(PrefetchRunState.RateLimited(backoffMillis = 5_000))
    }

    private companion object {
        const val REQUEST_MILLIS = 200L
    }
}
