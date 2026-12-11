package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.model.FileReference
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.request.NO_PARENT
import com.garfiec.librechat.feature.chat.util.buildActiveMessagePath
import com.garfiec.librechat.feature.chat.viewmodel.ChatNotice
import com.garfiec.librechat.feature.chat.viewmodel.ChatStateHandle
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.ConversationMetaState
import com.garfiec.librechat.feature.chat.viewmodel.FeatureGatesState
import com.garfiec.librechat.feature.chat.viewmodel.FileExclusionHandle
import com.garfiec.librechat.feature.chat.viewmodel.MessagesState
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

class FileExclusionDelegateTest {

    private val repository = mockk<ConversationRepository>(relaxed = true)
    private val resent = mutableListOf<String>()
    private val thread = listOf(
        Message("u1", "c1", parentMessageId = NO_PARENT, text = "look", isCreatedByUser = true, files = listOf(FileReference(fileId = "old"))),
        Message("a1", "c1", parentMessageId = "u1", text = "ok"),
        Message("u2", "c1", parentMessageId = "a1", text = "and this", isCreatedByUser = true, files = listOf(FileReference(fileId = "new"))),
        Message("a2", "c1", parentMessageId = "u2", text = "prompt is too long", error = true),
    )

    private fun state(supported: Boolean = true) = ChatUiState(
        conversation = ConversationMetaState(conversationId = "c1"),
        content = MessagesState(messages = thread, displayMessages = buildActiveMessagePath(thread)),
        gates = FeatureGatesState(fileExclusionSupported = supported),
    )

    private fun TestScope.delegate(flow: MutableStateFlow<ChatUiState>) = FileExclusionDelegate(
        handle = FileExclusionHandle(ChatStateHandle(flow, this)),
        conversationRepository = repository,
        resend = { resent += it },
    )

    @Test
    fun `retry without older files leaves only the earlier files out, then resends`() = runTest {
        coEvery { repository.setFileExclusion("c1", listOf("old"), true) } returns Result.Success(setOf("old"))
        val flow = MutableStateFlow(state())

        delegate(flow).retryWithoutOlderFiles("a2")
        advanceUntilIdle()

        assertThat(flow.value.history.excludedFiles).containsExactly("old")
        assertThat(flow.value.history.fileExclusionSaving).isFalse()
        assertThat(resent).containsExactly("a2")
    }

    @Test
    fun `a refused exclusion sends nothing and says why`() = runTest {
        coEvery { repository.setFileExclusion(any(), any(), any()) } returns
            Result.Error(ApiException(409, "full", body = """{"code":"limit_exceeded"}"""))
        val flow = MutableStateFlow(state())

        delegate(flow).retryWithoutOlderFiles("a2")
        advanceUntilIdle()

        assertThat(resent).isEmpty()
        assertThat(flow.value.error).isEqualTo(ChatNotice.FILE_EXCLUSION_LIMIT.marker())
    }

    @Test
    fun `the list is read once per conversation and only where the server has the route`() = runTest {
        coEvery { repository.getFileExclusion("c1") } returns Result.Success(setOf("x"))
        val flow = MutableStateFlow(state())
        val exclusion = delegate(flow)

        exclusion.load()
        exclusion.load()
        advanceUntilIdle()

        assertThat(flow.value.history.excludedFiles).containsExactly("x")
        coVerify(exactly = 1) { repository.getFileExclusion("c1") }

        val old = MutableStateFlow(state(supported = false))
        delegate(old).load()
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.getFileExclusion(any()) }
    }
}
