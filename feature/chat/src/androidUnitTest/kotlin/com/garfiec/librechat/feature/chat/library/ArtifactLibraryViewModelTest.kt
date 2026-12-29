package com.garfiec.librechat.feature.chat.library

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactList
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ArtifactLibraryViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val repository = mockk<ArtifactsRepository> {
        every { available } returns flowOf(true)
        every { liveData } returns flowOf(false)
    }

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun serve(vararg ids: String) {
        coEvery { repository.list(any(), any(), any(), any()) } returns
            Result.Success(LibraryArtifactList(ids.map { LibraryArtifact(artifactId = it, title = it) }))
    }

    /** What the server holds, newest first, given out in pages of two; the cursor is a page's last id. */
    private var held = listOf("a1", "a2", "a3", "a4", "a5", "a6", "a7")

    private fun servePages() {
        coEvery { repository.list(any(), any(), any(), any()) } coAnswers {
            delay(1)
            val rest = held.drop(held.indexOf(arg<String?>(3)) + 1)
            val page = rest.take(2).map { LibraryArtifact(artifactId = it, title = it) }
            Result.Success(LibraryArtifactList(page, page.last().artifactId.takeIf { rest.size > 2 }))
        }
    }

    /** With the first two pages read. */
    private fun TestScope.paged(): ArtifactLibraryViewModel {
        servePages()
        return ArtifactLibraryViewModel(repository).also {
            advanceUntilIdle()
            it.loadMore()
            advanceUntilIdle()
        }
    }

    @Test
    fun `coming back keeps every page that was read, and paging goes on after it`() = runTest(dispatcher) {
        val viewModel = paged()
        held = listOf("a4", "a1", "a2", "a5", "a6", "a7")
        val shown = mutableListOf<List<String>>()
        backgroundScope.launch { viewModel.state.collect { shown += viewModel.ids() } }

        viewModel.refreshOnReturn()
        advanceUntilIdle()
        runCurrent()

        assertThat(shown.distinct()).containsExactly(listOf("a1", "a2", "a3", "a4"), listOf("a4", "a1", "a2", "a5")).inOrder()
        viewModel.loadMore()
        advanceUntilIdle()
        assertThat(viewModel.ids()).containsExactly("a4", "a1", "a2", "a5", "a6", "a7").inOrder()
    }

    @Test
    fun `a page asked for while the list is read again comes with it`() = runTest(dispatcher) {
        val viewModel = paged()
        held = held - "a1"

        viewModel.refreshOnReturn()
        runCurrent()
        viewModel.loadMore()
        advanceUntilIdle()

        assertThat(viewModel.ids()).containsExactly("a2", "a3", "a4", "a5", "a6", "a7").inOrder()
        assertThat(viewModel.state.value.loadingMore).isFalse()
    }

    @Test
    fun `coming back while a page is being read refreshes the list and gets the page`() = runTest(dispatcher) {
        val viewModel = paged()
        viewModel.loadMore()
        runCurrent()
        held = held - "a1"

        viewModel.refreshOnReturn()
        advanceUntilIdle()

        assertThat(viewModel.ids()).containsExactly("a2", "a3", "a4", "a5", "a6", "a7").inOrder()
        assertThat(viewModel.state.value.loadingMore).isFalse()
    }

    @Test
    fun `a search while a page is being read leaves paging working`() = runTest(dispatcher) {
        val viewModel = paged()
        viewModel.loadMore()
        runCurrent()

        viewModel.setQuery("a")
        viewModel.loadMore()
        advanceUntilIdle()
        assertThat(viewModel.ids()).containsExactly("a1", "a2")
        viewModel.loadMore()
        advanceUntilIdle()

        assertThat(viewModel.ids()).containsExactly("a1", "a2", "a3", "a4")
    }

    @Test
    fun `a refresh that fails partway keeps the list and its paging`() = runTest(dispatcher) {
        val viewModel = paged()
        coEvery { repository.list(any(), any(), any(), "a2") } returns Result.Error(ApiException(500, "Down"))

        viewModel.refreshOnReturn()
        advanceUntilIdle()
        assertThat(viewModel.ids()).containsExactly("a1", "a2", "a3", "a4")
        viewModel.loadMore()
        advanceUntilIdle()

        assertThat(viewModel.ids()).hasSize(6)
    }

    private fun ArtifactLibraryViewModel.ids() = state.value.rows.map { it.artifactId }

    @Test
    fun `coming back from an artifact takes one that is gone out of the list`() = runTest(dispatcher) {
        serve("a1", "a2")
        val viewModel = ArtifactLibraryViewModel(repository)
        viewModel.refreshOnReturn()
        runCurrent()
        coVerify(exactly = 1) { repository.list(any(), any(), any(), any()) }

        serve("a2")
        viewModel.refreshOnReturn()
        assertThat(viewModel.state.value.loading).isFalse()
        assertThat(viewModel.ids()).containsExactly("a1", "a2")
        runCurrent()

        assertThat(viewModel.ids()).containsExactly("a2")
    }

    @Test
    fun `a refresh on the way back that fails leaves the list as it was`() = runTest(dispatcher) {
        serve("a1")
        val viewModel = ArtifactLibraryViewModel(repository)
        runCurrent()
        coEvery { repository.list(any(), any(), any(), any()) } returns Result.Error(ApiException(500, "Down"))

        viewModel.refreshOnReturn()
        runCurrent()

        assertThat(viewModel.ids()).containsExactly("a1")
        assertThat(viewModel.state.value.failed).isFalse()
    }
}
