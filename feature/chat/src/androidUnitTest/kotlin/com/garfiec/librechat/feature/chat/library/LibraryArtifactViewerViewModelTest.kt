package com.garfiec.librechat.feature.chat.library

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.data.repository.LiveArtifactsRepository
import com.garfiec.librechat.core.data.repository.LiveCallEvent
import com.garfiec.librechat.core.model.PermissionBits
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactAddress
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactFile
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactLink
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactLinkState
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactLive
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactVersion
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactView
import com.garfiec.librechat.core.model.exhibits.LibraryHiddenPlace
import com.garfiec.librechat.core.model.exhibits.LibraryHiddenPlaces
import com.garfiec.librechat.core.model.exhibits.LibraryLiveCall
import com.garfiec.librechat.core.model.exhibits.LiveCallLine
import com.garfiec.librechat.core.model.exhibits.LiveSettings
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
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

    private val liveRepository = mockk<LiveArtifactsRepository>(relaxed = true) {
        every { settings } returns LiveSettings(cacheSeconds = 60, minRefreshSeconds = 10)
        coEvery { userId() } returns "u1"
    }
    private var mayServe = false

    private fun viewModel(version: Int?) = LibraryArtifactViewerViewModel(
        repository = repository,
        liveRepository = liveRepository,
        mcpRepository = mockk(relaxed = true),
        support = { mayServe },
        era = LiveEra(),
        artifactId = "a1",
        version = version,
    )

    private fun livePage() = address(3).let {
        it.copy(version = it.version.copy(live = LibraryArtifactLive(mapOf("sales" to LibraryLiveCall("crm", "query")))))
    }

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

    @Test
    fun `the version on screen is the shown one only while the screen is up`() = runTest(testDispatcher) {
        val viewModel = viewModel(null)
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
        val viewModel = viewModel(null)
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
        val viewModel = viewModel(null)
        advanceUntilIdle()

        viewModel.onFrameMessage("""{"method":"ui/open-link","params":{"url":"intent://x#Intent;end"}}""")
        assertThat(viewModel.state.value.pendingLink).isNull()
        viewModel.onFrameMessage("""{"method":"ui/open-link","params":{"url":"https://example.com/a"}}""")
        assertThat(viewModel.state.value.pendingLink).isEqualTo("https://example.com/a")
    }

    @Test
    fun `a page that asks for live data says so with its web address until another version is shown`() = runTest(testDispatcher) {
        every { repository.webUrl("a1", 3) } returns "https://chat.example.com/a/a1?v=3"
        coEvery { repository.view("a1", null) } returns Result.Success(livePage())
        val viewModel = viewModel(null)
        advanceUntilIdle()

        viewModel.onFrameMessage("""{"method":"tools/call","params":null}""")
        advanceUntilIdle()
        assertThat(viewModel.state.value.liveDataWebUrl).isEqualTo("https://chat.example.com/a/a1?v=3")

        viewModel.show(null)
        advanceUntilIdle()
        assertThat(viewModel.state.value.liveDataWebUrl).isNull()
    }

    @Test
    fun `calls the web refuses too do not send the user there`() = runTest(testDispatcher) {
        val plain = viewModel(null)
        advanceUntilIdle()
        plain.onFrameMessage("""{"method":"tools/call","params":null}""")
        advanceUntilIdle()
        assertThat(plain.state.value.liveDataWebUrl).isNull()

        coEvery { repository.view("a1", null) } returns Result.Success(livePage())
        every { repository.liveData } returns flowOf(false)
        val switchedOff = viewModel(null)
        advanceUntilIdle()
        switchedOff.onFrameMessage("""{"method":"tools/call","params":null}""")
        advanceUntilIdle()
        assertThat(switchedOff.state.value.liveDataWebUrl).isNull()
    }

    @Test
    fun `a link the page may not open is reported and not offered`() = runTest(testDispatcher) {
        val viewModel = viewModel(null)
        advanceUntilIdle()

        viewModel.onFrameMessage("""{"method":"exhibit/link-refused","params":{"url":"https://example.com/?d=1"}}""")

        assertThat(viewModel.state.value.pendingLink).isNull()
        assertThat(viewModel.state.value.actionError).isEqualTo(LibraryActionError.LINK_REFUSED)
    }

    @Test
    fun `restoring an older version builds on the newest and then shows it`() = runTest(testDispatcher) {
        coEvery { repository.view("a1", 1) } returns Result.Success(address(1, current = 3, permissions = PermissionBits.EDIT))
        coEvery { repository.restore("a1", 3, 1) } returns Result.Success(mockk(relaxed = true))
        val viewModel = viewModel(1)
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
        val viewModel = viewModel(null)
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
        val viewModel = viewModel(null)
        advanceUntilIdle()
        viewModel.openSharing()
        advanceUntilIdle()

        viewModel.setPublicLink(true)
        advanceUntilIdle()

        assertThat(viewModel.state.value.link).isNull()
        assertThat(viewModel.state.value.actionError).isEqualTo(LibraryActionError.LINK)
    }

    @Test
    fun `a second link does not take the place of the one being asked about`() = runTest(testDispatcher) {
        val viewModel = viewModel(null)
        advanceUntilIdle()

        viewModel.onFrameMessage("""{"method":"ui/open-link","params":{"url":"https://example.com/a"}}""")
        viewModel.onFrameMessage("""{"method":"ui/open-link","params":{"url":"https://example.com/b"}}""")

        assertThat(viewModel.state.value.pendingLink).isEqualTo("https://example.com/a")
    }

    @Test
    fun `a place's ticket is answered with its slot and the address that opens it by itself`() = runTest(testDispatcher) {
        every { repository.webUrl("b1", 2) } returns "https://chat.example.com/a/b1?v=2"
        val slot = Json.parseToJsonElement("""{"isShown":true,"url":"https://art/x","artifactId":"b1","version":2}""").jsonObject
        coEvery { repository.openPlace("t") } returns Result.Success(slot)
        val viewModel = viewModel(null)
        val replies = mutableListOf<String>()

        viewModel.onFrameMessage("""{"method":"exhibit/ticket","params":{"id":4,"ticket":"t"}}""") { replies += it }
        advanceUntilIdle()

        assertThat(Json.parseToJsonElement(replies.single())).isEqualTo(
            buildJsonObject {
                put("id", 4)
                put("slot", slot)
                put("own", "https://chat.example.com/a/b1?v=2")
            },
        )
    }

    @Test
    fun `a refused ticket is answered with the status`() = runTest(testDispatcher) {
        coEvery { repository.openPlace("t") } returns Result.Error(ApiException(429, "Too many"))
        val viewModel = viewModel(null)
        val replies = mutableListOf<String>()

        viewModel.onFrameMessage("""{"method":"exhibit/ticket","params":{"id":4,"ticket":"t"}}""") { replies += it }
        advanceUntilIdle()

        assertThat(replies).containsExactly("""{"id":4,"status":429}""")
    }

    @Test
    fun `a page whose address has ended gets a new one, once for repeated asks`() = runTest(testDispatcher) {
        coEvery { repository.view("a1", 3) } returns Result.Success(address(3))
        val viewModel = viewModel(null)
        advanceUntilIdle()

        repeat(3) { viewModel.onFrameMessage("""{"method":"exhibit/lost","params":null}""") }
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.view("a1", 3) }
    }

    @Test
    fun `the link sheet names what visitors won't see in the version the link shows`() = runTest(testDispatcher) {
        coEvery { repository.link("a1") } returns
            Result.Success(LibraryArtifactLinkState(link = LibraryArtifactLink("L1", version = 2), hasEmbeds = true))
        coEvery { repository.hiddenPlaces("a1", 2) } returns Result.Success(
            LibraryHiddenPlaces(
                listOf(
                    LibraryHiddenPlace("sales", title = "Sales", reason = "no_link"),
                    LibraryHiddenPlace("stock", reason = "not_shared"),
                ),
            ),
        )
        val viewModel = viewModel(null)
        advanceUntilIdle()

        viewModel.openSharing()
        advanceUntilIdle()

        assertThat(viewModel.state.value.link?.hidden).containsExactly(
            LibraryHiddenRow("\u2068Sales\u2069", LibraryHiddenReason.NO_LINK),
            LibraryHiddenRow("\u2068stock\u2069", LibraryHiddenReason.NOT_SHARED),
        ).inOrder()
    }

    @Test
    fun `the link sheet lists a live page's tools only where live data is on`() = runTest(testDispatcher) {
        val live = address(3).let { it.copy(artifact = it.artifact.copy(isLive = true)) }
        val calls = mapOf("a" to LibraryLiveCall("store", "stock"), "b" to LibraryLiveCall("store", "stock"))
        coEvery { repository.view("a1", null) } returns Result.Success(live)
        coEvery { repository.link("a1") } returns Result.Success(LibraryArtifactLinkState())
        coEvery { repository.get("a1") } returns Result.Success(
            LibraryArtifactView(live.artifact, live.version.copy(live = LibraryArtifactLive(calls))),
        )
        val liveData = MutableStateFlow(false)
        every { repository.liveData } returns liveData
        val viewModel = viewModel(null)
        advanceUntilIdle()

        viewModel.openSharing()
        advanceUntilIdle()
        assertThat(viewModel.state.value.link?.reads).isEmpty()

        liveData.value = true
        viewModel.openSharing()
        advanceUntilIdle()
        assertThat(viewModel.state.value.link?.reads).containsExactly("\u2068stock\u2069 (\u2068store\u2069)")
    }

    @Test
    fun `calls are served only after the page's web view passed the check`() = runTest(testDispatcher) {
        mayServe = true
        coEvery { repository.view("a1", null) } returns Result.Success(livePage())
        every { liveRepository.calls(any(), any()) } returns flowOf(
            LiveCallEvent.Line(LiveCallLine(user = "u1"), 1),
            LiveCallEvent.Line(LiveCallLine(index = 0, ok = true, result = JsonPrimitive("r")), 1),
        )
        val viewModel = viewModel(null)
        viewModel.live.setSeen(true)
        advanceUntilIdle()
        val replies = mutableListOf<String>()

        viewModel.onFrameMessage(CALL, replies::add)
        advanceUntilIdle()
        assertThat(replies).isEmpty()

        viewModel.onFrameMessage("""{"method":"exhibit/checked","params":{"isAble":true}}""")
        advanceUntilIdle()
        assertThat(replies).containsExactly("""{"id":1,"answer":{"ok":true,"result":"r"}}""")
        assertThat(viewModel.state.value.liveDataWebUrl).isNull()
    }

    @Test
    fun `a web view that fails the check gets off and no call leaves the app`() = runTest(testDispatcher) {
        mayServe = true
        coEvery { repository.view("a1", null) } returns Result.Success(livePage())
        val viewModel = viewModel(null)
        viewModel.live.setSeen(true)
        advanceUntilIdle()
        val replies = mutableListOf<String>()

        viewModel.onFrameMessage(CALL, replies::add)
        viewModel.onFrameMessage("""{"method":"exhibit/checked","params":{"isAble":false}}""")
        advanceUntilIdle()

        assertThat(replies).containsExactly("""{"id":1,"answer":{"ok":false,"code":"off"}}""")
        assertThat(viewModel.live.ui.value?.line).isEqualTo(LiveLine.UNPROVEN)
        verify(exactly = 0) { liveRepository.calls(any(), any()) }
    }

    @Test
    fun `an older web view is not served and is sent to the web`() = runTest(testDispatcher) {
        coEvery { repository.view("a1", null) } returns Result.Success(livePage())
        val viewModel = viewModel(null)
        advanceUntilIdle()

        viewModel.onFrameMessage("""{"method":"tools/call","params":null}""")
        advanceUntilIdle()

        assertThat(viewModel.live.isServed).isFalse()
        assertThat(viewModel.live.ui.value).isNull()
        assertThat(viewModel.state.value.liveDataWebUrl).isNotNull()
    }

    @Test
    fun `an artifact inside a live page is served by its own version`() = runTest(testDispatcher) {
        mayServe = true
        coEvery { repository.view("a1", null) } returns Result.Success(livePage())
        coEvery { repository.openPlace("t") } returns Result.Success(
            Json.parseToJsonElement(
                """{"isShown":true,"title":"In","artifactId":"b2","version":5,"live":{"calls":{"stock":{"server":"erp","tool":"get"}}}}""",
            ).jsonObject,
        )
        val viewModel = viewModel(null)
        viewModel.live.setSeen(true)
        advanceUntilIdle()

        viewModel.onFrameMessage("""{"method":"exhibit/ticket","params":{"id":1,"ticket":"t"}}""")
        advanceUntilIdle()
        viewModel.onFrameMessage("""{"method":"exhibit/checked","params":{"isAble":true}}""")
        viewModel.onFrameMessage("""{"method":"tools/call","params":{"id":2,"of":"b2:5","name":"stock","arguments":{},"isFresh":false}}""")
        advanceUntilIdle()

        verify { liveRepository.calls(ArtifactVersionRef("b2", 5), any()) }
        assertThat(viewModel.live.ui.value?.readers?.map { it.key }).containsExactly("a1:3", "b2:5").inOrder()
    }

    private companion object {
        const val CALL =
            """{"method":"tools/call","params":{"id":1,"of":"page","name":"sales","arguments":{},"isFresh":false}}"""
    }
}
