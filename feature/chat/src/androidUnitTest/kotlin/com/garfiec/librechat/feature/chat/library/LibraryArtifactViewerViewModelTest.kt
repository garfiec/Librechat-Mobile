package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.SavedStateHandle
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.data.repository.LiveArtifactsRepository
import com.garfiec.librechat.core.data.repository.LiveCallEvent
import com.garfiec.librechat.core.data.repository.PermissionsRepository
import com.garfiec.librechat.core.model.PermissionBits
import com.garfiec.librechat.core.model.Principal
import com.garfiec.librechat.core.model.ResourcePermissions
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactAddress
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactDetail
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactFile
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactLink
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactLinkState
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactLive
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactVersion
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactView
import com.garfiec.librechat.core.model.exhibits.LibraryLiveCall
import com.garfiec.librechat.core.model.exhibits.LiveCallLine
import com.garfiec.librechat.core.model.exhibits.LiveSettings
import com.garfiec.librechat.core.model.exhibits.UpdateLibraryArtifactRequest
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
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
    private val made = MutableSharedFlow<ArtifactVersionRef>()
    private val repository = mockk<ArtifactsRepository>(relaxed = true) { every { published } returns made }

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
    private val role = MutableStateFlow<UserRolePermissions?>(null)

    private val permissionsRepository = mockk<PermissionsRepository>(relaxed = true)

    private fun viewModel(version: Int?) = LibraryArtifactViewerViewModel(
        repository = repository,
        liveRepository = liveRepository,
        mcpRepository = mockk(relaxed = true),
        permissionsRepository = permissionsRepository,
        roleRepository = mockk { every { userPermissions } returns role },
        support = { mayServe },
        era = LiveEra(),
        savedState = SavedStateHandle(),
        artifactId = "a1",
        version = version,
        clock = testDispatcher.scheduler.timeSource,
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
        viewModel.setStarted(true)
        viewModel.setVisible(false)

        verify { repository.setShown(ArtifactVersionRef("a1", 3), follows = true) }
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
    fun `what a page reports as wrong shows until it reports better or another version shows`() = runTest(testDispatcher) {
        val viewModel = viewModel(null)
        advanceUntilIdle()

        viewModel.onFrameMessage(
            pageReport(
                "errors",
                errors = """{"message":"rates is undefined","path":"App.tsx","line":18},{"message":"\u0007","path":"App.tsx"}""",
                files = """{"url":"data.json","reason":"404"},{"url":"img/ferry.png","reason":"404"}""",
                addresses = """{"directive":"img-src","url":"https://example.com/a.png"},{"directive":"eval","url":""}""",
            ),
        )
        val shown = listOf(
            LibraryProblem(LibraryProblemKind.ERROR, "rates is undefined", "App.tsx:18"),
            LibraryProblem(LibraryProblemKind.ERROR, "", "App.tsx"),
            LibraryProblem(LibraryProblemKind.FILE, "data.json", "404"),
            LibraryProblem(LibraryProblemKind.FILE, "img/ferry.png", "not_in_artifact"),
            LibraryProblem(LibraryProblemKind.ADDRESS, "https://example.com/a.png", "img-src"),
            LibraryProblem(LibraryProblemKind.ADDRESS, "eval", "eval"),
        )
        assertThat(viewModel.state.value.problems).isEqualTo(LibraryProblems(shown))
        viewModel.onFrameMessage(pageReport("ok"))
        assertThat(viewModel.state.value.problems).isNull()

        viewModel.onFrameMessage(pageReport("blank"))
        assertThat(viewModel.state.value.problems).isEqualTo(LibraryProblems())
        viewModel.show(null)
        advanceUntilIdle()
        assertThat(viewModel.state.value.problems).isNull()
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
    fun `a version made in the editor replaces the newest on screen, not an older one`() = runTest(testDispatcher) {
        coEvery { repository.view("a1", 1) } returns Result.Success(address(1, current = 3))
        val newest = viewModel(null)
        val older = viewModel(1)
        advanceUntilIdle()
        coEvery { repository.view("a1", null) } returns Result.Success(address(4))

        made.emit(ArtifactVersionRef("other", 9))
        advanceUntilIdle()
        assertThat(newest.state.value.version).isEqualTo(3)
        made.emit(ArtifactVersionRef("a1", 4))
        advanceUntilIdle()

        assertThat(newest.state.value.version).isEqualTo(4)
        assertThat(older.state.value.version).isEqualTo(1)

        // One found late, or already on screen, doesn't load the page again.
        val round = newest.state.value.round
        made.emit(ArtifactVersionRef("a1", 3))
        made.emit(ArtifactVersionRef("a1", 4))
        advanceUntilIdle()
        assertThat(newest.state.value.round).isEqualTo(round)
    }

    @Test
    fun `changed details show without loading the page again, also those of someone else who was first`() = runTest(testDispatcher) {
        val mine = address(3, permissions = PermissionBits.EDIT)
        coEvery { repository.view("a1", null) } returns Result.Success(mine)
        coEvery { repository.update("a1", UpdateLibraryArtifactRequest(7, title = "New")) } returns Result.Error(detailsConflict())
        coEvery { repository.update("a1", UpdateLibraryArtifactRequest(8, title = "New")) } returns
            Result.Success(mine.artifact.copy(title = "New", revision = 9))
        val viewModel = viewModel(null)
        advanceUntilIdle()

        viewModel.editDetails()
        viewModel.details.ui.value!!.title.setTextAndPlaceCursorAtEnd("New")
        viewModel.details.save()
        advanceUntilIdle()
        assertThat(viewModel.state.value.title).isEqualTo("Theirs")
        viewModel.details.save()
        advanceUntilIdle()

        assertThat(viewModel.state.value.title).isEqualTo("New")
        coVerify(exactly = 1) { repository.view(any(), any()) }
    }

    @Test
    fun `archiving keeps the page, marks the artifact, and Undo takes it back`() = runTest(testDispatcher) {
        coEvery { repository.view("a1", null) } returns Result.Success(address(3, permissions = PermissionBits.DELETE))
        coEvery { repository.setArchived("a1", any()) } answers {
            val artifact = address(3, permissions = PermissionBits.DELETE).artifact
            Result.Success(artifact.copy(archivedAt = "2026-12-29".takeIf { secondArg() }))
        }
        val viewModel = viewModel(null)
        advanceUntilIdle()
        val round = viewModel.state.value.round

        viewModel.setArchived(true)
        advanceUntilIdle()
        assertThat(viewModel.state.value.archived).isTrue()
        assertThat(viewModel.state.value.menu).containsAtLeast(LibraryMenuItem.UNARCHIVE, LibraryMenuItem.DELETE)
        val notice = viewModel.state.value.archiveNotice!!
        assertThat(notice).isEqualTo(LibraryArchiveNotice("a1", "Plan", archived = true))
        viewModel.setArchived(false, announced = false)
        viewModel.endNotice(notice)
        advanceUntilIdle()

        assertThat(viewModel.state.value.archived).isFalse()
        assertThat(viewModel.state.value.archiveNotice).isNull()
        assertThat(viewModel.state.value.round).isEqualTo(round)
        coVerify(exactly = 0) { repository.get(any()) }
    }

    @Test
    fun `Undo is carried out while another action is under way, which stays the only other one`() = runTest(testDispatcher) {
        val copied = CompletableDeferred<Result<LibraryArtifactDetail>>()
        coEvery { repository.copy(any(), any(), any()) } coAnswers { copied.await() }
        coEvery { repository.setArchived("a1", any()) } returns Result.Success(address(3).artifact)
        val viewModel = viewModel(null)
        advanceUntilIdle()
        viewModel.copy { it }
        advanceUntilIdle()

        viewModel.setArchived(false, announced = false)
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.setArchived("a1", false) }
        assertThat(viewModel.state.value.busy).isTrue()
        viewModel.setArchived(true)
        copied.complete(Result.Success(LibraryArtifactDetail(address(3).artifact)))
        advanceUntilIdle()
        coVerify(exactly = 0) { repository.setArchived("a1", true) }
        assertThat(viewModel.state.value.busy).isFalse()
    }

    @Test
    fun `who manages the server's artifacts may archive and delete without a grant`() = runTest(testDispatcher) {
        val read = LibraryArtifactView(address(3).artifact.copy(managed = true))
        coEvery { repository.get("a1") } returns Result.Success(read)
        val manager = viewModel(null)
        advanceUntilIdle()
        assertThat(manager.state.value.menu).containsExactly(
            LibraryMenuItem.COPY_LINK, LibraryMenuItem.VIEW_CODE, LibraryMenuItem.ARCHIVE, LibraryMenuItem.DELETE,
        ).inOrder()

        coEvery { repository.get("a1") } returns Result.Success(read.copy(artifact = address(3).artifact))
        val reader = viewModel(null)
        advanceUntilIdle()
        assertThat(reader.state.value.menu).containsExactly(LibraryMenuItem.COPY_LINK, LibraryMenuItem.VIEW_CODE)
    }

    @Test
    fun `a copy is made of the version on screen, and the link names it only while it is an older one`() = runTest(testDispatcher) {
        role.value = UserRolePermissions("USER", permissions = mapOf("ARTIFACTS" to mapOf("CREATE" to true)))
        every { repository.webUrl("a1", null) } returns "newest"
        every { repository.webUrl("a1", 1) } returns "first"
        coEvery { repository.view("a1", 1) } returns Result.Success(address(1, current = 3))
        coEvery { repository.copy(ArtifactVersionRef("a1", 1), "Copy of Plan", any()) } returns
            Result.Success(LibraryArtifactDetail(LibraryArtifact(artifactId = "c1")))
        val viewModel = viewModel(1)
        val opened = mutableListOf<String>()
        backgroundScope.launch { viewModel.opened.collect { opened += it } }
        advanceUntilIdle()
        assertThat(viewModel.state.value.menu).contains(LibraryMenuItem.MAKE_COPY)
        assertThat(viewModel.link).isEqualTo("first")

        viewModel.copy { "Copy of $it" }
        advanceUntilIdle()
        runCurrent()
        assertThat(opened).containsExactly("c1")

        viewModel.show(null)
        advanceUntilIdle()
        assertThat(viewModel.link).isEqualTo("newest")
    }

    @Test
    fun `deleting what someone else deleted first leaves the screen`() = runTest(testDispatcher) {
        coEvery { repository.delete("a1") } returns
            Result.Error(ApiException(404, "Not found", body = """{"error":{"code":"not_found"}}"""))
        val viewModel = viewModel(null)
        advanceUntilIdle()

        viewModel.delete()
        advanceUntilIdle()

        assertThat(viewModel.state.value.deleted).isTrue()
        assertThat(viewModel.state.value.actionError).isNull()
    }

    private fun detailsConflict() = ApiException(
        409,
        "Conflict",
        body = """{"error":{"code":"revision_conflict","current":{"artifact":{"_id":"r1","artifactId":"a1","title":"Theirs",""" +
            """"kind":"html","currentVersion":3,"revision":8,"permissions":2},"version":null}}}""",
    )

    @Test
    fun `Share needs the SHARE right, and a public link or a role that may share`() = runTest(testDispatcher) {
        fun role(share: Boolean, sharePublic: Boolean) = UserRolePermissions(
            "USER",
            permissions = mapOf(
                "ARTIFACTS" to mapOf("SHARE" to share, "SHARE_PUBLIC" to sharePublic),
                "PEOPLE_PICKER" to mapOf("VIEW_USERS" to true),
            ),
        )
        suspend fun offered(
            permissions: Int = PermissionBits.SHARE,
            links: Boolean = false,
            share: Boolean = false,
            sharePublic: Boolean = false,
            link: LibraryArtifactLink? = null,
        ): Boolean {
            coEvery { repository.link("a1") } returns Result.Success(LibraryArtifactLinkState(link))
            coEvery { repository.view("a1", null) } returns Result.Success(address(3, permissions = permissions))
            every { repository.publicLinks } returns flowOf(links)
            role.value = role(share, sharePublic)
            return viewModel(null).also { advanceUntilIdle() }.state.value.canShare
        }

        assertThat(offered(PermissionBits.VIEW, links = true, share = true)).isFalse()
        assertThat(offered(share = true)).isTrue()
        assertThat(offered(links = true, sharePublic = true)).isTrue()
        assertThat(offered()).isFalse()
        val link = LibraryArtifactLink("L1", revision = 1)
        assertThat(offered(links = true)).isFalse()
        assertThat(offered(links = true, link = link)).isTrue()
        assertThat(offered(links = false, link = link)).isFalse()
    }

    @Test
    fun `giving up one's own role reads the artifact again, and leaves when it can't be read`() = runTest(testDispatcher) {
        val me = Principal("user", id = "u1", accessRoleId = "artifact_editor")
        coEvery { permissionsRepository.getResourcePermissions(any(), any()) } returns
            Result.Success(ResourcePermissions(principals = listOf(me)))
        coEvery { permissionsRepository.updateResourcePermissions(any(), any(), any()) } returns Result.Success(ResourcePermissions())
        val mine = address(3, permissions = PermissionBits.EDIT or PermissionBits.SHARE)
        coEvery { repository.view("a1", null) } returns Result.Success(mine.copy(artifact = mine.artifact.copy(resourceId = "r1")))
        suspend fun revokeMine(): LibraryArtifactViewerUiState {
            val viewModel = viewModel(null)
            advanceUntilIdle()
            viewModel.openSharing()
            advanceUntilIdle()
            viewModel.sharing.revoke(me)
            advanceUntilIdle()
            return viewModel.state.value
        }

        coEvery { repository.view("a1", 3) } returns Result.Success(address(3))
        val reader = revokeMine()
        assertThat(reader.canEdit).isFalse()
        assertThat(reader.canShare).isFalse()
        assertThat(reader.deleted).isFalse()

        coEvery { repository.view("a1", 3) } returns Result.Error(ApiException(500, "Down"))
        assertThat(revokeMine().deleted).isFalse()
        coEvery { repository.view("a1", 3) } returns Result.Error(ApiException(404, "Not found"))
        assertThat(revokeMine().deleted).isTrue()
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
    fun `an answered link question is not followed by another within a second`() = runTest(testDispatcher) {
        val viewModel = viewModel(null)
        advanceUntilIdle()
        val ask = """{"method":"ui/open-link","params":{"url":"https://example.com/a"}}"""
        viewModel.onFrameMessage(ask)
        viewModel.dismissLink()

        advanceTimeBy(999)
        viewModel.onFrameMessage(ask)
        assertThat(viewModel.state.value.pendingLink).isNull()

        advanceTimeBy(1)
        viewModel.onFrameMessage(ask)
        assertThat(viewModel.state.value.pendingLink).isEqualTo("https://example.com/a")
    }

    @Test
    fun `a page that says nothing is loaded from a new address once, then can be retried`() = runTest(testDispatcher) {
        coEvery { repository.view("a1", 3) } returns Result.Success(address(3))
        val silent = """{"method":"exhibit/silent","params":null}"""
        val viewModel = viewModel(null)
        advanceUntilIdle()
        val round = viewModel.state.value.round

        viewModel.onFrameMessage(silent)
        advanceUntilIdle()
        assertThat(viewModel.state.value.frameFailed).isFalse()
        assertThat(viewModel.state.value.round).isEqualTo(round + 1)
        viewModel.onFrameMessage(silent)
        advanceUntilIdle()
        assertThat(viewModel.state.value.frameFailed).isTrue()
        coVerify(exactly = 1) { repository.view("a1", 3) }

        viewModel.retry()
        advanceUntilIdle()
        viewModel.onFrameMessage("""{"method":"ui/notifications/initialized","params":null}""")
        viewModel.onFrameMessage(silent)
        advanceUntilIdle()
        assertThat(viewModel.state.value.frameFailed).isFalse()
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

        viewModel.onFrameMessage(CALL, reply = replies::add)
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

        viewModel.onFrameMessage(CALL, reply = replies::add)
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
