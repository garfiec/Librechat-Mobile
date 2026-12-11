package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.MessageRepository
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.playground.PlaygroundInsertRequest
import com.garfiec.librechat.core.model.playground.PlaygroundState
import com.garfiec.librechat.core.model.request.NO_PARENT
import com.garfiec.librechat.feature.chat.util.buildActiveMessagePath
import com.garfiec.librechat.feature.chat.viewmodel.ChatNotice
import com.garfiec.librechat.feature.chat.viewmodel.ChatStateHandle
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.ComposerState
import com.garfiec.librechat.feature.chat.viewmodel.ConversationMetaState
import com.garfiec.librechat.feature.chat.viewmodel.FeatureGatesState
import com.garfiec.librechat.feature.chat.viewmodel.InsertRole
import com.garfiec.librechat.feature.chat.viewmodel.MessagesState
import com.garfiec.librechat.feature.chat.viewmodel.ModelChoice
import com.garfiec.librechat.feature.chat.viewmodel.ModelSelectionState
import com.garfiec.librechat.feature.chat.viewmodel.PlaygroundHandle
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

class PlaygroundDelegateTest {

    private val repository = mockk<MessageRepository>(relaxed = true)
    private val ask =
        Message("u1", "c1", parentMessageId = NO_PARENT, text = "What is\n  two plus two?", isCreatedByUser = true)
    private val reply = Message("a1", "c1", parentMessageId = "u1", text = "Four.")
    private val thread = listOf(ask, reply)
    private val reloads = mutableListOf<String>()

    private fun state(enabled: Boolean = true, draft: String = "my draft") = ChatUiState(
        conversation = ConversationMetaState(conversationId = "c1"),
        content = MessagesState(messages = thread, displayMessages = buildActiveMessagePath(thread)),
        gates = FeatureGatesState(playgroundEnabled = enabled),
        composer = ComposerState(inputText = draft),
        selection = ModelSelectionState(choice = ModelChoice.Raw("agents", "agent_1")),
    )

    private val events = mutableListOf<String>()

    private fun TestScope.delegate(flow: MutableStateFlow<ChatUiState>) = PlaygroundDelegate(
        handle = PlaygroundHandle(ChatStateHandle(flow, this)),
        messageRepository = repository,
        reloadThread = { reloads += it },
        commitDeletions = { events += "deletions committed" },
    )

    private fun ready() {
        coEvery { repository.getPlayground("c1") } returns Result.Success(PlaygroundState(revision = "r1"))
    }

    @Test
    fun `insert mode stashes the draft, answers the anchor and becomes ready`() = runTest {
        ready()
        val flow = MutableStateFlow(state())
        delegate(flow).start("u1")

        val insert = flow.value.history.playgroundInsert!!
        assertThat(insert.anchorSnippet).isEqualTo("What is two plus two?")
        assertThat(insert.role).isEqualTo(InsertRole.ASSISTANT)
        assertThat(flow.value.inputText).isEmpty()
        advanceUntilIdle()
        assertThat(flow.value.history.playgroundInsert!!.ready).isTrue()
    }

    @Test
    fun `nothing starts where the server turns the playground off`() = runTest {
        val flow = MutableStateFlow(state(enabled = false))
        delegate(flow).start("u1")
        assertThat(flow.value.history.playgroundInsert).isNull()
        assertThat(flow.value.inputText).isEqualTo("my draft")
    }

    @Test
    fun `cancel puts the draft back`() = runTest {
        ready()
        val flow = MutableStateFlow(state())
        val playground = delegate(flow)
        playground.start("a1")
        advanceUntilIdle()
        flow.value = flow.value.copy(composer = flow.value.composer.copy(inputText = "half written"))

        playground.cancel()

        assertThat(flow.value.history.playgroundInsert).isNull()
        assertThat(flow.value.inputText).isEqualTo("my draft")
    }

    @Test
    fun `a saved insert writes below the anchor, restores the draft and reads the thread back`() = runTest {
        ready()
        val sent = slot<PlaygroundInsertRequest>()
        coEvery { repository.insertPlayground("c1", capture(sent)) } returns Result.Success("new-1")
        val flow = MutableStateFlow(state())
        val playground = delegate(flow)
        playground.start("u1")
        advanceUntilIdle()
        flow.value = flow.value.copy(composer = flow.value.composer.copy(inputText = "  Five.  "))

        playground.submit()
        advanceUntilIdle()

        assertThat(sent.captured.text).isEqualTo("Five.")
        assertThat(sent.captured.parentMessageId).isEqualTo("u1")
        assertThat(sent.captured.revision).isEqualTo("r1")
        assertThat(sent.captured.role).isEqualTo("assistant")
        assertThat(sent.captured.selection?.model).isEqualTo("agent_1")
        assertThat(flow.value.history.playgroundInsert).isNull()
        assertThat(flow.value.inputText).isEqualTo("my draft")
        assertThat(reloads).containsExactly("c1")
    }

    @Test
    fun `an insert waits for pending message deletions before it writes`() = runTest {
        ready()
        coEvery { repository.insertPlayground("c1", any()) } coAnswers {
            events += "insert"
            Result.Success("new-1")
        }
        val flow = MutableStateFlow(state())
        val playground = delegate(flow)
        playground.start("u1")
        advanceUntilIdle()
        flow.value = flow.value.copy(composer = flow.value.composer.copy(inputText = "Five."))

        playground.submit()
        advanceUntilIdle()

        assertThat(events).containsExactly("deletions committed", "insert").inOrder()
    }

    @Test
    fun `a user turn carries no selection`() = runTest {
        ready()
        val sent = slot<PlaygroundInsertRequest>()
        coEvery { repository.insertPlayground("c1", capture(sent)) } returns Result.Success("new-1")
        val flow = MutableStateFlow(state())
        val playground = delegate(flow)
        playground.start("a1")
        advanceUntilIdle()
        flow.value = flow.value.copy(composer = flow.value.composer.copy(inputText = "and three?"))

        playground.submit()
        advanceUntilIdle()

        assertThat(sent.captured.role).isEqualTo("user")
        assertThat(sent.captured.selection).isNull()
    }

    @Test
    fun `a stale refusal keeps the draft and the next send goes against the new revision`() = runTest {
        coEvery { repository.getPlayground("c1") } returnsMany listOf(
            Result.Success(PlaygroundState(revision = "r1")),
            Result.Success(PlaygroundState(revision = "r2")),
        )
        val requests = mutableListOf<PlaygroundInsertRequest>()
        coEvery { repository.insertPlayground("c1", capture(requests)) } returnsMany listOf(
            Result.Error(ApiException(409, "stale", body = """{"code":"playground_stale"}""")),
            Result.Success("new-1"),
        )
        val flow = MutableStateFlow(state())
        val playground = delegate(flow)
        playground.start("a1")
        advanceUntilIdle()
        flow.value = flow.value.copy(composer = flow.value.composer.copy(inputText = "again"))

        playground.submit()
        advanceUntilIdle()
        assertThat(flow.value.inputText).isEqualTo("again")
        assertThat(flow.value.error).isEqualTo(ChatNotice.PLAYGROUND_STALE.marker())
        assertThat(flow.value.history.playgroundInsert!!.saving).isFalse()

        playground.submit()
        advanceUntilIdle()
        assertThat(requests.map { it.revision }).containsExactly("r1", "r2").inOrder()
        assertThat(requests[0].requestId).isNotEqualTo(requests[1].requestId)
    }

    @Test
    fun `a busy history ends the mode with the reason`() = runTest {
        coEvery { repository.getPlayground("c1") } returns
            Result.Success(PlaygroundState(revision = "r1", reason = "conversation_busy"))
        val flow = MutableStateFlow(state())
        delegate(flow).start("a1")
        advanceUntilIdle()

        assertThat(flow.value.history.playgroundInsert).isNull()
        assertThat(flow.value.inputText).isEqualTo("my draft")
        assertThat(flow.value.error).isEqualTo(ChatNotice.PLAYGROUND_BUSY.marker())
    }

    @Test
    fun `an anchor inside a saved summary takes no insert`() = runTest {
        coEvery { repository.getPlayground("c1") } returns
            Result.Success(PlaygroundState(revision = "r1", covered = listOf("u1")))
        val flow = MutableStateFlow(state())
        delegate(flow).start("u1")
        advanceUntilIdle()

        assertThat(flow.value.history.playgroundInsert).isNull()
        assertThat(flow.value.error).isEqualTo(ChatNotice.PLAYGROUND_COMPACTED.marker())
        coVerify(exactly = 0) { repository.insertPlayground(any(), any()) }
    }
}
