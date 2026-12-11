package com.garfiec.librechat.feature.chat.viewmodel

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.SubagentRepository
import com.garfiec.librechat.core.model.subagent.SubagentIndex
import com.garfiec.librechat.core.model.subagent.SubagentSummary
import com.garfiec.librechat.core.model.subagent.SubagentThreadView
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * The seam the lead named: what a 404 from the index is allowed to mean.
 *
 * It covers three unrelated conditions behind one body — the conversation is missing, is not the
 * caller's, or **is itself a subagent thread**. None of them says the deployment lacks the routes,
 * so remembering one would let a single conversation with no children turn the feature off
 * everywhere else. That is the queued-turn latch mistake in a different shape, which is why it is
 * asserted rather than described.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SubagentThreadsViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val repository = mockk<SubagentRepository>()

    private val toolChild = SubagentSummary(
        threadId = "child-1",
        parentToolCallId = "call_abc",
        subagentType = "researcher",
        title = "Research",
        origin = "tool",
        status = "completed",
    )
    private val eventChild = SubagentSummary(
        threadId = "child-2",
        subagentType = "watcher",
        title = "Inbox watcher",
        origin = "event",
        status = "running",
    )

    private val otherChild = SubagentSummary(
        threadId = "child-9",
        subagentType = "auditor",
        title = "Another conversation's child",
        origin = "tool",
        status = "completed",
    )

    private fun view(threadId: String, nextCursor: String? = null) = SubagentThreadView(
        threadId = threadId,
        title = "Research",
        nextCursor = nextCursor,
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { repository.isRuledOutForServer() } returns false
        every { repository.supportsThreadMessages() } returns false
        coEvery { repository.getChildren(any()) } returns
            Result.Success(SubagentIndex(children = listOf(toolChild, eventChild)))
        coEvery { repository.getThread(any(), any()) } answers {
            Result.Success(view(secondArg()))
        }
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun a_404_never_becomes_a_verdict_about_the_server() = runTest(dispatcher) {
        coEvery { repository.getChildren("convo-1") } returns
            Result.Error(ApiException(statusCode = 404, message = "Conversation not found"))
        val vm = SubagentThreadsViewModel(repository)

        vm.openFor("convo-1", null)
        assertThat(vm.uiState.value.hasNoChildView).isTrue()

        // Reopening asks again. A remembered 404 here is how one childless conversation would
        // suppress the feature for every other one.
        vm.openFor("convo-1", null)

        coVerify(exactly = 2) { repository.getChildren("convo-1") }
    }

    @Test
    fun a_transient_failure_is_not_remembered_either() = runTest(dispatcher) {
        coEvery { repository.getChildren("convo-1") } returns Result.Error(message = "offline")
        val vm = SubagentThreadsViewModel(repository)

        vm.openFor("convo-1", null)
        assertThat(vm.uiState.value.error).isEqualTo("offline")
        assertThat(vm.uiState.value.hasNoChildView).isFalse()

        vm.openFor("convo-1", null)

        // Pinned, the sheet would stay broken for this conversation until the entry is recreated.
        coVerify(exactly = 2) { repository.getChildren("convo-1") }
    }

    @Test
    fun a_server_known_to_predate_the_routes_is_never_asked() = runTest(dispatcher) {
        every { repository.isRuledOutForServer() } returns true
        val vm = SubagentThreadsViewModel(repository)

        vm.openFor("convo-1", null)

        coVerify(exactly = 0) { repository.getChildren(any()) }
        assertThat(vm.uiState.value.hasNoChildView).isTrue()
    }

    @Test
    fun a_reopen_reads_the_index_again_and_reaches_a_later_child() = runTest(dispatcher) {
        val laterChild = SubagentSummary(
            threadId = "child-3",
            parentToolCallId = "call_later",
            subagentType = "researcher",
            title = "Follow-up",
            origin = "tool",
            status = "running",
        )
        val vm = SubagentThreadsViewModel(repository)
        vm.openFor("convo-1", null)

        // A later turn spawns another child; its card then opens the sheet again.
        coEvery { repository.getChildren("convo-1") } returns
            Result.Success(SubagentIndex(children = listOf(toolChild, eventChild, laterChild)))
        vm.openFor("convo-1", "call_later")

        coVerify(exactly = 2) { repository.getChildren("convo-1") }
        coVerify(exactly = 1) { repository.getThread("convo-1", "child-3") }
        assertThat(vm.uiState.value.openThreadId).isEqualTo("child-3")
        assertThat(vm.uiState.value.children.map { it.threadId }).contains("child-3")
    }

    @Test
    fun a_reopen_while_the_index_is_in_flight_does_not_read_twice() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        coEvery { repository.getChildren("convo-1") } coAnswers {
            gate.await()
            Result.Success(SubagentIndex(children = listOf(toolChild, eventChild)))
        }
        val vm = SubagentThreadsViewModel(repository)

        vm.openFor("convo-1", null)
        vm.openFor("convo-1", "call_abc")
        gate.complete(Unit)
        runCurrent()

        coVerify(exactly = 1) { repository.getChildren("convo-1") }
        coVerify(exactly = 1) { repository.getThread("convo-1", "child-1") }
    }

    @Test
    fun a_card_opens_its_own_child_by_joining_on_the_tool_call() = runTest(dispatcher) {
        // The card knows a tool_call id; `threadId` exists only in the index, so the join is the
        // only way a card can reach its child at all.
        val vm = SubagentThreadsViewModel(repository)

        vm.openFor("convo-1", "call_abc")

        coVerify(exactly = 1) { repository.getThread("convo-1", "child-1") }
        assertThat(vm.uiState.value.openThreadId).isEqualTo("child-1")
    }

    @Test
    fun a_background_task_card_opens_the_thread_it_names() = runTest(dispatcher) {
        // A polled subagent task carries `subagent_thread_id` (v0.8.9-rc1), so no join is needed,
        // and a thread the bounded index left out still opens.
        val vm = SubagentThreadsViewModel(repository)

        vm.openFor("convo-1", null, focusThreadId = "child-unlisted")

        coVerify(exactly = 1) { repository.getThread("convo-1", "child-unlisted") }
        assertThat(vm.uiState.value.openThreadId).isEqualTo("child-unlisted")
    }

    @Test
    fun a_tool_call_the_index_does_not_name_opens_the_list() = runTest(dispatcher) {
        val vm = SubagentThreadsViewModel(repository)

        vm.openFor("convo-1", "call_unknown")

        coVerify(exactly = 0) { repository.getThread(any(), any()) }
        assertThat(vm.uiState.value.isShowingThread).isFalse()
        // The event-spawned child is still listed — it has no tool call and no card, so this is
        // the only surface it can ever be reached from.
        assertThat(vm.uiState.value.children.map { it.threadId }).contains("child-2")
    }

    @Test
    fun reopening_after_viewing_a_child_lands_on_the_list_again() = runTest(dispatcher) {
        val vm = SubagentThreadsViewModel(repository)
        vm.openFor("convo-1", "call_abc")
        assertThat(vm.uiState.value.isShowingThread).isTrue()

        // Dismissed while a child was open, then reopened from somewhere with no focus.
        vm.openFor("convo-1", null)

        assertThat(vm.uiState.value.isShowingThread).isFalse()
    }

    @Test
    fun older_history_is_paged_by_the_cursor_the_server_gave() = runTest(dispatcher) {
        coEvery { repository.getThread("convo-1", "child-1") } returns
            Result.Success(view("child-1", nextCursor = "task-0:assistant"))
        coEvery { repository.getOlderPage(any(), any(), any()) } returns
            Result.Success(view("child-1", nextCursor = null))
        val vm = SubagentThreadsViewModel(repository)
        vm.openFor("convo-1", "call_abc")
        assertThat(vm.uiState.value.canLoadOlder).isTrue()

        vm.loadOlder("convo-1")

        coVerify(exactly = 1) { repository.getOlderPage("convo-1", "child-1", "task-0:assistant") }
        assertThat(vm.uiState.value.canLoadOlder).isFalse()
    }

    @Test
    fun a_vanished_history_chain_is_not_offered_as_a_load_more() = runTest(dispatcher) {
        // `historyUnavailable` means no cursor will bring the missing rows back. Offering the
        // button would spin on nothing.
        coEvery { repository.getThread("convo-1", "child-1") } returns Result.Success(
            SubagentThreadView(
                threadId = "child-1",
                nextCursor = "task-0:assistant",
                historyTruncated = true,
                historyUnavailable = true,
            ),
        )
        val vm = SubagentThreadsViewModel(repository)

        vm.openFor("convo-1", "call_abc")

        assertThat(vm.uiState.value.canLoadOlder).isFalse()
        assertThat(vm.uiState.value.olderHistoryUnavailable).isTrue()
    }

    /**
     * `openThread` and `loadOlder` both re-check what the user is looking at before they write;
     * the index read was the one async landing that did not. A slow `getChildren` for A that
     * returns after the sheet moved to B writes A's children — and A's threadIds — into B's
     * state, and `focusChild` then fetches against A under B's header.
     */
    @Test
    fun a_slow_index_does_not_land_on_another_conversation() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        coEvery { repository.getChildren("convo-1") } coAnswers {
            gate.await()
            Result.Success(SubagentIndex(children = listOf(toolChild, eventChild)))
        }
        coEvery { repository.getChildren("convo-2") } returns
            Result.Success(SubagentIndex(children = listOf(otherChild)))
        val vm = SubagentThreadsViewModel(repository)

        vm.openFor("convo-1", null)
        // The user backs out and opens a different conversation's sheet before A answers.
        vm.openFor("convo-2", null)
        gate.complete(Unit)
        runCurrent()

        assertThat(vm.uiState.value.children.map { it.threadId }).containsExactly("child-9")
    }

    /** The same guard on the failure arm: A's error must not clear the state B is loading under. */
    @Test
    fun a_slow_index_failure_does_not_land_on_another_conversation() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        coEvery { repository.getChildren("convo-1") } coAnswers {
            gate.await()
            Result.Error(ApiException(statusCode = 404, message = "not found"))
        }
        coEvery { repository.getChildren("convo-2") } returns
            Result.Success(SubagentIndex(children = listOf(otherChild)))
        val vm = SubagentThreadsViewModel(repository)

        vm.openFor("convo-1", null)
        vm.openFor("convo-2", null)
        gate.complete(Unit)
        runCurrent()

        assertThat(vm.uiState.value.hasNoChildView).isFalse()
        assertThat(vm.uiState.value.children.map { it.threadId }).containsExactly("child-9")
    }

    @Test
    fun paging_does_not_stack_requests() = runTest(dispatcher) {
        coEvery { repository.getThread("convo-1", "child-1") } returns
            Result.Success(view("child-1", nextCursor = "task-0:assistant"))
        coEvery { repository.getOlderPage(any(), any(), any()) } returns
            Result.Success(view("child-1", nextCursor = "task--1:assistant"))
        val vm = SubagentThreadsViewModel(repository)
        vm.openFor("convo-1", "call_abc")

        vm.loadOlder("convo-1")
        vm.loadOlder("convo-1")

        // Two taps, two pages — but each waits for the last. The guard is on `isLoadingOlder`,
        // which the unconfined dispatcher clears between these, so this pins the cursor advancing
        // rather than the same page being asked for twice.
        coVerify(exactly = 1) { repository.getOlderPage("convo-1", "child-1", "task-0:assistant") }
    }

    @Test
    fun on_a_server_that_pages_child_messages_opening_a_child_hands_it_to_the_panel() = runTest(dispatcher) {
        every { repository.supportsThreadMessages() } returns true
        val vm = SubagentThreadsViewModel(repository)
        vm.openFor("convo-1", null, followsInPanel = true)

        vm.openThread("convo-1", "child-1")

        assertThat(vm.uiState.value.followed).isEqualTo(FollowedSubagentThread("convo-1", "child-1", "Research"))
        coVerify(exactly = 0) { repository.getThread(any(), any()) }
        vm.onFollowedHandled()
        assertThat(vm.uiState.value.followed).isNull()
    }

    @Test
    fun a_card_naming_its_thread_opens_the_panel_with_the_index_title_and_children() = runTest(dispatcher) {
        every { repository.supportsThreadMessages() } returns true
        val vm = SubagentThreadsViewModel(repository)

        vm.openFor("convo-1", focusParentToolCallId = null, focusThreadId = "child-2", followsInPanel = true)

        // The sheet authors the thread from these children (withAuthor), so they must be read.
        assertThat(vm.uiState.value.followed).isEqualTo(FollowedSubagentThread("convo-1", "child-2", "Inbox watcher"))
        assertThat(vm.uiState.value.children).containsExactly(toolChild, eventChild)
    }

    @Test
    fun a_card_naming_a_thread_the_bounded_index_left_out_still_opens_the_panel() = runTest(dispatcher) {
        every { repository.supportsThreadMessages() } returns true
        val vm = SubagentThreadsViewModel(repository)

        vm.openFor("convo-1", focusParentToolCallId = null, focusThreadId = "child-unlisted", followsInPanel = true)

        assertThat(vm.uiState.value.followed).isEqualTo(FollowedSubagentThread("convo-1", "child-unlisted", ""))
    }

    @Test
    fun without_a_panel_the_bounded_view_opens_in_the_sheet() = runTest(dispatcher) {
        every { repository.supportsThreadMessages() } returns true
        val vm = SubagentThreadsViewModel(repository)
        vm.openFor("convo-1", null, followsInPanel = false)

        vm.openThread("convo-1", "child-1")

        assertThat(vm.uiState.value.followed).isNull()
        assertThat(vm.uiState.value.openThread?.threadId).isEqualTo("child-1")
    }

    @Test
    fun a_card_whose_child_the_whole_index_lacks_opens_the_panel_on_its_gone_state() = runTest(dispatcher) {
        every { repository.supportsThreadMessages() } returns true
        val vm = SubagentThreadsViewModel(repository)

        vm.openFor("convo-1", focusParentToolCallId = "call_deleted", followsInPanel = true)

        assertThat(vm.uiState.value.followed).isEqualTo(FollowedSubagentThread("convo-1", threadId = null, title = ""))
    }

    @Test
    fun a_truncated_index_that_lacks_the_child_stays_on_the_list() = runTest(dispatcher) {
        every { repository.supportsThreadMessages() } returns true
        coEvery { repository.getChildren(any()) } returns
            Result.Success(SubagentIndex(children = listOf(toolChild), childrenTruncated = true))
        val vm = SubagentThreadsViewModel(repository)

        vm.openFor("convo-1", focusParentToolCallId = "call_deleted", followsInPanel = true)

        assertThat(vm.uiState.value.followed).isNull()
        assertThat(vm.uiState.value.children).containsExactly(toolChild)
    }

    @Test
    fun the_followed_thread_is_written_by_the_agent_the_index_names() {
        val child = toolChild.copy(agentId = "agent_1")
        val thread = FollowedSubagentThread("convo-1", "child-1", "Research")

        val authored = thread.withAuthor(listOf(child), mapOf("agent_1" to "Counter"), mapOf("agent_1" to "https://x/a.png"))

        assertThat(authored.authorName).isEqualTo("Counter")
        assertThat(authored.authorAvatar).isEqualTo("https://x/a.png")
        // An agent the reader's list lacks leaves the stored senders.
        assertThat(thread.withAuthor(listOf(child), emptyMap(), emptyMap())).isEqualTo(thread)
    }
}
