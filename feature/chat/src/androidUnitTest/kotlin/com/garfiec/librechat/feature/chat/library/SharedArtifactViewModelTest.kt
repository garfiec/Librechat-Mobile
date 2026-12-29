package com.garfiec.librechat.feature.chat.library

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ShareRepository
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.exhibits.SharedArtifactAddress
import com.garfiec.librechat.core.model.exhibits.SharedArtifactSource
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SharedArtifactViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val source = SharedArtifactSource.PublicLink("L1")
    private val repository = mockk<ShareRepository>()
    private val config = MutableStateFlow<StartupConfig?>(null)
    private val configRepository = mockk<ConfigRepository> { every { startupConfig } returns config }

    private fun viewModel() = SharedArtifactViewModel(repository, configRepository, source, testDispatcher.scheduler.timeSource)

    private fun failure(status: Int) = Result.Error(ApiException(status, "no"))

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        coEvery { repository.getSharedArtifact(source) } returns
            Result.Success(SharedArtifactAddress("Q3", "html", "https://art/1"))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `it shows the artifact under the server's own name`() = runTest(testDispatcher) {
        val viewModel = viewModel()
        config.value = StartupConfig(appTitle = "Acme Chat")
        advanceUntilIdle()

        val state = viewModel.state.value
        assertThat(state.title).isEqualTo("Q3")
        assertThat(state.url).isEqualTo("https://art/1")
        assertThat(state.appName).isEqualTo("Acme Chat")
        assertThat(state.isLink).isTrue()
    }

    @Test
    fun `an address the server no longer knows is gone, any other failure can be retried`() = runTest(testDispatcher) {
        coEvery { repository.getSharedArtifact(source) } returns failure(404)
        val viewModel = viewModel()
        advanceUntilIdle()
        assertThat(viewModel.state.value.problem).isEqualTo(SharedArtifactProblem.GONE)

        coEvery { repository.getSharedArtifact(source) } returns failure(429)
        viewModel.load()
        advanceUntilIdle()
        assertThat(viewModel.state.value.problem).isEqualTo(SharedArtifactProblem.LOAD)
    }

    @Test
    fun `the page's findings and calls go nowhere`() = runTest(testDispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.onFrameMessage("""{"method":"exhibit/report","params":{"status":"ok","errors":[]}}""")
        viewModel.onFrameMessage("""{"method":"tools/call","params":null}""")
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.getSharedArtifact(source) }
        confirmVerified(repository)
        assertThat(viewModel.state.value.problem).isNull()
    }

    @Test
    fun `a place is opened through the same share, without the address of what is in it`() = runTest(testDispatcher) {
        val slot = buildJsonObject {
            put("isShown", true)
            put("url", "https://art/x")
            put("artifactId", "a2")
            put("version", 3)
        }
        coEvery { repository.openSharedPlace(source, "t1") } returns Result.Success(slot)
        coEvery { repository.openSharedPlace(source, "t2") } returns failure(404)
        val viewModel = viewModel()
        advanceUntilIdle()
        val replies = mutableListOf<String>()

        viewModel.onFrameMessage("""{"method":"exhibit/ticket","params":{"id":1,"ticket":"t1"}}""", replies::add)
        advanceUntilIdle()
        viewModel.onFrameMessage("""{"method":"exhibit/ticket","params":{"id":2,"ticket":"t2"}}""", replies::add)
        advanceUntilIdle()

        assertThat(replies).containsExactly("""{"id":1,"slot":$slot}""", """{"id":2,"status":404}""").inOrder()
    }

    @Test
    fun `an address that ends is replaced once, and a failure leaves the page up`() = runTest(testDispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()
        coEvery { repository.getSharedArtifact(source) } returns failure(500)

        viewModel.onFrameMessage("""{"method":"exhibit/lost","params":null}""")
        viewModel.onFrameMessage("""{"method":"exhibit/lost","params":null}""")
        advanceUntilIdle()

        coVerify(exactly = 2) { repository.getSharedArtifact(source) }
        assertThat(viewModel.state.value.url).isEqualTo("https://art/1")
        assertThat(viewModel.state.value.problem).isNull()
    }

    @Test
    fun `a link of the page waits for an answer`() = runTest(testDispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.onFrameMessage("""{"method":"ui/open-link","params":{"url":"javascript:alert(1)"}}""")
        assertThat(viewModel.state.value.pendingLink).isNull()
        viewModel.onFrameMessage("""{"method":"ui/open-link","params":{"url":"https://example.com"}}""")
        assertThat(viewModel.state.value.pendingLink).isEqualTo("https://example.com")
    }

    @Test
    fun `an answered link question is not followed by another within a second`() = runTest(testDispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.onFrameMessage(OPEN_LINK)
        viewModel.dismissLink()

        advanceTimeBy(999)
        viewModel.onFrameMessage(OPEN_LINK)
        assertThat(viewModel.state.value.pendingLink).isNull()

        advanceTimeBy(1)
        viewModel.onFrameMessage(OPEN_LINK)
        assertThat(viewModel.state.value.pendingLink).isEqualTo("https://example.com")
    }

    @Test
    fun `a page that says nothing is loaded from a new address once, then can be retried`() = runTest(testDispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()
        val round = viewModel.state.value.round

        viewModel.onFrameMessage(SILENT)
        advanceUntilIdle()
        assertThat(viewModel.state.value.problem).isNull()
        assertThat(viewModel.state.value.round).isEqualTo(round + 1)
        viewModel.onFrameMessage(SILENT)
        advanceUntilIdle()
        assertThat(viewModel.state.value.problem).isEqualTo(SharedArtifactProblem.FRAME)
        coVerify(exactly = 2) { repository.getSharedArtifact(source) }

        viewModel.load()
        advanceUntilIdle()
        viewModel.onFrameMessage("""{"method":"ui/notifications/initialized","params":null}""")
        viewModel.onFrameMessage(SILENT)
        advanceUntilIdle()
        assertThat(viewModel.state.value.problem).isNull()
    }

    private companion object {
        const val OPEN_LINK = """{"method":"ui/open-link","params":{"url":"https://example.com"}}"""
        const val SILENT = """{"method":"exhibit/silent","params":null}"""
    }
}
