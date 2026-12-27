package com.garfiec.librechat.core.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.AccountRoster
import com.garfiec.librechat.core.data.db.LibreChatDatabase
import com.garfiec.librechat.core.data.db.dao.MessageDao
import com.garfiec.librechat.core.data.db.entity.MessageEntity
import com.garfiec.librechat.core.data.mapper.toEntity
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.network.api.MessagesApi
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * `refreshMessages` and `getMessages` delete cached rows the server no longer lists, so getting
 * provenance wrong here destroys data rather than merely mislabelling it.
 *
 * The origin parameter guards two different things and both are asserted here: the **network** leg
 * (a GET issued once the origin account is no longer live rides the new account's bearer and base
 * URL, carrying this conversation id to a server that never saw it) and the **write** leg (a landing
 * for an account that has since been removed would resurrect rows the logout purge deleted).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessageRepositoryRefreshProvenanceTest {

    private val messagesApi = mockk<MessagesApi>(relaxed = true)
    private val messageDao = mockk<MessageDao>(relaxed = true)
    private val roster = mockk<AccountRoster>(relaxed = true)

    private val accountA = AccountId("srv:user-a")
    private val accountB = AccountId("srv:user-b")
    private val activeAccountProvider = InMemoryActiveAccountProvider(AccountState.Resolved(accountA))

    private lateinit var repository: MessageRepositoryImpl

    @Before
    fun setup() {
        repository = MessageRepositoryImpl(
            messagesApi = messagesApi,
            messageDao = messageDao,
            toolCallPartDao = io.mockk.mockk(relaxed = true),
            activeAccountProvider = activeAccountProvider,
            roster = roster,
            dispatcher = UnconfinedTestDispatcher(),
        )
        coEvery { roster.contains(any()) } returns true
        coEvery { messageDao.observeMessagesForAccount(any(), any()) } returns flowOf(emptyList())
    }

    private fun message(id: String) = Message(
        messageId = id,
        conversationId = "conv-1",
        parentMessageId = null,
        text = "hello",
        isCreatedByUser = true,
    )

    @Test
    fun `a foreground refresh fetches and replaces under the live account`() = runTest {
        coEvery { messagesApi.getMessages("conv-1", any()) } returns listOf(message("m1"))

        val result = repository.refreshMessages("conv-1", originAccount = null, toolPreviews = true)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        coVerify(exactly = 1) { messagesApi.getMessages("conv-1", any()) }
        coVerify(exactly = 1) {
            messageDao.replaceAllForConversation("conv-1", accountA.value, any())
        }
    }

    @Test
    fun `an origin-captured refresh proceeds while its origin is still live`() = runTest {
        coEvery { messagesApi.getMessages("conv-1", any()) } returns listOf(message("m1"))

        repository.refreshMessages("conv-1", originAccount = accountA, toolPreviews = true)

        coVerify(exactly = 1) {
            messageDao.replaceAllForConversation("conv-1", accountA.value, any())
        }
    }

    /**
     * The important one. After a switch the GET must not be issued at all — not merely have its
     * result discarded, since by then the id has already been sent to the other account's server.
     */
    @Test
    fun `a refresh for a switched-away account never reaches the network`() = runTest {
        activeAccountProvider.set(accountB)

        val result = repository.refreshMessages("conv-1", originAccount = accountA, toolPreviews = true)

        coVerify(exactly = 0) { messagesApi.getMessages(any(), any()) }
        coVerify(exactly = 0) { messageDao.replaceAllForConversation(any(), any(), any(), any()) }
        assertThat(result).isInstanceOf(Result.Error::class.java)
    }

    /**
     * A skip is routine, not a failure, so the cache is served when it holds something. Reporting an
     * error over a populated cache would surface a post-switch banner for a conversation the user
     * is no longer looking at.
     */
    @Test
    fun `a skipped refresh serves the cached rows when it has them`() = runTest {
        activeAccountProvider.set(accountB)
        coEvery { messageDao.observeMessagesForAccount("conv-1", accountA.value) } returns
            flowOf(listOf(message("m1").toEntity().copy(accountId = accountA.value)))

        val result = repository.refreshMessages("conv-1", originAccount = accountA, toolPreviews = true)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        coVerify(exactly = 0) { messagesApi.getMessages(any(), any()) }
    }

    /**
     * The account was removed since capture, so its rows were purged at logout. Writing here would
     * bring them back — invisible to every account-filtered read and unreapable by the scoped purge.
     */
    @Test
    fun `a refresh for a removed account does not resurrect its rows`() = runTest {
        coEvery { roster.contains(accountA.value) } returns false
        coEvery { messagesApi.getMessages("conv-1", any()) } returns listOf(message("m1"))

        repository.refreshMessages("conv-1", originAccount = accountA, toolPreviews = true)

        coVerify(exactly = 0) { messageDao.replaceAllForConversation(any(), any(), any(), any()) }
    }

    @Test
    fun `a turn cached after a switch is written and indexed under its origin account`() = runTest {
        activeAccountProvider.set(accountB)
        val written = slot<List<MessageEntity>>()
        coEvery { messageDao.upsertAllIndexed(capture(written)) } returns Unit

        repository.cacheMessages(listOf(message("m1")), originAccount = accountA)

        // upsertAllIndexed builds each search row from the stamped entity, so this stamp is the
        // account the message is searchable under.
        assertThat(written.captured.map { it.accountId }).containsExactly(accountA.value)
        coVerify(exactly = 0) { messageDao.upsertAll(any()) }
    }

    @Test
    fun `a message delete started on another account is never sent`() = runTest {
        activeAccountProvider.set(accountB)

        val result = repository.deleteMessage("convo-1", "msg-1", originAccount = accountA)

        assertThat(result).isInstanceOf(Result.Error::class.java)
        coVerify(exactly = 0) { messagesApi.deleteMessage(any(), any()) }
    }

    @Test
    fun `a message delete on the live account goes out`() = runTest {
        val result = repository.deleteMessage("convo-1", "msg-1", originAccount = accountA)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        coVerify(exactly = 1) { messagesApi.deleteMessage("convo-1", "msg-1") }
    }

    private val m1 = message("m1")
    private val m2 = message("m2").copy(parentMessageId = "m1", isCreatedByUser = false)
    private val m3 = message("m3").copy(parentMessageId = "m2")

    @Test
    fun `open drops a last message deleted elsewhere`() = runTest {
        withRealRoom { repo ->
            coEvery { messagesApi.getMessages("conv-1", any()) } returns listOf(m1, m2)
            repo.getMessages("conv-1", toolPreviews = true)
            assertThat(repo.shownIds()).containsExactly("m1", "m2")

            coEvery { messagesApi.getMessages("conv-1", any()) } returns listOf(m1)
            repo.getMessages("conv-1", toolPreviews = true)

            assertThat(repo.shownIds()).containsExactly("m1")
        }
    }

    @Test
    fun `open drops a mid-thread message deleted elsewhere`() = runTest {
        withRealRoom { repo ->
            coEvery { messagesApi.getMessages("conv-1", any()) } returns listOf(m1, m2, m3)
            repo.getMessages("conv-1", toolPreviews = true)

            coEvery { messagesApi.getMessages("conv-1", any()) } returns listOf(m1, m3.copy(parentMessageId = "m1"))
            repo.getMessages("conv-1", toolPreviews = true)

            val replies = repo.observeMessages("conv-1").first().filter { it.parentMessageId == "m1" }
            assertThat(replies.map { it.messageId }).containsExactly("m3")
        }
    }

    @Test
    fun `open keeps a turn cached while its fetch was out`() = runTest {
        withRealRoom { repo ->
            repo.cacheMessages(listOf(m1), originAccount = null)
            coEvery { messagesApi.getMessages("conv-1", any()) } coAnswers {
                repo.cacheMessages(listOf(m2, m3), originAccount = null)
                listOf(m1)
            }

            repo.getMessages("conv-1", toolPreviews = true)

            assertThat(repo.shownIds()).containsExactly("m1", "m2", "m3")
        }
    }

    @Test
    fun `a failed open keeps and serves the cached rows`() = runTest {
        withRealRoom { repo ->
            repo.cacheMessages(listOf(m1, m2), originAccount = null)
            coEvery { messagesApi.getMessages("conv-1", any()) } throws IOException("offline")

            val result = repo.getMessages("conv-1", toolPreviews = true)

            assertThat((result as Result.Success).data.map { it.messageId }).containsExactly("m1", "m2")
            assertThat(repo.shownIds()).containsExactly("m1", "m2")
        }
    }

    @Test
    fun `open leaves another account's rows for the same conversation`() = runTest {
        withRealRoom { repo ->
            repo.cacheMessages(listOf(message("b1")), originAccount = accountB)
            repo.cacheMessages(listOf(m1, m2), originAccount = accountA)
            coEvery { messagesApi.getMessages("conv-1", any()) } returns listOf(m1)

            repo.getMessages("conv-1", toolPreviews = true)

            assertThat(repo.shownIds()).containsExactly("m1")
            activeAccountProvider.set(accountB)
            assertThat(repo.shownIds()).containsExactly("b1")
        }
    }

    private suspend fun MessageRepositoryImpl.shownIds() = observeMessages("conv-1").first().map { it.messageId }

    /** The repository over an in-memory database, for what the replace leaves in the cache. */
    private suspend fun withRealRoom(block: suspend (MessageRepositoryImpl) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            LibreChatDatabase::class.java,
        ).allowMainThreadQueries().build()
        try {
            block(
                MessageRepositoryImpl(
                    messagesApi = messagesApi,
                    messageDao = db.messageDao(),
                    toolCallPartDao = db.toolCallPartDao(),
                    activeAccountProvider = activeAccountProvider,
                    roster = roster,
                    dispatcher = UnconfinedTestDispatcher(),
                ),
            )
        } finally {
            db.close()
        }
    }
}
