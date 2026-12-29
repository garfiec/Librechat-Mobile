package com.garfiec.librechat.feature.chat.library

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.acl.AclController
import com.garfiec.librechat.core.data.acl.AclPolicy
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.data.repository.PermissionsRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.model.AccessRole
import com.garfiec.librechat.core.model.Principal
import com.garfiec.librechat.core.model.ResourcePermissions
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactLink
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactLinkState
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactLive
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactVersion
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactView
import com.garfiec.librechat.core.model.exhibits.LibraryHiddenPlace
import com.garfiec.librechat.core.model.exhibits.LibraryHiddenPlaces
import com.garfiec.librechat.core.model.exhibits.LibraryLinkEnd
import com.garfiec.librechat.core.model.exhibits.LibraryLiveCall
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryArtifactSharingTest {
    private val repository = mockk<ArtifactsRepository>(relaxed = true)
    private val permissions = mockk<PermissionsRepository>()
    private val role = MutableStateFlow<UserRolePermissions?>(role())
    private val roleRepository = mockk<RoleRepository> { every { userPermissions } returns role }
    private val artifact = LibraryArtifact(resourceId = "r1", artifactId = "a1", title = "Plan", currentVersion = 5)
    private val link = LibraryArtifactLink("L1", revision = 2, version = 4, expiresAt = "2027-01-27T10:00:00.000Z")

    private fun role(sharePublic: Boolean = true) = UserRolePermissions(
        "USER",
        permissions = mapOf(
            "ARTIFACTS" to mapOf("USE" to true, "SHARE" to true, "SHARE_PUBLIC" to sharePublic),
            "PEOPLE_PICKER" to mapOf("VIEW_USERS" to true),
        ),
    )

    @Before
    fun setUp() {
        every { repository.publicLinks } returns flowOf(true)
        every { repository.liveData } returns flowOf(true)
        every { repository.publicLinkUrl(any()) } answers { "https://chat.example.com/share/artifact/${firstArg<String>()}" }
        serve(null)
        coEvery { permissions.getResourceRoles("artifact") } returns
            Result.Success(listOf(AccessRole("artifact_viewer"), AccessRole("artifact_owner")))
        coEvery { permissions.getResourcePermissions("artifact", "r1") } returns Result.Success(
            ResourcePermissions(
                principals = listOf(
                    Principal("user", id = "me", name = "Garfie", accessRoleId = "artifact_owner"),
                    Principal("user", id = "u2", name = "Priya", accessRoleId = "artifact_editor"),
                ),
            ),
        )
    }

    private var ownChanges = 0
    private var clock = Instant.parse("2026-12-28T10:00:00Z")

    private fun serve(link: LibraryArtifactLink?, hasEmbeds: Boolean = false) {
        coEvery { repository.link("a1") } returns Result.Success(LibraryArtifactLinkState(link, hasEmbeds))
    }

    private fun refuse(error: String) = Result.Error(ApiException(400, "Refused", body = """{"error":$error}"""))

    private fun TestScope.sharing(shown: Int = 4): LibraryArtifactSharing {
        val scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        return LibraryArtifactSharing(
            repository = repository,
            roleRepository = roleRepository,
            access = AclController(AclPolicy.Artifact, permissions, roleRepository, scope),
            scope = scope,
            selfId = { "me" },
            onOwnAccessChange = { ownChanges++ },
            now = { clock },
        ).also { it.open(artifact, shown) }
    }

    private val LibraryArtifactSharing.linkUi get() = ui.value!!.link!!

    @Test
    fun `the first page names who has access`() = runTest {
        val ui = sharing().ui.value!!

        assertThat(ui.page).isEqualTo(LibrarySharingPage.ROOT)
        assertThat(ui.peopleSummary).isEqualTo(
            LibraryPeopleSummary(everyone = false, includesSelf = true, names = listOf("\u2068Priya\u2069")),
        )
        assertThat(ui.link?.phase).isEqualTo(LibraryLinkPhase.OFF)
    }

    @Test
    fun `the first page knows the role everyone has`() = runTest {
        coEvery { permissions.getResourcePermissions("artifact", "r1") } returns
            Result.Success(ResourcePermissions(public = true, publicAccessRoleId = "artifact_editor"))

        assertThat(sharing().ui.value!!.peopleSummary?.everyoneRoleId).isEqualTo("artifact_editor")
    }

    @Test
    fun `a change of the user's own access closes the sheet, someone else's doesn't`() = runTest {
        val priya = Principal("user", id = "u2", name = "Priya", accessRoleId = "artifact_owner")
        val me = Principal("user", id = "me", name = "Garfie", accessRoleId = "artifact_owner")
        coEvery { permissions.getResourcePermissions("artifact", "r1") } returns
            Result.Success(ResourcePermissions(principals = listOf(me, priya)))
        coEvery { permissions.updateResourcePermissions("artifact", "r1", any()) } returns Result.Success(ResourcePermissions())
        val sharing = sharing()

        sharing.setRole(priya, "artifact_viewer")
        assertThat(sharing.ui.value).isNotNull()
        assertThat(ownChanges).isEqualTo(0)
        sharing.setRole(me, "artifact_viewer")
        assertThat(sharing.ui.value).isNull()
        assertThat(ownChanges).isEqualTo(1)

        sharing.open(artifact, 4)
        sharing.revoke(me)
        assertThat(sharing.ui.value).isNull()
        assertThat(ownChanges).isEqualTo(2)
    }

    @Test
    fun `the user's own change counts also when the sheet was closed before it landed`() = runTest {
        val me = Principal("user", id = "me", name = "Garfie", accessRoleId = "artifact_editor")
        coEvery { permissions.getResourcePermissions("artifact", "r1") } returns
            Result.Success(ResourcePermissions(principals = listOf(me)))
        val saved = CompletableDeferred<Result<ResourcePermissions>>()
        coEvery { permissions.updateResourcePermissions("artifact", "r1", any()) } coAnswers { saved.await() }
        val sharing = sharing()

        sharing.revoke(me)
        sharing.close()
        assertThat(ownChanges).isEqualTo(0)
        saved.complete(Result.Success(ResourcePermissions()))

        assertThat(ownChanges).isEqualTo(1)
    }

    @Test
    fun `a server without public links offers people only`() = runTest {
        every { repository.publicLinks } returns flowOf(false)

        val ui = sharing().ui.value!!

        assertThat(ui.link).isNull()
        assertThat(ui.people).isNotNull()
        coVerify(exactly = 0) { repository.link(any()) }
    }

    @Test
    fun `a new link shows the version on screen and takes the server's end`() = runTest {
        coEvery { repository.saveLink("a1", null, 4, null, false) } returns Result.Success(link)
        val sharing = sharing(shown = 4)

        sharing.createLink()

        assertThat(sharing.linkUi.phase).isEqualTo(LibraryLinkPhase.ON)
        assertThat(sharing.linkUi.url).isEqualTo("https://chat.example.com/share/artifact/L1")
        assertThat(sharing.linkUi.version).isEqualTo(4)
    }

    @Test
    fun `the choices for a new link are sent with it`() = runTest {
        coEvery { repository.saveLink("a1", null, null, LibraryLinkEnd(null), false) } returns
            Result.Success(link.copy(version = null, expiresAt = null))
        val sharing = sharing()

        sharing.setDraftVersion(null)
        sharing.setDraftEnd(LibraryLinkEnd(null))
        sharing.createLink()

        assertThat(sharing.linkUi.version).isNull()
        assertThat(sharing.linkUi.endsAt).isNull()
    }

    @Test
    fun `a change keeps what it is not about, and replacing asks for a new address`() = runTest {
        serve(link)
        coEvery { repository.saveLink(any(), any(), any(), any(), any()) } returns Result.Success(link.copy(revision = 3))
        val sharing = sharing(shown = 5)

        sharing.changeVersion(4)
        coVerify(exactly = 0) { repository.saveLink(any(), any(), any(), any(), any()) }
        sharing.changeVersion(5)
        coVerify { repository.saveLink("a1", link, 5, null, false) }

        val changed = link.copy(revision = 3)
        sharing.changeEnd(LibraryLinkEnd(90))
        coVerify { repository.saveLink("a1", changed, 4, LibraryLinkEnd(90), false) }
        sharing.replaceAddress()
        coVerify { repository.saveLink("a1", changed, 4, null, true) }
    }

    @Test
    fun `an end past the server's limit says so and leaves only what it allows`() = runTest {
        coEvery { repository.saveLink("a1", null, 4, LibraryLinkEnd(365), false) } returns
            refuse("""{"code":"invalid_end","maxDays":60}""")
        val sharing = sharing()

        sharing.setDraftEnd(LibraryLinkEnd(365))
        sharing.createLink()

        val ui = sharing.linkUi
        assertThat(ui.error).isEqualTo(LibraryLinkError.TOO_LONG)
        assertThat(ui.maxDays).isEqualTo(60)
        assertThat(ui.draftEnd).isNull()
        assertThat(ui.busy).isFalse()
        assertThat(ui.ends).containsExactly(null, LibraryLinkEnd(7), LibraryLinkEnd(30), LibraryLinkEnd(60)).inOrder()
    }

    @Test
    fun `the default end is known to be shorter once the server names a shorter limit`() = runTest {
        val sharing = sharing()
        assertThat(sharing.linkUi.defaultLimit).isNull()
        mapOf(60 to null, 30 to null, 7 to 7).forEach { (maxDays, limit) ->
            coEvery { repository.saveLink(any(), any(), any(), any(), any()) } returns
                refuse("""{"code":"invalid_end","maxDays":$maxDays}""")
            sharing.setDraftEnd(LibraryLinkEnd(365))
            sharing.createLink()
            assertThat(sharing.linkUi.defaultLimit).isEqualTo(limit)
        }
    }

    @Test
    fun `visitors get the files, or the page built from them`() = runTest {
        val sharing = sharing()
        assertThat(sharing.linkUi.isBuilt).isFalse()

        sharing.open(artifact.copy(kind = "react"), 4)
        assertThat(sharing.linkUi.isBuilt).isTrue()
    }

    @Test
    fun `a link past its end offers no address and is created again with an end of its own`() = runTest {
        val ended = link.copy(expiresAt = "2026-12-01T10:00:00.000Z")
        serve(ended)
        coEvery { repository.saveLink("a1", ended, 4, LibraryLinkEnd(30), false) } returns Result.Success(link)
        val sharing = sharing()
        assertThat(sharing.linkUi.phase).isEqualTo(LibraryLinkPhase.ENDED)
        assertThat(sharing.linkUi.url).isNull()
        assertThat(sharing.linkUi.keepsAddress).isTrue()

        sharing.createLink()

        assertThat(sharing.linkUi.phase).isEqualTo(LibraryLinkPhase.ON)
        assertThat(sharing.linkUi.keepsAddress).isFalse()
    }

    /** The sheet is open on [link] when its end passes, and the server has let go of it. */
    private fun TestScope.sharingPastTheEnd(): LibraryArtifactSharing {
        serve(link)
        return sharing().also {
            clock = Instant.parse("2027-01-28T10:00:00Z")
            serve(null)
        }
    }

    @Test
    fun `a link that ends while the sheet is open is made anew at the first tap`() = runTest {
        val sharing = sharingPastTheEnd()
        val fresh = link.copy(linkId = "L2", expiresAt = "2027-02-27T10:00:00.000Z")
        coEvery { repository.saveLink(any(), any(), any(), any(), any()) } returns refuse("""{"code":"link_conflict"}""")
        coEvery { repository.saveLink("a1", null, null, LibraryLinkEnd(30), false) } returns Result.Success(fresh)

        sharing.setDraftVersion(null)
        assertThat(sharing.linkUi.phase).isEqualTo(LibraryLinkPhase.ENDED)
        assertThat(sharing.linkUi.keepsAddress).isFalse()
        sharing.createLink()

        assertThat(sharing.linkUi.phase).isEqualTo(LibraryLinkPhase.ON)
        assertThat(sharing.linkUi.error).isNull()
        assertThat(sharing.linkUi.url).endsWith("L2")
    }

    @Test
    fun `an ended link whose end was not chosen takes the longest the server allows`() = runTest {
        val ended = link.copy(expiresAt = "2026-12-01T10:00:00.000Z")
        serve(ended)
        coEvery { repository.saveLink("a1", ended, 4, any(), false) } returns refuse("""{"code":"invalid_end","maxDays":20}""")
        coEvery { repository.saveLink("a1", ended, 4, LibraryLinkEnd(20), false) } returns Result.Success(link)
        val sharing = sharing()

        sharing.createLink()
        assertThat(sharing.linkUi.phase).isEqualTo(LibraryLinkPhase.ON)

        sharing.open(artifact, 4)
        sharing.setDraftEnd(LibraryLinkEnd(90))
        sharing.createLink()
        assertThat(sharing.linkUi.error).isEqualTo(LibraryLinkError.TOO_LONG)
    }

    @Test
    fun `an ended link that someone else has made anew is shown, not replaced`() = runTest {
        val sharing = sharingPastTheEnd()
        serve(link.copy(linkId = "L2", expiresAt = null))

        sharing.createLink()

        assertThat(sharing.linkUi.error).isEqualTo(LibraryLinkError.CONFLICT)
        assertThat(sharing.linkUi.url).endsWith("L2")
        coVerify(exactly = 0) { repository.saveLink(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a change to a link that has ended meanwhile says so`() = runTest {
        val sharing = sharingPastTheEnd()
        coEvery { repository.saveLink(any(), any(), any(), any(), any()) } returns refuse("""{"code":"link_conflict"}""")

        sharing.changeEnd(LibraryLinkEnd(90))

        assertThat(sharing.linkUi.error).isEqualTo(LibraryLinkError.ENDED)
        assertThat(sharing.linkUi.phase).isEqualTo(LibraryLinkPhase.OFF)
    }

    @Test
    fun `without SHARE_PUBLIC a link can be copied and turned off, never made or changed`() = runTest {
        role.value = role(sharePublic = false)
        serve(link)
        coEvery { repository.withdrawLink("a1") } returns Result.Success(Unit)
        val sharing = sharing()
        assertThat(sharing.linkUi.canPublish).isFalse()
        assertThat(sharing.linkUi.url).isNotNull()

        sharing.changeEnd(LibraryLinkEnd(7))
        sharing.replaceAddress()
        coVerify(exactly = 0) { repository.saveLink(any(), any(), any(), any(), any()) }

        sharing.turnOffLink()
        assertThat(sharing.linkUi.phase).isEqualTo(LibraryLinkPhase.OFF)
        sharing.createLink()
        coVerify(exactly = 0) { repository.saveLink(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `each refusal has its own reason`() = runTest {
        val sharing = sharing()
        val reasons = mapOf(
            "too_many_links" to LibraryLinkError.TOO_MANY,
            "links_disabled" to LibraryLinkError.SWITCHED_OFF,
            "forbidden" to LibraryLinkError.FORBIDDEN,
            "invalid_request" to LibraryLinkError.FAILED,
        )
        reasons.forEach { (code, error) ->
            coEvery { repository.saveLink(any(), any(), any(), any(), any()) } returns refuse("""{"code":"$code"}""")
            sharing.createLink()
            assertThat(sharing.linkUi.error).isEqualTo(error)
        }
    }

    @Test
    fun `a link someone else changed is shown as it is now`() = runTest {
        serve(link)
        val sharing = sharing()
        val theirs = link.copy(linkId = "L2", version = null)
        serve(theirs)
        coEvery { repository.saveLink(any(), any(), any(), any(), any()) } returns refuse("""{"code":"link_conflict"}""")

        sharing.changeEnd(LibraryLinkEnd(7))

        assertThat(sharing.linkUi.error).isEqualTo(LibraryLinkError.CONFLICT)
        assertThat(sharing.linkUi.url).endsWith("L2")
        assertThat(sharing.linkUi.busy).isFalse()
    }

    @Test
    fun `what lands after the sheet closed does not open it again`() = runTest {
        val read = CompletableDeferred<Result<LibraryArtifactLinkState>>()
        coEvery { repository.link("a1") } coAnswers { read.await() }
        val reading = sharing()
        reading.close()
        read.complete(Result.Success(LibraryArtifactLinkState(link)))
        assertThat(reading.ui.value).isNull()

        serve(link)
        val saved = CompletableDeferred<Result<LibraryArtifactLink>>()
        coEvery { repository.saveLink(any(), any(), any(), any(), any()) } coAnswers { saved.await() }
        val saving = sharing()
        saving.changeEnd(LibraryLinkEnd(7))
        saving.close()
        saved.complete(refuse("""{"code":"link_conflict"}"""))
        assertThat(saving.ui.value).isNull()
    }

    @Test
    fun `what visitors won't see follows the version the link shows, then the one chosen`() = runTest {
        serve(link, hasEmbeds = true)
        coEvery { repository.withdrawLink("a1") } returns Result.Success(Unit)
        coEvery { repository.hiddenPlaces("a1", 4) } returns Result.Success(
            LibraryHiddenPlaces(
                listOf(
                    LibraryHiddenPlace("sales", title = "Sales", reason = "no_link"),
                    LibraryHiddenPlace("stock", reason = "not_shared"),
                ),
            ),
        )
        coEvery { repository.hiddenPlaces("a1", null) } returns Result.Success(LibraryHiddenPlaces())
        val sharing = sharing(shown = 4)
        assertThat(sharing.linkUi.hidden).containsExactly(
            LibraryHiddenRow("\u2068Sales\u2069", LibraryHiddenReason.NO_LINK),
            LibraryHiddenRow("\u2068stock\u2069", LibraryHiddenReason.NOT_SHARED),
        ).inOrder()

        sharing.turnOffLink()
        assertThat(sharing.linkUi.hidden).hasSize(2)
        sharing.setDraftVersion(null)
        assertThat(sharing.linkUi.hidden).isEmpty()
    }

    @Test
    fun `a live page's tools are listed only where live data is on`() = runTest {
        val calls = mapOf("a" to LibraryLiveCall("store", "stock"), "b" to LibraryLiveCall("store", "stock"))
        coEvery { repository.get("a1") } returns Result.Success(
            LibraryArtifactView(artifact, LibraryArtifactVersion(5, live = LibraryArtifactLive(calls))),
        )
        val sharing = sharing()

        every { repository.liveData } returns flowOf(false)
        sharing.open(artifact.copy(isLive = true), 5)
        assertThat(sharing.linkUi.reads).isEmpty()

        every { repository.liveData } returns flowOf(true)
        sharing.open(artifact.copy(isLive = true), 5)
        assertThat(sharing.linkUi.reads).containsExactly("\u2068stock\u2069 (\u2068store\u2069)")
    }
}
