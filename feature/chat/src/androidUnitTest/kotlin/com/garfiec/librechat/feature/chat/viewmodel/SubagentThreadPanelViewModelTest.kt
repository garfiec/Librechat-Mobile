package com.garfiec.librechat.feature.chat.viewmodel

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.FileRepository
import com.garfiec.librechat.core.data.repository.SubagentRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.content.AgentToolCall
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.model.subagent.SubagentThreadMessagesPage
import com.garfiec.librechat.core.network.client.ServerUrlProvider
import com.garfiec.librechat.feature.chat.util.ToolPartKey
import com.garfiec.librechat.feature.chat.util.ToolPartStatus
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SubagentThreadPanelViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val repository = mockk<SubagentRepository>()
    private val serverUrl = mockk<ServerUrlProvider> { every { getBaseUrl() } returns "https://chat.example" }
    private val thread = FollowedSubagentThread("parent-1", "child-1", "Research")

    private fun message(id: String, parent: String?, text: String = id, content: List<MessageContentPart>? = null) =
        Message(messageId = id, conversationId = "child-1", parentMessageId = parent, text = text, content = content)

    private fun previewCall() =
        AgentToolCall(id = "call_1", name = "web_search", output = "short", outputTruncated = true, outputLength = 16)

    private fun toolRow(call: AgentToolCall) =
        message("m1", null, content = listOf(MessageContentPart(type = ContentType.TOOL_CALL, toolCall = call)))

    private fun vm() = SubagentThreadPanelViewModel(repository, mockk<FileRepository>(), mockk<UserRepository>(), serverUrl)

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun opens_on_the_newest_page_and_pages_back_before_it() = runTest(dispatcher) {
        coEvery { repository.getThreadMessages("parent-1", "child-1", null) } returns
            Result.Success(SubagentThreadMessagesPage(listOf(message("m3", "m2"), message("m4", "m3")), earlier = "c1"))
        coEvery { repository.getThreadMessages("parent-1", "child-1", "c1") } returns
            Result.Success(SubagentThreadMessagesPage(listOf(message("m1", null), message("m2", "m1")), earlier = null))
        val vm = vm()

        vm.open(thread)
        assertThat(vm.uiState.value.displayMessages.map { it.message.messageId }).containsExactly("m3", "m4").inOrder()
        assertThat(vm.uiState.value.canLoadEarlier).isTrue()

        vm.loadEarlier()
        assertThat(vm.uiState.value.displayMessages.map { it.message.messageId })
            .containsExactly("m1", "m2", "m3", "m4").inOrder()
        assertThat(vm.uiState.value.canLoadEarlier).isFalse()
    }

    @Test
    fun a_refresh_keeps_the_older_pages_and_takes_the_newest_copy_of_a_row() = runTest(dispatcher) {
        coEvery { repository.getThreadMessages("parent-1", "child-1", null) } returnsMany listOf(
            Result.Success(SubagentThreadMessagesPage(listOf(message("m2", "m1", "partial")), earlier = "c1")),
            Result.Success(SubagentThreadMessagesPage(listOf(message("m2", "m1", "done"), message("m3", "m2")), earlier = "c0")),
        )
        coEvery { repository.getThreadMessages("parent-1", "child-1", "c1") } returns
            Result.Success(SubagentThreadMessagesPage(listOf(message("m1", null)), earlier = null))
        val vm = vm()
        vm.open(thread)
        vm.loadEarlier()

        vm.refresh()

        val shown = vm.uiState.value.displayMessages.map { it.message }
        assertThat(shown.map { it.messageId }).containsExactly("m1", "m2", "m3").inOrder()
        assertThat(shown[1].text).isEqualTo("done")
        // The refresh's cursor would page back over rows already loaded.
        assertThat(vm.uiState.value.canLoadEarlier).isFalse()
    }

    @Test
    fun a_missing_thread_says_so_without_a_retry() = runTest(dispatcher) {
        coEvery { repository.getThreadMessages(any(), any(), any()) } returns
            Result.Error(ApiException(statusCode = 404, message = "Not found"))
        val vm = vm()

        vm.open(thread)

        assertThat(vm.uiState.value.error).isEqualTo(SubagentThreadPanelError.NOT_FOUND)
        assertThat(vm.uiState.value.isLoading).isFalse()
    }

    @Test
    fun a_thread_the_index_no_longer_lists_is_gone_without_a_request() = runTest(dispatcher) {
        val vm = vm()

        vm.open(thread.copy(threadId = null))

        assertThat(vm.uiState.value.error).isEqualTo(SubagentThreadPanelError.NOT_FOUND)
        assertThat(vm.uiState.value.isLoading).isFalse()
        coVerify(exactly = 0) { repository.getThreadMessages(any(), any(), any()) }
    }

    @Test
    fun every_child_reply_is_written_by_the_threads_agent() = runTest(dispatcher) {
        val user = message("m1", null).copy(isCreatedByUser = true, sender = "User")
        val reply = message("m2", "m1").copy(sender = "agent_tBz", endpoint = "agents")
        coEvery { repository.getThreadMessages(any(), any(), any()) } returns
            Result.Success(SubagentThreadMessagesPage(listOf(user, reply)))
        val vm = vm()

        vm.open(thread.copy(authorName = "Counter", authorAvatar = "https://chat.example/a.png"))

        val (shownUser, shownReply) = vm.uiState.value.displayMessages
        assertThat(shownUser.message.sender).isEqualTo("User")
        assertThat(shownReply.message.sender).isEqualTo("Counter")
        assertThat(shownReply.avatar?.imageUrl).isEqualTo("https://chat.example/a.png")
        assertThat(shownReply.avatar?.endpointName).isEqualTo("agents")
    }

    @Test
    fun a_previewed_call_loads_through_the_parent_and_replaces_the_preview() = runTest(dispatcher) {
        val preview = previewCall()
        val full = AgentToolCall(id = "call_1", name = "web_search", output = "the whole output")
        val row = message(
            "m1",
            null,
            content = listOf(MessageContentPart(type = ContentType.TOOL_CALL, toolCall = preview)),
        )
        coEvery { repository.getThreadMessages(any(), any(), any()) } returns
            Result.Success(SubagentThreadMessagesPage(listOf(row)))
        coEvery { repository.getThreadToolCallPart("parent-1", "child-1", "m1", 0, "call_1", null, null) } returns
            Result.Success(full)
        val vm = vm()
        vm.open(thread)
        val key = ToolPartKey.of(preview, null)!!

        vm.requestToolPart(key)

        coVerify(exactly = 1) { repository.getThreadToolCallPart("parent-1", "child-1", "m1", 0, "call_1", null, null) }
        val shown = vm.uiState.value.displayMessages.single().message.content!!.single().toolCall
        assertThat(shown?.output).isEqualTo("the whole output")
        assertThat(vm.toolStatuses.value[key]).isNull()
    }

    @Test
    fun a_failed_part_reports_failure_for_the_card_to_retry() = runTest(dispatcher) {
        val preview = previewCall()
        val row = toolRow(preview)
        coEvery { repository.getThreadMessages(any(), any(), any()) } returns Result.Success(SubagentThreadMessagesPage(listOf(row)))
        coEvery { repository.getThreadToolCallPart(any(), any(), any(), any(), any(), any(), any()) } returns
            Result.Error(message = "offline")
        val vm = vm()
        vm.open(thread)
        val key = ToolPartKey.of(preview, null)!!

        vm.requestToolPart(key)

        assertThat(vm.toolStatuses.value[key]).isEqualTo(ToolPartStatus.FAILED)
    }
}
