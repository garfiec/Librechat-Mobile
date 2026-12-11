package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.MessageRepository
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.request.NO_PARENT
import com.garfiec.librechat.feature.chat.util.buildActiveMessagePath
import com.garfiec.librechat.feature.chat.viewmodel.ChatNotice
import com.garfiec.librechat.feature.chat.viewmodel.ChatStateHandle
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.ConversationMetaState
import com.garfiec.librechat.feature.chat.viewmodel.FeatureGatesState
import com.garfiec.librechat.feature.chat.viewmodel.MessageDeletionHandle
import com.garfiec.librechat.feature.chat.viewmodel.MessagesState
import com.garfiec.librechat.feature.chat.viewmodel.canDeleteMessages
import com.garfiec.librechat.feature.chat.viewmodel.pendingMessageDeletion
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

class MessageDeletionDelegateTest {

    private val repository = mockk<MessageRepository>(relaxed = true)
    private val account = AccountId("srv:user-1")
    private val ask = Message("u1", "c1", parentMessageId = NO_PARENT, text = "hi", isCreatedByUser = true)
    private val reply = Message("a1", "c1", parentMessageId = "u1", text = "hello")
    private val followUp = Message("u2", "c1", parentMessageId = "a1", text = "more", isCreatedByUser = true)
    private val thread = listOf(ask, reply, followUp)
    private val temporaryReloads = mutableListOf<String>()

    private fun state(
        supported: Boolean = true,
        streaming: Boolean = false,
        locked: Boolean = false,
    ) = ChatUiState(
        conversation = ConversationMetaState(conversationId = "c1", messageDeletionLocked = locked),
        content = MessagesState(
            messages = thread,
            displayMessages = buildActiveMessagePath(thread),
            isStreaming = streaming,
        ),
        gates = FeatureGatesState(messageDeletionSupported = supported),
    )

    private fun TestScope.delegate(flow: MutableStateFlow<ChatUiState>) = MessageDeletionDelegate(
        handle = MessageDeletionHandle(ChatStateHandle(flow, this)),
        messageRepository = repository,
        activeAccountProvider = InMemoryActiveAccountProvider(AccountState.Resolved(account)),
        commitScope = this,
        reloadTemporaryChat = { id, onSettled ->
            temporaryReloads += id
            onSettled()
        },
    )

    private fun ChatUiState.shownIds() = content.displayMessages.map { it.message.messageId }

    @Test
    fun `a delete takes the row off screen at once and its child moves up, with nothing sent`() = runTest {
        val flow = MutableStateFlow(state())
        val deletion = delegate(flow)

        deletion.delete("a1")

        assertThat(flow.value.shownIds()).containsExactly("u1", "u2").inOrder()
        assertThat(flow.value.messages.single { it.messageId == "u2" }.parentMessageId).isEqualTo("u1")
        assertThat(flow.value.pendingMessageDeletion?.removed?.messageId).isEqualTo("a1")
        advanceUntilIdle()
        coVerify(exactly = 0) { repository.deleteMessage(any(), any(), any()) }
    }

    @Test
    fun `Undo puts the row back where it was and sends nothing`() = runTest {
        val flow = MutableStateFlow(state())
        val deletion = delegate(flow)
        deletion.delete("a1")

        deletion.undo(flow.value.pendingMessageDeletion!!.id)
        advanceUntilIdle()

        assertThat(flow.value.messages).isEqualTo(thread)
        assertThat(flow.value.shownIds()).containsExactly("u1", "a1", "u2").inOrder()
        assertThat(flow.value.content.pendingDeletions).isEmpty()
        coVerify(exactly = 0) { repository.deleteMessage(any(), any(), any()) }
    }

    @Test
    fun `a commit sends the DELETE then reads the thread back before letting go`() = runTest {
        coEvery { repository.deleteMessage("c1", "a1", account) } returns Result.Success(Unit)
        val flow = MutableStateFlow(state())
        val deletion = delegate(flow)
        deletion.delete("a1")

        deletion.commit(flow.value.pendingMessageDeletion!!.id)

        assertThat(flow.value.pendingMessageDeletion).isNull()
        assertThat(flow.value.content.pendingDeletions.single().committing).isTrue()
        advanceUntilIdle()
        coVerify { repository.refreshMessages("c1", account, toolPreviews = true) }
        assertThat(flow.value.content.pendingDeletions).isEmpty()
        assertThat(deletion.hasPending).isFalse()
    }

    @Test
    fun `a temporary chat reads the thread back into memory, not through the cache`() = runTest {
        coEvery { repository.deleteMessage(any(), any(), any()) } returns Result.Success(Unit)
        val temporary = state().let { it.copy(conversation = it.conversation.copy(isTemporaryChat = true)) }
        val flow = MutableStateFlow(temporary)
        val deletion = delegate(flow)
        deletion.delete("a1")

        deletion.commitAll()
        advanceUntilIdle()

        assertThat(temporaryReloads).containsExactly("c1")
        coVerify(exactly = 0) { repository.refreshMessages(any(), any(), any()) }
    }

    @Test
    fun `a busy conversation puts the row back and says why`() = runTest {
        coEvery { repository.deleteMessage(any(), any(), any()) } returns Result.Error(
            ApiException(409, "Conflict", body = """{"error":"conversation_busy","code":"conversation_busy"}"""),
        )
        val flow = MutableStateFlow(state())
        val deletion = delegate(flow)
        deletion.delete("a1")

        deletion.commit(flow.value.content.pendingDeletions.single().id)
        advanceUntilIdle()

        assertThat(flow.value.shownIds()).containsExactly("u1", "a1", "u2").inOrder()
        assertThat(flow.value.error).isEqualTo(ChatNotice.MESSAGE_DELETE_BUSY.marker())
        assertThat(flow.value.conversation.messageDeletionLocked).isFalse()
    }

    @Test
    fun `an agent-held history refuses and hides Delete from then on`() = runTest {
        coEvery { repository.deleteMessage(any(), any(), any()) } returns Result.Error(
            ApiException(409, "Conflict", body = """{"error":"agent_history_locked","code":"agent_history_locked"}"""),
        )
        val flow = MutableStateFlow(state())
        val deletion = delegate(flow)
        deletion.delete("a1")

        deletion.commitAll()
        advanceUntilIdle()

        assertThat(flow.value.error).isEqualTo(ChatNotice.MESSAGE_DELETE_AGENT_THREAD.marker())
        assertThat(flow.value.canDeleteMessages).isFalse()
    }

    @Test
    fun `a second delete sends the first and keeps only its own Undo`() = runTest {
        coEvery { repository.deleteMessage(any(), any(), any()) } returns Result.Success(Unit)
        val flow = MutableStateFlow(state())
        val deletion = delegate(flow)
        deletion.delete("a1")

        deletion.delete("u2")

        assertThat(flow.value.shownIds()).containsExactly("u1")
        assertThat(flow.value.pendingMessageDeletion?.removed?.messageId).isEqualTo("u2")
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.deleteMessage("c1", "a1", account) }
        coVerify(exactly = 0) { repository.deleteMessage("c1", "u2", any()) }
    }

    @Test
    fun `Delete is not offered while a reply runs, on an older server or on a held history`() = runTest {
        for (blocked in listOf(state(streaming = true), state(supported = false), state(locked = true))) {
            val flow = MutableStateFlow(blocked)

            delegate(flow).delete("a1")

            assertThat(flow.value.content.pendingDeletions).isEmpty()
            assertThat(flow.value.messages).isEqualTo(thread)
        }
    }
}
