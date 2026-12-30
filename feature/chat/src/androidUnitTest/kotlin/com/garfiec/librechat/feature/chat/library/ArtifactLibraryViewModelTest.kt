package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.model.PermissionBits
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactDetail
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactList
import com.garfiec.librechat.core.model.exhibits.UpdateLibraryArtifactRequest
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.feature.chat.library.LibraryMenuItem.ARCHIVE
import com.garfiec.librechat.feature.chat.library.LibraryMenuItem.COPY_LINK
import com.garfiec.librechat.feature.chat.library.LibraryMenuItem.DELETE
import com.garfiec.librechat.feature.chat.library.LibraryMenuItem.EDIT_DETAILS
import com.garfiec.librechat.feature.chat.library.LibraryMenuItem.MAKE_COPY
import com.garfiec.librechat.feature.chat.library.LibraryMenuItem.SHARE
import com.garfiec.librechat.feature.chat.library.LibraryMenuItem.UNARCHIVE
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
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
        every { publicLinks } returns flowOf(false)
    }

    private val role = MutableStateFlow<UserRolePermissions?>(role(create = true, share = true))

    private fun role(create: Boolean, share: Boolean) = UserRolePermissions(
        "USER",
        permissions = mapOf(
            "ARTIFACTS" to mapOf("USE" to true, "CREATE" to create, "SHARE" to share),
            "PEOPLE_PICKER" to mapOf("VIEW_USERS" to true),
        ),
    )

    private fun viewModel(archive: Boolean = false) = ArtifactLibraryViewModel(
        repository = repository,
        roleRepository = mockk { every { userPermissions } returns role },
        permissionsRepository = mockk(relaxed = true),
        liveRepository = mockk(relaxed = true),
        archive = archive,
    )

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
        return viewModel().also {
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
        val viewModel = viewModel()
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
        val viewModel = viewModel()
        runCurrent()
        coEvery { repository.list(any(), any(), any(), any()) } returns Result.Error(ApiException(500, "Down"))

        viewModel.refreshOnReturn()
        runCurrent()

        assertThat(viewModel.ids()).containsExactly("a1")
        assertThat(viewModel.state.value.failed).isFalse()
    }

    @Test
    fun `coming back to a list that could not be read does not call it empty when it still can't`() = runTest(dispatcher) {
        coEvery { repository.list(any(), any(), any(), any()) } returns Result.Error(ApiException(500, "Down"))
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.refreshOnReturn()
        advanceUntilIdle()

        assertThat(viewModel.state.value.failed).isTrue()
    }

    private fun refusal(status: Int, code: String, more: String = "") =
        Result.Error(ApiException(status, "No", body = """{"error":{"code":"$code"$more}}"""))

    private fun row(permissions: Int, managed: Boolean? = null) =
        LibraryArtifact(artifactId = "a1", title = "a1", permissions = permissions, managed = managed)

    private fun TestScope.with(vararg artifacts: LibraryArtifact, archive: Boolean = false): ArtifactLibraryViewModel {
        coEvery { repository.list(any(), any(), any(), any()) } returns Result.Success(LibraryArtifactList(artifacts.toList()))
        return viewModel(archive).also { advanceUntilIdle() }
    }

    private fun ArtifactLibraryViewModel.menu() = state.value.rows.single().menu

    @Test
    fun `a row's menu has what the user's rights and role allow, and follows the role`() = runTest(dispatcher) {
        val owner = PermissionBits.VIEW or PermissionBits.EDIT or PermissionBits.DELETE or PermissionBits.SHARE
        val own = with(row(owner))
        assertThat(own.menu()).containsExactly(COPY_LINK, SHARE, MAKE_COPY, EDIT_DETAILS, ARCHIVE, DELETE).inOrder()
        assertThat(with(row(PermissionBits.VIEW or PermissionBits.EDIT)).menu())
            .containsExactly(COPY_LINK, MAKE_COPY, EDIT_DETAILS).inOrder()
        assertThat(with(row(PermissionBits.VIEW)).menu()).containsExactly(COPY_LINK, MAKE_COPY).inOrder()
        assertThat(with(row(PermissionBits.VIEW, managed = true)).menu()).containsExactly(COPY_LINK, MAKE_COPY, ARCHIVE, DELETE).inOrder()
        assertThat(with(row(owner), archive = true).menu())
            .containsExactly(COPY_LINK, SHARE, MAKE_COPY, EDIT_DETAILS, UNARCHIVE, DELETE).inOrder()

        role.value = role(create = false, share = false)
        runCurrent()
        assertThat(own.menu()).containsExactly(COPY_LINK, EDIT_DETAILS, ARCHIVE, DELETE).inOrder()
    }

    @Test
    fun `the archive asks for the archived ones of everybody and names who made them`() = runTest(dispatcher) {
        val viewModel = with(row(PermissionBits.VIEW).copy(owner = "Bea", archivedAt = "2026-12-01"), archive = true)

        coVerify { repository.list("all", null, true, null) }
        assertThat(viewModel.state.value.rows.single().owner).isEqualTo("Bea")
        assertThat(with(row(PermissionBits.VIEW).copy(owner = "Bea")).state.value.rows.single().owner).isNull()
    }

    @Test
    fun `an archived artifact leaves the list once the server has it, and Undo brings it back`() = runTest(dispatcher) {
        coEvery { repository.setArchived("a2", any()) } coAnswers {
            delay(5)
            held = if (secondArg()) held - "a2" else listOf("a2") + held
            Result.Success(LibraryArtifact(artifactId = "a2"))
        }
        val viewModel = paged()

        viewModel.archive("a2")
        viewModel.archive("a2")
        runCurrent()
        assertThat(viewModel.state.value.rows.single { it.busy }.artifactId).isEqualTo("a2")
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.setArchived("a2", true) }
        assertThat(viewModel.ids()).containsExactly("a1", "a3", "a4", "a5").inOrder()
        val notice = viewModel.state.value.archiveNotice!!
        assertThat(notice).isEqualTo(LibraryArchiveNotice("a2", "a2", archived = true))
        viewModel.loadMore()
        advanceUntilIdle()
        assertThat(viewModel.ids()).containsExactly("a1", "a3", "a4", "a5", "a6", "a7").inOrder()

        viewModel.undoArchive(notice)
        viewModel.endNotice(notice)
        advanceUntilIdle()
        assertThat(viewModel.ids()).containsExactly("a2", "a1", "a3", "a4", "a5", "a6").inOrder()
        assertThat(viewModel.state.value.archiveNotice).isNull()
        viewModel.loadMore()
        advanceUntilIdle()
        assertThat(viewModel.ids()).containsExactly("a2", "a1", "a3", "a4", "a5", "a6", "a7").inOrder()
    }

    @Test
    fun `a read from before the archiving does not bring the artifact back`() = runTest(dispatcher) {
        val viewModel = paged()
        coEvery { repository.setArchived("a1", true) } coAnswers {
            held = held - "a1"
            Result.Success(LibraryArtifact(artifactId = "a1"))
        }
        val before = held
        coEvery { repository.list(any(), any(), any(), null) } coAnswers {
            delay(20)
            Result.Success(LibraryArtifactList(before.map { LibraryArtifact(artifactId = it, title = it) }))
        }
        viewModel.refreshOnReturn()
        runCurrent()
        servePages()

        viewModel.archive("a1")
        advanceUntilIdle()

        assertThat(viewModel.ids()).doesNotContain("a1")
        assertThat(viewModel.ids()).isNotEmpty()
    }

    @Test
    fun `a failed archive leaves the row and says so`() = runTest(dispatcher) {
        val viewModel = with(row(PermissionBits.DELETE))
        coEvery { repository.setArchived("a1", true) } returns Result.Error(ApiException(500, "Down"))

        viewModel.archive("a1")
        advanceUntilIdle()

        assertThat(viewModel.ids()).containsExactly("a1")
        assertThat(viewModel.state.value.rows.single().busy).isFalse()
        assertThat(viewModel.state.value.archiveNotice).isNull()
        assertThat(viewModel.state.value.actionError).isEqualTo(LibraryActionError.ARCHIVE)
    }

    @Test
    fun `an artifact someone else deleted meanwhile leaves the list, and deleting it is not an error`() = runTest(dispatcher) {
        coEvery { repository.setArchived(any(), any()) } returns refusal(404, "not_found")
        coEvery { repository.delete(any()) } returns refusal(404, "not_found")
        val archived = paged()
        held = held - "a1"
        archived.archive("a1")
        advanceUntilIdle()
        assertThat(archived.ids()).doesNotContain("a1")
        assertThat(archived.state.value.actionError).isEqualTo(LibraryActionError.GONE)

        held = held - "a2"
        archived.endError(LibraryActionError.GONE)
        archived.delete("a2")
        advanceUntilIdle()
        assertThat(archived.ids()).doesNotContain("a2")
        assertThat(archived.state.value.actionError).isNull()
    }

    @Test
    fun `a list whose read rows are all gone offers to try again when the rest can't be read`() = runTest(dispatcher) {
        servePages()
        val viewModel = viewModel()
        advanceUntilIdle()
        coEvery { repository.delete(any()) } returns Result.Success(Unit)
        coEvery { repository.list(any(), any(), any(), any()) } returns Result.Error(ApiException(500, "Down"))

        viewModel.delete("a1")
        viewModel.delete("a2")
        advanceUntilIdle()

        assertThat(viewModel.ids()).isEmpty()
        assertThat(viewModel.state.value.failed).isTrue()
    }

    @Test
    fun `details that were changed elsewhere first show in the row, and saving again keeps the row's owner`() = runTest(dispatcher) {
        val viewModel = with(row(PermissionBits.EDIT).copy(revision = 7, owner = "Bea"))
        val theirs = row(PermissionBits.EDIT).copy(title = "Theirs", revision = 8)
        val conflict = ""","current":{"artifact":{"artifactId":"a1","title":"Theirs","revision":8,"permissions":2},"version":null}"""
        coEvery { repository.update("a1", UpdateLibraryArtifactRequest(7, title = "New")) } returns
            refusal(409, "revision_conflict", conflict)
        coEvery { repository.update("a1", UpdateLibraryArtifactRequest(8, title = "New")) } returns
            Result.Success(theirs.copy(title = "New", revision = 9))
        coEvery { repository.list(any(), any(), any(), any()) } returns Result.Error(ApiException(500, "Down"))

        viewModel.editDetails("a1")
        viewModel.details.ui.value!!.title.setTextAndPlaceCursorAtEnd("New")
        viewModel.details.save()
        advanceUntilIdle()
        assertThat(viewModel.state.value.rows.single().title).isEqualTo("Theirs")
        viewModel.details.save()
        advanceUntilIdle()

        assertThat(viewModel.state.value.rows.single().title).isEqualTo("New")
        assertThat(viewModel.state.value.rows.single().menu).contains(EDIT_DETAILS)
        assertThat(viewModel.details.ui.value).isNull()
    }

    @Test
    fun `an artifact found deleted when its details are saved leaves the list, and the text stays`() = runTest(dispatcher) {
        val viewModel = with(row(PermissionBits.EDIT))
        coEvery { repository.update(any(), any()) } returns refusal(404, "not_found")
        serve()

        viewModel.editDetails("a1")
        viewModel.details.ui.value!!.title.setTextAndPlaceCursorAtEnd("New")
        viewModel.details.save()
        advanceUntilIdle()

        assertThat(viewModel.ids()).isEmpty()
        assertThat(viewModel.details.ui.value?.title?.trimmed).isEqualTo("New")
        assertThat(viewModel.details.ui.value?.problem).isEqualTo(LibrarySaveProblem.GONE)
    }

    @Test
    fun `a copy is opened, and a retry after a lost answer asks for the same one`() = runTest(dispatcher) {
        val viewModel = with(row(PermissionBits.VIEW).copy(title = "Guide", currentVersion = 4))
        val opened = mutableListOf<String>()
        backgroundScope.launch { viewModel.opened.collect { opened += it } }
        runCurrent()
        val keys = mutableListOf<String>()
        var answer: Result<LibraryArtifactDetail> = Result.Error(IllegalStateException("Lost"))
        coEvery { repository.copy(ArtifactVersionRef("a1", 4), "Copy of Guide", capture(keys)) } coAnswers { answer }

        viewModel.copy("a1") { "Copy of $it" }
        advanceUntilIdle()
        assertThat(viewModel.state.value.actionError).isEqualTo(LibraryActionError.COPY)
        answer = Result.Success(LibraryArtifactDetail(LibraryArtifact(artifactId = "c1")))
        repeat(2) {
            viewModel.copy("a1") { "Copy of $it" }
            advanceUntilIdle()
        }
        runCurrent()

        assertThat(opened).containsExactly("c1", "c1")
        assertThat(keys[1]).isEqualTo(keys[0])
        assertThat(keys[2]).isNotEqualTo(keys[1])
    }

    @Test
    fun `a title too long for the server is left to it`() = runTest(dispatcher) {
        val viewModel = with(row(PermissionBits.VIEW).copy(title = "x".repeat(195)))
        coEvery { repository.copy(any(), any(), any()) } returns Result.Error(ApiException(500, "Down"))

        viewModel.copy("a1") { "Copy of $it" }
        advanceUntilIdle()

        coVerify { repository.copy(any(), null, any()) }
    }

    @Test
    fun `a refused copy says why`() = runTest(dispatcher) {
        suspend fun said(result: Result.Error): LibraryActionError? {
            val viewModel = with(row(PermissionBits.VIEW))
            coEvery { repository.copy(any(), any(), any()) } returns result
            viewModel.copy("a1") { it }
            advanceUntilIdle()
            return viewModel.state.value.actionError
        }

        assertThat(said(refusal(403, "artifact_limit"))).isEqualTo(LibraryActionError.COPY_LIMIT)
        val denied = ApiException(403, "No", body = """{"message":"Forbidden"}""")
        assertThat(said(Result.Error(denied))).isEqualTo(LibraryActionError.COPY_DENIED)
        val filtered = ApiException(400, "No", body = """{"error":"content_filter_block","message":"No"}""")
        assertThat(said(Result.Error(filtered))).isEqualTo(LibraryActionError.COPY_BLOCKED)
        assertThat(said(refusal(404, "not_found"))).isEqualTo(LibraryActionError.GONE)
    }
}
