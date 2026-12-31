package com.garfiec.librechat.feature.chat.library

import androidx.lifecycle.SavedStateHandle
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.data.repository.LiveArtifactsRepository
import com.garfiec.librechat.core.data.repository.LiveCallEvent
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactAddress
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactLive
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactVersion
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactView
import com.garfiec.librechat.core.model.exhibits.LibraryLiveCall
import com.garfiec.librechat.core.model.exhibits.LiveCallLine
import com.garfiec.librechat.core.model.exhibits.LiveSettings
import com.google.common.truth.Truth.assertThat
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Test

/** Through the viewer, which it moves on. */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryArtifactFollowerTest {
    private val testDispatcher = StandardTestDispatcher()
    private val made = MutableSharedFlow<ArtifactVersionRef>()
    private val repository = mockk<ArtifactsRepository>(relaxed = true) { every { published } returns made }
    private val liveRepository = mockk<LiveArtifactsRepository>(relaxed = true) {
        every { settings } returns LiveSettings(cacheSeconds = 60, minRefreshSeconds = 10)
        coEvery { userId() } returns "u1"
    }
    private var mayServe = false

    private fun next(version: Int) = "https://art.example.com/v/$version"

    private fun address(version: Int, current: Int = version) = LibraryArtifactAddress(
        artifact = LibraryArtifact(artifactId = "a1", title = "Plan", currentVersion = current),
        version = LibraryArtifactVersion(number = version),
        url = next(version),
    )

    private fun viewModel(version: Int?, savedState: SavedStateHandle = SavedStateHandle()) = LibraryArtifactViewerViewModel(
        repository = repository,
        liveRepository = liveRepository,
        mcpRepository = mockk(relaxed = true),
        permissionsRepository = mockk(relaxed = true),
        roleRepository = mockk { every { userPermissions } returns MutableStateFlow(null) },
        support = { mayServe },
        era = LiveEra(),
        savedState = savedState,
        artifactId = "a1",
        version = version,
        clock = testDispatcher.scheduler.timeSource,
    )

    private fun SavedStateHandle.restored() = SavedStateHandle(keys().associateWith<String, Any?> { this[it] })

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { repository.publicLinks } returns flowOf(true)
        every { repository.liveData } returns flowOf(true)
        coEvery { repository.view("a1", null) } returns Result.Success(address(3))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    /** A viewer that is up, on the newest version 3, and hears of version 4. */
    private suspend fun TestScope.following(version: Int? = null): LibraryArtifactViewerViewModel {
        val viewModel = viewModel(version)
        viewModel.setVisible(true)
        viewModel.setStarted(true)
        advanceUntilIdle()
        coEvery { repository.view("a1", null) } returns Result.Success(address(4))
        coEvery { repository.get("a1") } returns Result.Success(LibraryArtifactView(address(4).artifact))
        made.emit(ArtifactVersionRef("a1", 4))
        runCurrent()
        return viewModel
    }

    @Test
    fun `a newer version loads beneath the page, takes its place once loaded, and is said once`() = runTest(testDispatcher) {
        val viewModel = following()
        viewModel.onFrameMessage(pageReport("errors", errors = """{"message":"old"}"""), from = next(3))
        val before = viewModel.state.value
        assertThat(before.version).isEqualTo(3)
        assertThat(before.url).isEqualTo(next(3))
        assertThat(before.next).isEqualTo(LibraryNextPage(next(4)))
        assertThat(before.problems).isNotNull()

        // The same version again, as from the call's end, doesn't start over.
        made.emit(ArtifactVersionRef("a1", 4))
        runCurrent()
        viewModel.onFrameMessage(INITIALIZED, from = next(4))
        runCurrent()

        val after = viewModel.state.value
        assertThat(after.version).isEqualTo(4)
        assertThat(after.url).isEqualTo(next(4))
        assertThat(after.next).isNull()
        assertThat(after.round).isEqualTo(before.round)
        assertThat(after.problems).isNull()
        assertThat(after.outdated).isFalse()
        assertThat(after.updatedTo).isEqualTo(4)
        viewModel.endUpdate(4)
        assertThat(viewModel.state.value.updatedTo).isNull()
        coVerify(exactly = 2) { repository.view("a1", null) }
        verify { repository.setShown(ArtifactVersionRef("a1", 4), follows = true) }
    }

    @Test
    fun `a next page that has loaded waits beneath until it has been drawn, or for a while`() = runTest(testDispatcher) {
        val drawn = following()
        val onPaint = mutableListOf<() -> Unit>()
        drawn.onFrameMessage(INITIALIZED, from = next(4), whenPainted = { onPaint += it })
        advanceTimeBy(1_000)
        assertThat(drawn.state.value.version).isEqualTo(3)
        assertThat(drawn.state.value.next).isEqualTo(LibraryNextPage(next(4)))
        onPaint.single()()
        runCurrent()
        assertThat(drawn.state.value.version).isEqualTo(4)

        coEvery { repository.view("a1", null) } returns Result.Success(address(3))
        val undrawn = following()
        undrawn.onFrameMessage(INITIALIZED, from = next(4), whenPainted = {})
        advanceTimeBy(9_000)
        assertThat(undrawn.state.value.version).isEqualTo(3)
        advanceUntilIdle()
        assertThat(undrawn.state.value.version).isEqualTo(4)
    }

    @Test
    fun `a page's messages count for its own version, and those of one that is gone for none`() = runTest(testDispatcher) {
        coEvery { repository.report(any(), any(), any()) } returns Result.Success(Unit)
        val viewModel = following()

        viewModel.onFrameMessage(pageReport("blank"), from = next(4))
        runCurrent()
        viewModel.onFrameMessage(pageReport("errors", errors = """{"message":"old"}"""), from = next(3))
        runCurrent()

        assertThat(viewModel.state.value.problems).isEqualTo(LibraryProblems())
        coVerify(exactly = 1) { repository.report(ArtifactVersionRef("a1", 4), any(), any()) }
        coVerify(exactly = 0) { repository.report(ArtifactVersionRef("a1", 3), any(), any()) }
    }

    @Test
    fun `a next page that never says it loaded is shown after a while, or when the screen goes`() = runTest(testDispatcher) {
        val waited = following()
        advanceTimeBy(9_000)
        assertThat(waited.state.value.version).isEqualTo(3)
        advanceUntilIdle()
        assertThat(waited.state.value.version).isEqualTo(4)

        coEvery { repository.view("a1", null) } returns Result.Success(address(3))
        val left = following()
        assertThat(left.state.value.version).isEqualTo(3)
        left.setVisible(false)
        runCurrent()
        assertThat(left.state.value.version).isEqualTo(4)
    }

    @Test
    fun `an older version the user chose stays, and learns what the newest is`() = runTest(testDispatcher) {
        coEvery { repository.view("a1", 1) } returns Result.Success(address(1, current = 3))
        val viewModel = following(version = 1)
        advanceUntilIdle()

        assertThat(viewModel.state.value.version).isEqualTo(1)
        assertThat(viewModel.state.value.currentVersion).isEqualTo(4)
        assertThat(viewModel.state.value.next).isNull()
        assertThat(viewModel.state.value.updatedTo).isNull()
        verify { repository.setShown(ArtifactVersionRef("a1", 1), follows = false) }
    }

    @Test
    fun `choosing a version ends the wait for the newer one`() = runTest(testDispatcher) {
        coEvery { repository.view("a1", 1) } returns Result.Success(address(1, current = 4))
        val viewModel = following()

        viewModel.show(1)
        advanceUntilIdle()

        assertThat(viewModel.state.value.version).isEqualTo(1)
        assertThat(viewModel.state.value.next).isNull()
    }

    @Test
    fun `a newer version that can't be read leaves the page and offers the way to it`() = runTest(testDispatcher) {
        val viewModel = viewModel(null)
        viewModel.setVisible(true)
        advanceUntilIdle()
        coEvery { repository.view("a1", null) } returns Result.Error(ApiException(500, "Down"))

        made.emit(ArtifactVersionRef("a1", 4))
        advanceUntilIdle()

        assertThat(viewModel.state.value.url).isEqualTo(next(3))
        assertThat(viewModel.state.value.outdated).isTrue()
    }

    @Test
    fun `a next page that can't load leaves the one on screen, and the version after it is tried again`() = runTest(testDispatcher) {
        val viewModel = following()
        viewModel.onFrameMessage(SILENT, from = next(4))
        runCurrent()

        val left = viewModel.state.value
        assertThat(left.url).isEqualTo(next(3))
        assertThat(left.next).isNull()
        assertThat(left.frameFailed).isFalse()
        assertThat(left.updatedTo).isNull()
        assertThat(left.outdated).isTrue()

        coEvery { repository.view("a1", null) } returns Result.Success(address(5))
        made.emit(ArtifactVersionRef("a1", 5))
        runCurrent()
        viewModel.onFrameMessage(INITIALIZED, from = next(5))
        runCurrent()
        assertThat(viewModel.state.value.version).isEqualTo(5)
        assertThat(viewModel.state.value.updatedTo).isEqualTo(5)
    }

    @Test
    fun `a newer version that couldn't be read is tried again when the user comes back`() = runTest(testDispatcher) {
        val viewModel = viewModel(null)
        viewModel.setVisible(true)
        viewModel.setStarted(true)
        advanceUntilIdle()
        coEvery { repository.view("a1", null) } returns Result.Error(ApiException(500, "Down"))
        made.emit(ArtifactVersionRef("a1", 4))
        advanceUntilIdle()
        assertThat(viewModel.state.value.version).isEqualTo(3)
        coEvery { repository.get("a1") } returns Result.Success(LibraryArtifactView(address(4).artifact))
        coEvery { repository.view("a1", null) } returns Result.Success(address(4))

        viewModel.setStarted(false)
        viewModel.setStarted(true)
        advanceUntilIdle()

        assertThat(viewModel.state.value.version).isEqualTo(4)
    }

    @Test
    fun `a change that tells of a newer version doesn't end the following`() = runTest(testDispatcher) {
        val viewModel = viewModel(null)
        viewModel.setVisible(true)
        advanceUntilIdle()
        coEvery { repository.setArchived("a1", true) } returns Result.Success(address(3, current = 4).artifact)
        coEvery { repository.view("a1", null) } returns Result.Success(address(4))

        viewModel.setArchived(true)
        advanceUntilIdle()

        assertThat(viewModel.state.value.version).isEqualTo(4)
    }

    @Test
    fun `a page that loads again and finds a newer version moves on to it`() = runTest(testDispatcher) {
        val viewModel = viewModel(null)
        viewModel.setVisible(true)
        advanceUntilIdle()
        coEvery { repository.view("a1", 3) } returns Result.Success(address(3, current = 4))
        coEvery { repository.view("a1", null) } returns Result.Success(address(4))

        viewModel.retry()
        advanceUntilIdle()

        assertThat(viewModel.state.value.version).isEqualTo(4)
        assertThat(viewModel.state.value.updatedTo).isEqualTo(4)
    }

    @Test
    fun `a viewer restored after the app was ended opens the newest only if it was following`() = runTest(testDispatcher) {
        coEvery { repository.view("a1", 3) } returns Result.Success(address(3))
        val followed = SavedStateHandle()
        viewModel(3, followed).setVisible(true)
        advanceUntilIdle()
        coEvery { repository.view("a1", 3) } returns Result.Success(address(3, current = 5))
        coEvery { repository.view("a1", null) } returns Result.Success(address(5))

        val restored = viewModel(3, followed.restored())
        val older = SavedStateHandle()
        val card = viewModel(3, older)
        advanceUntilIdle()
        val restoredCard = viewModel(3, older.restored())
        advanceUntilIdle()

        assertThat(restored.state.value.version).isEqualTo(5)
        assertThat(card.state.value.version).isEqualTo(3)
        assertThat(restoredCard.state.value.version).isEqualTo(3)
    }

    @Test
    fun `an older version the user chose stays through a change to the artifact and a return to it`() = runTest(testDispatcher) {
        coEvery { repository.view("a1", 1) } returns Result.Success(address(1, current = 3))
        coEvery { repository.setArchived("a1", true) } returns Result.Success(address(4).artifact)
        coEvery { repository.get("a1") } returns Result.Success(LibraryArtifactView(address(4).artifact))
        val viewModel = viewModel(null)
        viewModel.setVisible(true)
        advanceUntilIdle()
        viewModel.show(1)
        advanceUntilIdle()

        viewModel.setArchived(true)
        advanceUntilIdle()
        viewModel.setStarted(true)
        advanceUntilIdle()

        assertThat(viewModel.state.value.version).isEqualTo(1)
        assertThat(viewModel.state.value.currentVersion).isEqualTo(4)
    }

    @Test
    fun `a second version made while the first is on its way takes its place`() = runTest(testDispatcher) {
        val viewModel = following()
        coEvery { repository.view("a1", null) } returns Result.Success(address(5))
        made.emit(ArtifactVersionRef("a1", 5))
        runCurrent()
        assertThat(viewModel.state.value.next).isEqualTo(LibraryNextPage(next(5)))
        viewModel.onFrameMessage(INITIALIZED, from = next(4))
        runCurrent()
        assertThat(viewModel.state.value.version).isEqualTo(3)
        viewModel.onFrameMessage(INITIALIZED, from = next(5))
        runCurrent()
        assertThat(viewModel.state.value.version).isEqualTo(5)
        assertThat(viewModel.state.value.updatedTo).isEqualTo(5)

        // One that comes while the last of the swap is still under way.
        coEvery { repository.get("a1") } coAnswers { awaitCancellation() }
        coEvery { repository.view("a1", null) } returns Result.Success(address(6))
        made.emit(ArtifactVersionRef("a1", 6))
        runCurrent()
        viewModel.onFrameMessage(INITIALIZED, from = next(6))
        runCurrent()
        coEvery { repository.view("a1", null) } returns Result.Success(address(7))
        made.emit(ArtifactVersionRef("a1", 7))
        runCurrent()
        viewModel.onFrameMessage(INITIALIZED, from = next(7))
        runCurrent()
        assertThat(viewModel.state.value.version).isEqualTo(7)
    }

    @Test
    fun `a run doesn't wait for a viewer that is in the background`() = runTest(testDispatcher) {
        val viewModel = viewModel(null)
        viewModel.setVisible(true)
        viewModel.setStarted(true)
        advanceUntilIdle()
        verify { repository.setShown(ArtifactVersionRef("a1", 3), follows = true) }
        clearMocks(repository, answers = false)

        viewModel.setStarted(false)
        verify { repository.setShown(ArtifactVersionRef("a1", 3), follows = false) }
        viewModel.setStarted(true)
        verify { repository.setShown(ArtifactVersionRef("a1", 3), follows = true) }
    }

    @Test
    fun `a version made while the artifact is still loading is caught up on`() = runTest(testDispatcher) {
        val first = CompletableDeferred<Result<LibraryArtifactAddress>>()
        coEvery { repository.view("a1", null) } coAnswers { first.await() } andThen Result.Success(address(4))
        val viewModel = viewModel(null)
        viewModel.setVisible(true)
        runCurrent()
        made.emit(ArtifactVersionRef("a1", 4))
        runCurrent()
        first.complete(Result.Success(address(3)))
        advanceUntilIdle()

        assertThat(viewModel.state.value.version).isEqualTo(4)
    }

    @Test
    fun `coming back finds a version that no stream told of`() = runTest(testDispatcher) {
        val viewModel = viewModel(null)
        viewModel.follower.check()
        viewModel.setVisible(true)
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.view("a1", null) }
        coEvery { repository.get("a1") } returns Result.Success(LibraryArtifactView(address(4).artifact))
        coEvery { repository.view("a1", null) } returns Result.Success(address(4))

        viewModel.follower.check()
        advanceUntilIdle()

        assertThat(viewModel.state.value.version).isEqualTo(4)
        assertThat(viewModel.state.value.updatedTo).isEqualTo(4)
    }

    @Test
    fun `the calls of a next page are answered as its own and outlive the page it replaces`() = runTest(testDispatcher) {
        mayServe = true
        every { liveRepository.calls(any(), any()) } returns flowOf(
            LiveCallEvent.Line(LiveCallLine(user = "u1"), 1),
            LiveCallEvent.Line(LiveCallLine(index = 0, ok = true, result = JsonPrimitive("r")), 1),
        )
        val viewModel = viewModel(null)
        viewModel.setVisible(true)
        viewModel.live.setSeen(true)
        advanceUntilIdle()
        val live = address(4).let { it.copy(version = it.version.copy(live = LIVE)) }
        coEvery { repository.view("a1", null) } returns Result.Success(live)
        made.emit(ArtifactVersionRef("a1", 4))
        runCurrent()
        assertThat(viewModel.state.value.next).isEqualTo(LibraryNextPage(next(4), live = true))
        val replies = mutableListOf<String>()

        viewModel.onFrameMessage(CALL, from = next(4), reply = replies::add)
        viewModel.onFrameMessage(INITIALIZED, from = next(4))
        runCurrent()
        viewModel.onPageEnd(next(3))
        viewModel.onFrameMessage("""{"method":"exhibit/checked","params":{"isAble":true}}""", from = next(4))
        advanceUntilIdle()

        assertThat(replies).containsExactly("""{"id":1,"answer":{"ok":true,"result":"r"}}""")
    }

    private companion object {
        const val SILENT = """{"method":"exhibit/silent","params":null}"""
        const val INITIALIZED = """{"method":"ui/notifications/initialized","params":null}"""
        const val CALL =
            """{"method":"tools/call","params":{"id":1,"of":"page","name":"sales","arguments":{},"isFresh":false}}"""
        val LIVE = LibraryArtifactLive(mapOf("sales" to LibraryLiveCall("crm", "query")))
    }
}
