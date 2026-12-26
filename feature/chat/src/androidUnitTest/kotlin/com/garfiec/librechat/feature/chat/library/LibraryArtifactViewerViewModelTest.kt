package com.garfiec.librechat.feature.chat.library

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.model.PermissionBits
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactAddress
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactFile
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactLinkState
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactVersion
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryArtifactViewerViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val repository = mockk<ArtifactsRepository>(relaxed = true)

    private fun address(version: Int, current: Int = version, permissions: Int = PermissionBits.VIEW) =
        LibraryArtifactAddress(
            artifact = LibraryArtifact(
                artifactId = "a1",
                title = "Plan",
                currentVersion = current,
                revision = 7,
                permissions = permissions,
            ),
            version = LibraryArtifactVersion(
                number = version,
                files = listOf(LibraryArtifactFile("index.html"), LibraryArtifactFile("data.json")),
            ),
            url = "https://art.example.com/v/$version",
        )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { repository.publicLinks } returns flowOf(true)
        coEvery { repository.view("a1", null) } returns Result.Success(address(3))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `the version on screen is the shown one only while the screen is up`() = runTest(testDispatcher) {
        val viewModel = LibraryArtifactViewerViewModel(repository, "a1", null)
        advanceUntilIdle()

        viewModel.setVisible(true)
        viewModel.setVisible(false)

        verify { repository.setShown(ArtifactVersionRef("a1", 3)) }
        verify { repository.setShown(null) }
        assertThat(viewModel.state.value.url).isEqualTo("https://art.example.com/v/3")
    }

    @Test
    fun `a report goes to the version shown, with requests for files it lacks marked not_in_artifact`() = runTest(testDispatcher) {
        val findings = slot<JsonObject>()
        coEvery { repository.report(any(), capture(findings), any()) } returns Result.Success(Unit)
        val viewModel = LibraryArtifactViewerViewModel(repository, "a1", null)
        advanceUntilIdle()

        viewModel.onFrameMessage(
            """{"method":"exhibit/report","params":{"status":"errors","errors":[],"violations":[],""" +
                """"failedRequests":[{"url":"data.json","reason":"network"},{"url":"other.json","reason":"network"}]}}""",
        )
        advanceUntilIdle()

        coVerify { repository.report(ArtifactVersionRef("a1", 3), any(), any()) }
        val reasons = findings.captured["failedRequests"]!!.jsonArray.map { it.jsonObject["reason"]!!.jsonPrimitive.content }
        assertThat(reasons).containsExactly("network", "not_in_artifact").inOrder()
    }

    @Test
    fun `only web and mail links are offered to open`() = runTest(testDispatcher) {
        val viewModel = LibraryArtifactViewerViewModel(repository, "a1", null)
        advanceUntilIdle()

        viewModel.onFrameMessage("""{"method":"ui/open-link","params":{"url":"intent://x#Intent;end"}}""")
        assertThat(viewModel.state.value.pendingLink).isNull()
        viewModel.onFrameMessage("""{"method":"ui/open-link","params":{"url":"https://example.com/a"}}""")
        assertThat(viewModel.state.value.pendingLink).isEqualTo("https://example.com/a")
    }

    @Test
    fun `a page that asks for live data says so with its web address until another version is shown`() = runTest(testDispatcher) {
        every { repository.webUrl("a1", 3) } returns "https://chat.example.com/a/a1?v=3"
        val viewModel = LibraryArtifactViewerViewModel(repository, "a1", null)
        advanceUntilIdle()

        viewModel.onFrameMessage("""{"method":"tools/call","params":null}""")
        assertThat(viewModel.state.value.liveDataWebUrl).isEqualTo("https://chat.example.com/a/a1?v=3")

        viewModel.show(null)
        advanceUntilIdle()
        assertThat(viewModel.state.value.liveDataWebUrl).isNull()
    }

    @Test
    fun `a link the page may not open is reported and not offered`() = runTest(testDispatcher) {
        val viewModel = LibraryArtifactViewerViewModel(repository, "a1", null)
        advanceUntilIdle()

        viewModel.onFrameMessage("""{"method":"exhibit/link-refused","params":{"url":"https://example.com/?d=1"}}""")

        assertThat(viewModel.state.value.pendingLink).isNull()
        assertThat(viewModel.state.value.actionError).isEqualTo(LibraryActionError.LINK_REFUSED)
    }

    @Test
    fun `restoring an older version builds on the newest and then shows it`() = runTest(testDispatcher) {
        coEvery { repository.view("a1", 1) } returns Result.Success(address(1, current = 3, permissions = PermissionBits.EDIT))
        coEvery { repository.restore("a1", 3, 1) } returns Result.Success(mockk(relaxed = true))
        val viewModel = LibraryArtifactViewerViewModel(repository, "a1", 1)
        advanceUntilIdle()
        assertThat(viewModel.state.value.outdated).isTrue()
        assertThat(viewModel.state.value.canRestore).isTrue()

        viewModel.restoreShown()
        advanceUntilIdle()

        coVerify { repository.restore("a1", 3, 1) }
        coVerify { repository.view("a1", null) }
    }

    @Test
    fun `a rename that lost to another edit says so and reads the artifact again`() = runTest(testDispatcher) {
        coEvery { repository.view("a1", null) } returns Result.Success(address(3, permissions = PermissionBits.EDIT))
        coEvery { repository.rename(any(), "New") } returns
            Result.Error(ApiException(409, "Conflict", body = """{"error":{"code":"version_conflict"}}"""))
        val viewModel = LibraryArtifactViewerViewModel(repository, "a1", null)
        advanceUntilIdle()

        viewModel.rename("New")
        advanceUntilIdle()

        assertThat(viewModel.state.value.actionError).isEqualTo(LibraryActionError.OUTDATED)
        coVerify(exactly = 1) { repository.view("a1", 3) }
    }

    @Test
    fun `a public link the server refuses stops the spinner and says so outside the sheet`() = runTest(testDispatcher) {
        coEvery { repository.link("a1") } returns Result.Success(LibraryArtifactLinkState(link = null))
        coEvery { repository.saveLink("a1", null) } returns
            Result.Error(ApiException(400, "Bad Request", body = """{"error":{"code":"invalid_request"}}"""))
        val viewModel = LibraryArtifactViewerViewModel(repository, "a1", null)
        advanceUntilIdle()
        viewModel.openSharing()
        advanceUntilIdle()

        viewModel.setPublicLink(true)
        advanceUntilIdle()

        assertThat(viewModel.state.value.link).isNull()
        assertThat(viewModel.state.value.actionError).isEqualTo(LibraryActionError.LINK)
    }
}
