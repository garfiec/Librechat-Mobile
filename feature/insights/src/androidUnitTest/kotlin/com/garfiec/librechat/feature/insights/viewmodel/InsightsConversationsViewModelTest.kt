package com.garfiec.librechat.feature.insights.viewmodel

import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.insights.InsightsConversation
import com.garfiec.librechat.core.model.insights.InsightsConversations
import com.garfiec.librechat.core.model.insights.InsightsScope
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InsightsConversationsViewModelTest {
    private val repository = FakeInsightsRepository()
    private val memory = InsightsMemory(InMemoryActiveAccountProvider())

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.opened() = InsightsConversationsViewModel(repository, memory).also { advanceUntilIdle() }

    private val InsightsConversationsViewModel.ids get() = uiState.value.conversations.map { it.conversationId }

    @Test
    fun `lists what Insights was showing`() = runTest {
        memory.state().update {
            it.copy(filter = InsightsFilter(InsightsPeriod.DAY, focus = InsightsFocus(InsightsScope.AGENTS, AGENT.id)))
        }
        assertThat(opened().ids).containsExactly("1")
        assertThat(repository.requests).containsExactly("24h agents agent_1 null 1")
    }

    @Test
    fun `opened before the scopes are known, it asks for them`() = runTest {
        assertThat(opened().uiState.value.focus).isEqualTo(InsightsFocus(InsightsScope.ALL))
        assertThat(repository.requests).containsExactly("7d all null null 1")

        repository.held = emptyList()
        assertThat(opened().uiState.value.noAccess).isTrue()
    }

    @Test
    fun `pages follow each other to the last, and a repeated row is dropped`() = runTest {
        repository.pages = { _, page ->
            Result.Success(InsightsConversations(listOf(InsightsConversation("same"), InsightsConversation("$page")), pages = 2))
        }
        val viewModel = opened()
        viewModel.loadMore()
        viewModel.loadMore()
        advanceUntilIdle()
        viewModel.loadMore()
        advanceUntilIdle()

        assertThat(viewModel.ids).containsExactly("same", "1", "2").inOrder()
        assertThat(repository.requests).hasSize(2)
    }

    @Test
    fun `a failed page keeps the rows and is asked for again`() = runTest {
        val viewModel = opened()
        val pages = repository.pages
        repository.pages = { _, _ -> Result.Error(message = "offline") }
        viewModel.loadMore()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.loadsMoreOnScroll).isFalse()
        assertThat(viewModel.uiState.value.loadMoreFailed).isTrue()

        repository.pages = pages
        viewModel.loadMore()
        advanceUntilIdle()
        assertThat(viewModel.ids).containsExactly("1", "2").inOrder()
    }

    @Test
    fun `a search waits for typing to stop and for three characters`() = runTest {
        val viewModel = opened()
        viewModel.setSearch("an")
        advanceUntilIdle()
        assertThat(repository.requests).hasSize(1)
        assertThat(viewModel.uiState.value.isTooShort).isTrue()

        viewModel.setSearch("ana")
        advanceTimeBy(100)
        assertThat(viewModel.uiState.value.isStale).isTrue()
        viewModel.setSearch(" anab ")
        advanceUntilIdle()
        assertThat(repository.requests.last()).isEqualTo("7d all null anab 1")
        assertThat(repository.requests).hasSize(2)
        assertThat(viewModel.ids).containsExactly("anab1")
    }

    @Test
    fun `a failed search does not show the rows of another, a failed refresh keeps its own`() = runTest {
        val viewModel = opened()
        repository.pages = { _, _ -> Result.Error(message = "offline") }
        viewModel.refresh()
        advanceUntilIdle()
        assertThat(viewModel.ids).containsExactly("1")
        assertThat(viewModel.uiState.value.loadFailed).isTrue()

        viewModel.setSearch("ana")
        runCurrent()
        advanceUntilIdle()
        assertThat(viewModel.ids).isEmpty()
        assertThat(viewModel.uiState.value.loadFailed).isTrue()
    }

    @Test
    fun `a refusal names no one`() = runTest {
        val viewModel = opened()
        repository.pages = { _, _ -> REFUSED }
        viewModel.refresh()
        advanceUntilIdle()

        assertThat(viewModel.ids).isEmpty()
        assertThat(viewModel.uiState.value.noAccess).isTrue()
    }
}
