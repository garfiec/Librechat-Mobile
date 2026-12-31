package com.garfiec.librechat.core.data.acl

import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.PermissionsRepository
import com.garfiec.librechat.core.data.repository.PermissionsRepositoryImpl
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.model.AccessRole
import com.garfiec.librechat.core.model.AccessRoleIds
import com.garfiec.librechat.core.model.PermissionUpdateResults
import com.garfiec.librechat.core.model.Principal
import com.garfiec.librechat.core.model.PrincipalType
import com.garfiec.librechat.core.model.ResourcePermissions
import com.garfiec.librechat.core.model.UpdateResourcePermissionsRequest
import com.garfiec.librechat.core.model.acl.AclError
import com.garfiec.librechat.core.model.acl.AclState
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.core.network.api.PermissionsApi
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.IOException

/**
 * The shared-link access editor's controller, over the real repository and a mocked API, so error
 * bodies travel the same path they do in the app (HTTP exception → safeApiCall → editor error).
 */
@Suppress("LargeClass")
class AclControllerTest {

    private val api = mockk<PermissionsApi>()
    private val role = MutableStateFlow<UserRolePermissions?>(fullRole())
    private val roleRepository = mockk<RoleRepository> {
        every { userPermissions } returns role
    }
    private val repository = PermissionsRepositoryImpl(
        api,
        mockk { every { detectedBackend } returns MutableStateFlow(DetectedBackend("0.9.0-rc1")) },
    )

    private val owner = Principal(
        type = PrincipalType.USER,
        id = "me",
        name = "Me",
        accessRoleId = AccessRoleIds.SHARED_LINK_OWNER,
    )
    private val viewer = Principal(
        type = PrincipalType.USER,
        id = "u2",
        name = "Bea",
        accessRoleId = AccessRoleIds.SHARED_LINK_VIEWER,
    )
    private val group = Principal(type = PrincipalType.GROUP, id = "g1", name = "Design")

    private val roles = listOf(
        AccessRole(accessRoleId = AccessRoleIds.SHARED_LINK_VIEWER, name = "com_ui_role_viewer"),
        AccessRole(accessRoleId = AccessRoleIds.SHARED_LINK_OWNER, name = "com_ui_role_owner"),
    )

    private fun fullRole(
        sharePublic: Boolean = true,
        viewUsers: Boolean = true,
        viewGroups: Boolean = true,
        viewRoles: Boolean = false,
    ) = UserRolePermissions(
        name = "USER",
        permissions = mapOf(
            "SHARED_LINKS" to mapOf("CREATE" to true, "SHARE" to true, "SHARE_PUBLIC" to sharePublic),
            "PEOPLE_PICKER" to mapOf("VIEW_USERS" to viewUsers, "VIEW_GROUPS" to viewGroups, "VIEW_ROLES" to viewRoles),
        ),
    )

    private fun TestScope.controller() = AclController(AclPolicy.SharedLink, repository, roleRepository, backgroundScope)

    private suspend fun AclController.awaitReady(): AclState.Ready =
        state.first { it is AclState.Ready && !it.busy } as AclState.Ready

    private fun TestScope.settle() = testScheduler.runCurrent()

    private fun grants(vararg principals: Principal, public: Boolean = false) = ResourcePermissions(
        principals = principals.toList(),
        public = public,
        publicAccessRoleId = if (public) AccessRoleIds.SHARED_LINK_VIEWER else null,
    )

    private fun serve(vararg principals: Principal, public: Boolean = false) {
        coEvery { api.getResourceRoles("sharedLink") } returns roles
        coEvery { api.getResourcePermissions("sharedLink", "link1") } returns grants(*principals, public = public)
    }

    private fun captureUpdates(): MutableList<UpdateResourcePermissionsRequest> {
        val sent = mutableListOf<UpdateResourcePermissionsRequest>()
        val body = slot<UpdateResourcePermissionsRequest>()
        coEvery { api.updateResourcePermissions("sharedLink", "link1", capture(body)) } answers {
            sent += body.captured
            ResourcePermissions()
        }
        return sent
    }

    // ── load ───────────────────────────────────────────────────────────────

    @Test
    fun `the owner is listed first and locked, and the owner role is never offered`() = runTest {
        serve(viewer, owner)
        val controller = controller()

        controller.open("link1")
        val state = controller.awaitReady()

        assertThat(state.entries.map { it.principal.id }).containsExactly("me", "u2").inOrder()
        assertThat(state.entries.first().locked).isTrue()
        assertThat(state.entries.last().locked).isFalse()
        assertThat(state.roles.map { it.accessRoleId }).containsExactly(AccessRoleIds.SHARED_LINK_VIEWER)
        assertThat(state.grantRoleId).isEqualTo(AccessRoleIds.SHARED_LINK_VIEWER)
    }

    @Test
    fun `new grants default to the viewer role even when the roles can't be read`() = runTest {
        coEvery { api.getResourceRoles("sharedLink") } throws IOException("offline")
        coEvery { api.getResourcePermissions("sharedLink", "link1") } returns grants(owner)
        val controller = controller()

        controller.open("link1")

        assertThat(controller.awaitReady().grantRoleId).isEqualTo(AccessRoleIds.SHARED_LINK_VIEWER)
    }

    @Test
    fun `a failed read offers retry, which reads again`() = runTest {
        coEvery { api.getResourceRoles("sharedLink") } returns roles
        coEvery { api.getResourcePermissions("sharedLink", "link1") } throws
            ApiException(403, "Forbidden") andThen grants(owner)
        val controller = controller()

        controller.open("link1")
        val failed = controller.state.first { it is AclState.Failed } as AclState.Failed
        assertThat(failed.error).isEqualTo(AclError.FORBIDDEN)

        controller.retry()
        assertThat(controller.awaitReady().entries).hasSize(1)
    }

    // ── gates ──────────────────────────────────────────────────────────────

    @Test
    fun `public access and people search fail closed on an unknown role`() = runTest {
        role.value = null
        serve(owner)
        val controller = controller()

        controller.open("link1")
        val state = controller.awaitReady()

        assertThat(state.canSharePublic).isFalse()
        assertThat(state.canSearch).isFalse()
    }

    @Test
    fun `without SHARE_PUBLIC the public switch is hidden and setPublic sends nothing`() = runTest {
        role.value = fullRole(sharePublic = false)
        serve(owner)
        val sent = captureUpdates()
        val controller = controller()
        controller.open("link1")
        assertThat(controller.awaitReady().canSharePublic).isFalse()

        controller.setPublic(true)
        settle()

        assertThat(sent).isEmpty()
    }

    @Test
    fun `either people picker permission allows search`() = runTest {
        role.value = fullRole(viewUsers = false, viewGroups = true)
        serve(owner)
        val controller = controller()

        controller.open("link1")

        assertThat(controller.awaitReady().canSearch).isTrue()
    }

    @Test
    fun `a role that may only search roles gets the search`() = runTest {
        role.value = fullRole(viewUsers = false, viewGroups = false, viewRoles = true)
        serve(owner)
        val controller = controller()

        controller.open("link1")

        assertThat(controller.awaitReady().canSearch).isTrue()
    }

    @Test
    fun `without the people picker no search is sent`() = runTest {
        role.value = fullRole(viewUsers = false, viewGroups = false)
        serve(owner)
        val controller = controller()
        controller.open("link1")
        assertThat(controller.awaitReady().canSearch).isFalse()

        controller.onSearchQueryChange("bea")
        advanceTimeBy(1_000)
        settle()

        coVerify(exactly = 0) { api.searchPrincipals(any(), any()) }
    }

    // ── writes ─────────────────────────────────────────────────────────────

    @Test
    fun `granting sends the person with the viewer role, leaves public alone and reads the grants again`() = runTest {
        serve(owner, public = true)
        val sent = captureUpdates()
        val controller = controller()
        controller.open("link1")
        controller.awaitReady()
        coEvery { api.getResourcePermissions("sharedLink", "link1") } returns grants(owner, viewer, public = true)

        controller.grant(viewer.copy(accessRoleId = null))
        val state = controller.state.first { it is AclState.Ready && it.entries.size == 2 } as AclState.Ready

        assertThat(sent).hasSize(1)
        assertThat(sent[0].public).isNull()
        assertThat(sent[0].updated.single().accessRoleId).isEqualTo(AccessRoleIds.SHARED_LINK_VIEWER)
        assertThat(state.isPublic).isTrue()
        coVerify(exactly = 2) { api.getResourcePermissions("sharedLink", "link1") }
    }

    @Test
    fun `revoking sends the person in removed and leaves public alone`() = runTest {
        serve(owner, viewer)
        val sent = captureUpdates()
        val controller = controller()
        controller.open("link1")
        controller.awaitReady()
        coEvery { api.getResourcePermissions("sharedLink", "link1") } returns grants(owner)

        controller.revoke(viewer)
        controller.state.first { it is AclState.Ready && it.entries.size == 1 }

        assertThat(sent.single().removed.single().id).isEqualTo("u2")
        assertThat(sent.single().public).isNull()
    }

    @Test
    fun `the owner can't be revoked`() = runTest {
        serve(owner, viewer)
        val sent = captureUpdates()
        val controller = controller()
        controller.open("link1")
        controller.awaitReady()

        controller.revoke(owner)
        settle()

        assertThat(sent).isEmpty()
    }

    @Test
    fun `turning public on sends the viewer role, and off sends an explicit false`() = runTest {
        serve(owner)
        val sent = captureUpdates()
        val controller = controller()
        controller.open("link1")
        controller.awaitReady()

        coEvery { api.getResourcePermissions("sharedLink", "link1") } returns grants(owner, public = true)
        controller.setPublic(true)
        controller.state.first { it is AclState.Ready && it.isPublic && !it.busy }
        coEvery { api.getResourcePermissions("sharedLink", "link1") } returns grants(owner)
        controller.setPublic(false)
        controller.state.first { it is AclState.Ready && !it.isPublic && !it.busy }

        assertThat(sent.map { it.public }).containsExactly(true, false).inOrder()
        assertThat(sent[0].publicAccessRoleId).isEqualTo(AccessRoleIds.SHARED_LINK_VIEWER)
        assertThat(sent[1].publicAccessRoleId).isNull()
    }

    @Test
    fun `a change that landed shows even when reading the grants back fails`() = runTest {
        serve(owner)
        captureUpdates()
        val controller = controller()
        controller.open("link1")
        controller.awaitReady()
        coEvery { api.getResourcePermissions("sharedLink", "link1") } throws IOException("offline")

        controller.grant(group)
        val state = controller.state.first { it is AclState.Ready && it.entries.size == 2 } as AclState.Ready

        assertThat(state.error).isNull()
        assertThat(state.entries.last().principal.accessRoleId).isEqualTo(AccessRoleIds.SHARED_LINK_VIEWER)
    }

    @Test
    fun `a grant the server skipped keeps its error and reads the grants again`() = runTest {
        serve(owner, viewer)
        coEvery { api.updateResourcePermissions("sharedLink", "link1", any()) } returns
            ResourcePermissions(results = PermissionUpdateResults(principals = emptyList()))
        val controller = controller()
        controller.open("link1")
        controller.awaitReady()

        serve(owner)
        controller.grant(group)
        settle()
        val state = controller.awaitReady()

        assertThat(state.error).isEqualTo(AclError.NOT_GRANTED)
        assertThat(state.entries.map { it.principal.id }).containsExactly("me")
    }

    @Test
    fun `the server's owner protection reads as its own error`() = runTest {
        serve(owner)
        coEvery { api.updateResourcePermissions("sharedLink", "link1", any()) } throws ApiException(
            statusCode = 400,
            message = "Bad Request",
            body = """{"error":"Bad Request","message":"Shared link owner permissions cannot be changed"}""",
            serverAuthored = true,
        )
        val controller = controller()
        controller.open("link1")
        controller.awaitReady()

        controller.grant(group)
        val state = controller.state.first { it is AclState.Ready && it.error != null } as AclState.Ready

        assertThat(state.error).isEqualTo(AclError.OWNER_PROTECTED)
        assertThat(state.busy).isFalse()
    }

    @Test
    fun `any other 400 is a generic error`() = runTest {
        serve(owner)
        coEvery { api.updateResourcePermissions("sharedLink", "link1", any()) } throws ApiException(
            statusCode = 400,
            message = "Failed to update permissions",
            body = """{"error":"Failed to update permissions","details":"boom"}""",
        )
        val controller = controller()
        controller.open("link1")
        controller.awaitReady()

        controller.grant(group)
        val state = controller.state.first { it is AclState.Ready && it.error != null } as AclState.Ready

        assertThat(state.error).isEqualTo(AclError.GENERIC)
    }

    // ── search ─────────────────────────────────────────────────────────────

    @Test
    fun `search results leave out whoever already has access`() = runTest {
        serve(owner, viewer)
        coEvery { api.searchPrincipals("be", any()) } returns listOf(viewer.copy(accessRoleId = null), group)
        val controller = controller()
        controller.open("link1")
        controller.awaitReady()

        controller.onSearchQueryChange("be")
        val state = controller.state.first { it is AclState.Ready && it.search.results.isNotEmpty() } as AclState.Ready

        assertThat(state.search.results.map { it.id }).containsExactly("g1")
    }

    @Test
    fun `a project offers only the people its owner's role may share with`() = runTest {
        role.value = fullRole().let {
            it.copy(permissions = it.permissions + ("PROJECTS" to mapOf("SHARE" to true, "SHARE_GROUPS" to false)))
        }
        coEvery { api.getResourceRoles("project") } returns emptyList()
        coEvery { api.getResourcePermissions("project", "p1") } returns ResourcePermissions()
        coEvery { api.searchPrincipals("be", any()) } returns listOf(viewer.copy(accessRoleId = null), group)
        val controller = AclController(AclPolicy.Project, repository, roleRepository, backgroundScope)
        controller.open("p1")
        assertThat(controller.awaitReady().grantRoleId).isEqualTo("project_viewer")

        controller.onSearchQueryChange("be")
        val state = controller.state.first { it is AclState.Ready && it.search.results.isNotEmpty() } as AclState.Ready

        assertThat(state.search.results.map { it.type }).containsExactly(PrincipalType.USER)
    }

    // ── co-owned resources ─────────────────────────────────────────────────

    private val artifactRoles = listOf("artifact_viewer", "artifact_editor", "artifact_owner").map { AccessRole(accessRoleId = it) }

    private fun artifactRole(share: Boolean = true, shareGroups: Boolean = true) = UserRolePermissions(
        name = "USER",
        permissions = mapOf(
            "ARTIFACTS" to mapOf("SHARE" to share, "SHARE_GROUPS" to shareGroups, "SHARE_PUBLIC" to false),
            "PEOPLE_PICKER" to mapOf("VIEW_USERS" to true, "VIEW_GROUPS" to true),
        ),
    )

    private fun TestScope.artifact(
        vararg principals: Principal,
        public: Boolean = false,
        publicRole: String = "artifact_viewer",
    ): AclController {
        coEvery { api.getResourceRoles("artifact") } returns artifactRoles
        coEvery { api.getResourcePermissions("artifact", "a1") } returns
            ResourcePermissions(principals = principals.toList(), public = public, publicAccessRoleId = publicRole.takeIf { public })
        return AclController(AclPolicy.Artifact, repository, roleRepository, backgroundScope).also { it.open("a1") }
    }

    private fun captureArtifactUpdates(): List<UpdateResourcePermissionsRequest> {
        val sent = mutableListOf<UpdateResourcePermissionsRequest>()
        coEvery { api.updateResourcePermissions("artifact", "a1", capture(sent)) } returns ResourcePermissions()
        return sent
    }

    @Test
    fun `the only owner of an artifact is locked and a second one unlocks both`() = runTest {
        role.value = artifactRole()
        val me = owner.copy(accessRoleId = "artifact_owner")
        val bea = viewer.copy(accessRoleId = "artifact_viewer")

        val alone = artifact(bea, me).awaitReady()
        assertThat(alone.entries.map { it.principal.id to it.locked }).containsExactly("me" to true, "u2" to false).inOrder()
        assertThat(alone.entries.last().roles.map { it.accessRoleId })
            .containsExactly("artifact_viewer", "artifact_editor", "artifact_owner").inOrder()
        assertThat(alone.grantRoleId).isEqualTo("artifact_viewer")

        val shared = artifact(me, bea.copy(accessRoleId = "artifact_owner")).awaitReady()
        assertThat(shared.entries.none { it.locked }).isTrue()
    }

    @Test
    fun `changing a role sends that grant alone, and never for the only owner`() = runTest {
        role.value = artifactRole()
        val me = owner.copy(accessRoleId = "artifact_owner")
        val bea = viewer.copy(accessRoleId = "artifact_viewer")
        val controller = artifact(me, bea)
        val sent = captureArtifactUpdates()
        controller.awaitReady()

        controller.setRole(me, "artifact_viewer")
        controller.revoke(me)
        controller.setRole(bea, "artifact_viewer")
        settle()
        assertThat(sent).isEmpty()

        controller.setRole(bea, "artifact_editor")
        settle()
        controller.awaitReady()
        assertThat(sent.single().updated.map { it.id to it.accessRoleId }).containsExactly("u2" to "artifact_editor")
        assertThat(sent.single().removed).isEmpty()
        assertThat(sent.single().public).isNull()
    }

    @Test
    fun `a group's role can't be changed without SHARE_GROUPS, only removed`() = runTest {
        role.value = artifactRole(shareGroups = false)
        val team = group.copy(accessRoleId = "artifact_viewer")
        val controller = artifact(owner.copy(accessRoleId = "artifact_owner"), team)
        val sent = captureArtifactUpdates()

        val entry = controller.awaitReady().entries.last()
        assertThat(entry.roles).isEmpty()
        assertThat(entry.locked).isFalse()
        controller.setRole(group, "artifact_editor")
        controller.revoke(group)
        settle()
        controller.awaitReady()

        assertThat(sent.single().removed.single().id).isEqualTo("g1")
    }

    @Test
    fun `an artifact open to everyone can be closed without SHARE_PUBLIC, not opened`() = runTest {
        role.value = artifactRole()
        val sent = captureArtifactUpdates()
        val open = artifact(owner.copy(accessRoleId = "artifact_owner"), public = true)
        assertThat(open.awaitReady().canSharePublic).isTrue()
        open.setPublic(false)
        settle()
        open.awaitReady()
        assertThat(sent.single().public).isFalse()

        val closed = artifact(owner.copy(accessRoleId = "artifact_owner"))
        assertThat(closed.awaitReady().canSharePublic).isFalse()
        closed.setPublic(true)
        settle()
        assertThat(sent).hasSize(1)
    }

    @Test
    fun `an artifact whose only owner is everyone stays open until someone else owns it`() = runTest {
        role.value = artifactRole()
        val sent = captureArtifactUpdates()
        val bea = viewer.copy(accessRoleId = "artifact_editor")
        val alone = artifact(bea, public = true, publicRole = "artifact_owner")
        val state = alone.awaitReady()
        assertThat(state.publicRoleId).isEqualTo("artifact_owner")
        assertThat(state.publicLocked).isTrue()
        alone.setPublic(false)
        settle()
        alone.awaitReady()
        assertThat(sent).isEmpty()

        val shared = artifact(bea.copy(accessRoleId = "artifact_owner"), public = true, publicRole = "artifact_owner")
        assertThat(shared.awaitReady().publicLocked).isFalse()
        shared.setPublic(false)
        settle()
        shared.awaitReady()
        assertThat(sent.single().public).isFalse()
    }

    @Test
    fun `a one-character query is not sent, since the server refuses it`() = runTest {
        serve(owner)
        val controller = controller()
        controller.open("link1")
        controller.awaitReady()

        controller.onSearchQueryChange(" b ")
        advanceTimeBy(1_000)
        settle()
        val state = controller.state.first { it is AclState.Ready && it.search.query == " b " } as AclState.Ready

        coVerify(exactly = 0) { api.searchPrincipals(any(), any()) }
        assertThat(state.search.failed).isFalse()
        assertThat(state.search.searching).isFalse()
    }

    @Test
    fun `a failed search says so instead of showing no matches`() = runTest {
        serve(owner)
        coEvery { api.searchPrincipals("be", any()) } throws ApiException(500, "Server error")
        val controller = controller()
        controller.open("link1")
        controller.awaitReady()

        controller.onSearchQueryChange("be")
        val state = controller.state.first { it is AclState.Ready && it.search.failed } as AclState.Ready

        assertThat(state.search.results).isEmpty()
        assertThat(state.search.searching).isFalse()
    }

    @Test
    fun `a search the server forbids ends it until the editor opens again`() = runTest {
        serve(owner)
        coEvery { api.searchPrincipals(any(), any()) } throws ApiException(403, "Forbidden")
        val controller = controller()
        controller.open("link1")
        controller.awaitReady()

        controller.onSearchQueryChange("be")
        val state = controller.state.first { it is AclState.Ready && it.search.refused } as AclState.Ready
        assertThat(state.canSearch).isFalse()
        assertThat(state.search.failed).isFalse()

        controller.open("link1")
        controller.state.first { it is AclState.Ready && it.canSearch }
    }

    // ── agents ─────────────────────────────────────────────────────────────

    private fun agentRole(name: String = "USER", share: Boolean = true, sharePublic: Boolean = true) = UserRolePermissions(
        name = name,
        permissions = mapOf(
            "AGENTS" to mapOf("SHARE" to share, "SHARE_GROUPS" to share, "SHARE_PUBLIC" to sharePublic),
            "PEOPLE_PICKER" to mapOf("VIEW_USERS" to share, "VIEW_GROUPS" to share),
        ),
    )

    private fun TestScope.agent(vararg principals: Principal, publicRole: String? = null): AclController {
        coEvery { api.getResourceRoles("agent") } returns
            listOf("agent_owner", "agent_editor", "agent_viewer").map { AccessRole(accessRoleId = it) }
        coEvery { api.getResourcePermissions("agent", "a1") } returns
            ResourcePermissions(principals = principals.toList(), public = publicRole != null, publicAccessRoleId = publicRole)
        return AclController(AclPolicy.Agent, repository, roleRepository, backgroundScope).also { it.open("a1") }
    }

    @Test
    fun `everyone's role on a public agent can be changed, and only with SHARE_PUBLIC`() = runTest {
        role.value = agentRole()
        val agentOwner = owner.copy(accessRoleId = "agent_owner")
        val sent = mutableListOf<UpdateResourcePermissionsRequest>()
        coEvery { api.updateResourcePermissions("agent", "a1", capture(sent)) } returns ResourcePermissions()
        val controller = agent(agentOwner, publicRole = "agent_viewer")
        assertThat(controller.awaitReady().publicRoles).hasSize(3)
        controller.setPublicRole("agent_editor")
        settle()
        controller.awaitReady()
        assertThat(sent.single()).isEqualTo(UpdateResourcePermissionsRequest(public = true, publicAccessRoleId = "agent_editor"))

        role.value = agentRole(sharePublic = false)
        val held = agent(agentOwner, publicRole = "agent_viewer")
        assertThat(held.awaitReady().publicRoles).isEmpty()
        held.setPublicRole("agent_editor")
        settle()
        assertThat(sent).hasSize(1)

        role.value = agentRole()
        assertThat(agent(agentOwner).awaitReady().publicRoles).isEmpty()
    }

    @Test
    fun `an admin shares an agent with anyone, whatever the role's switches say`() = runTest {
        role.value = agentRole(name = "ADMIN", share = false, sharePublic = false)
        coEvery { api.searchPrincipals("de", null) } returns listOf(viewer, group)
        val listed = viewer.copy(id = "u3", accessRoleId = "agent_viewer")
        val controller = agent(owner.copy(accessRoleId = "agent_owner"), listed)

        val state = controller.awaitReady()
        assertThat(state.canSearch).isTrue()
        assertThat(state.canSharePublic).isFalse()
        assertThat(state.entries.last().roles).hasSize(3)
        controller.onSearchQueryChange("de")
        val found = controller.state.first { it is AclState.Ready && it.search.results.isNotEmpty() } as AclState.Ready
        assertThat(found.search.results).containsExactly(viewer, group)
    }

    @Test
    fun `an administrator gives and takes Insights access, and a role change leaves it alone`() = runTest {
        role.value = agentRole(name = "ADMIN")
        val agentOwner = owner.copy(accessRoleId = "agent_owner", viewInsights = false)
        val bea = viewer.copy(accessRoleId = "agent_viewer", viewInsights = true)
        val admin = viewer.copy(id = "u3", accessRoleId = "agent_viewer", viewInsights = false, isAdmin = true)
        val sent = mutableListOf<UpdateResourcePermissionsRequest>()
        coEvery { api.updateResourcePermissions("agent", "a1", capture(sent)) } returns ResourcePermissions()
        val controller = agent(agentOwner, bea, admin)
        controller.awaitReady()

        controller.setInsights(admin, true)
        controller.setInsights(bea, true)
        settle()
        assertThat(sent).isEmpty()

        controller.setInsights(agentOwner, true)
        settle()
        controller.awaitReady()
        assertThat(sent.single().updated).containsExactly(agentOwner.copy(viewInsights = true))
        assertThat(sent.single().public).isNull()

        coEvery { api.getResourcePermissions("agent", "a1") } throws IOException("offline")
        controller.setRole(bea, "agent_editor")
        settle()
        val shown = controller.awaitReady().entries.single { it.principal.id == "u2" }.principal
        assertThat(sent.last().updated).containsExactly(bea.copy(accessRoleId = "agent_editor", viewInsights = null))
        assertThat(shown).isEqualTo(bea.copy(accessRoleId = "agent_editor"))
    }

    @Test
    fun `nobody but an administrator is told who reads Insights, or can change it`() = runTest {
        role.value = agentRole()
        val controller = agent(owner.copy(accessRoleId = "agent_owner"), viewer.copy(accessRoleId = "agent_viewer"))
        controller.awaitReady()

        controller.setInsights(viewer, true)
        settle()

        coVerify(exactly = 0) { api.updateResourcePermissions(any(), any(), any()) }
    }

    @Test
    fun `granting clears the search`() = runTest {
        serve(owner)
        captureUpdates()
        coEvery { api.searchPrincipals("de", any()) } returns listOf(group)
        val controller = controller()
        controller.open("link1")
        controller.awaitReady()
        controller.onSearchQueryChange("de")
        controller.state.first { it is AclState.Ready && it.search.results.isNotEmpty() }
        coEvery { api.getResourcePermissions("sharedLink", "link1") } returns grants(owner, group)

        controller.grant(group)
        val state = controller.state.first { it is AclState.Ready && it.entries.size == 2 } as AclState.Ready

        assertThat(state.search.query).isEmpty()
    }

    @Test
    fun `the search names the types the role may grant`() = runTest {
        serve(owner)
        coEvery { api.searchPrincipals("de", any()) } returns listOf(group)
        val controller = controller()
        controller.open("link1")
        controller.awaitReady()

        controller.onSearchQueryChange("de")
        controller.state.first { it is AclState.Ready && it.search.results.isNotEmpty() }

        coVerify { api.searchPrincipals("de", listOf(PrincipalType.USER, PrincipalType.GROUP)) }
    }

    @Test
    fun `a directory hit for someone already listed is neither offered nor granted`() = runTest {
        serve(owner, viewer.copy(idOnTheSource = "oid-bea"))
        val sent = captureUpdates()
        val bea = Principal(type = PrincipalType.USER, name = "Beatrice", source = "entra", idOnTheSource = "oid-bea")
        val ben = Principal(type = PrincipalType.USER, name = "Ben", source = "entra", idOnTheSource = "oid-ben")
        coEvery { api.searchPrincipals("be", any()) } returns listOf(bea, ben)
        val controller = controller()
        controller.open("link1")
        controller.awaitReady()

        controller.onSearchQueryChange("be")
        val state = controller.state.first { it is AclState.Ready && it.search.results.isNotEmpty() } as AclState.Ready
        assertThat(state.search.results).containsExactly(ben)

        controller.grant(bea)
        settle()
        controller.awaitReady()
        assertThat(sent).isEmpty()
    }

    // ── stale results ──────────────────────────────────────────────────────

    // Over a mocked repository: nothing leaves the test dispatcher, so "dropped" is not "not yet".
    private fun mockedRepository(): PermissionsRepository = mockk {
        coEvery { getResourceRoles("sharedLink") } returns Result.Success(roles)
    }

    @Test
    fun `a read that lands after close is dropped`() = runTest {
        val slow = CompletableDeferred<Result<ResourcePermissions>>()
        val permissions = mockedRepository()
        coEvery { permissions.getResourcePermissions("sharedLink", "link1") } coAnswers { slow.await() }
        val controller = AclController(AclPolicy.SharedLink, permissions, roleRepository, backgroundScope)

        controller.open("link1")
        settle()
        controller.close()
        slow.complete(Result.Success(grants(owner)))
        settle()

        assertThat(controller.state.value).isEqualTo(AclState.Closed)
    }

    @Test
    fun `a write that lands after another open is dropped`() = runTest {
        val slow = CompletableDeferred<Result<ResourcePermissions>>()
        val permissions = mockedRepository()
        coEvery { permissions.getResourcePermissions("sharedLink", any()) } returns Result.Success(grants(owner))
        coEvery { permissions.updateResourcePermissions("sharedLink", "link1", any()) } coAnswers { slow.await() }
        val controller = AclController(AclPolicy.SharedLink, permissions, roleRepository, backgroundScope)
        controller.open("link1")
        settle()
        controller.grant(group)
        settle()
        assertThat((controller.state.value as AclState.Ready).busy).isTrue()

        controller.open("link2")
        settle()
        slow.complete(Result.Success(ResourcePermissions()))
        settle()

        val state = controller.state.value as AclState.Ready
        assertThat(state.busy).isFalse()
        assertThat(state.entries).hasSize(1)
        // link1's open read only: the dropped write never read its grants back.
        coVerify(exactly = 1) { permissions.getResourcePermissions("sharedLink", "link1") }
    }

    @Test
    fun `an event connection is made public by whoever manages events, whatever the role says`() = runTest {
        role.value = fullRole(sharePublic = true)
        coEvery { api.getResourceRoles("eventConnection") } returns
            listOf(AccessRole(accessRoleId = "eventConnection_viewer", name = "com_ui_role_viewer"))
        coEvery { api.getResourcePermissions("eventConnection", "r1") } returns grants(owner)
        val manages = MutableStateFlow(false)
        val controller = AclController(AclPolicy.EventConnection, repository, roleRepository, backgroundScope, manages)

        controller.open("r1")
        assertThat(controller.awaitReady().canSharePublic).isFalse()

        manages.value = true
        settle()
        assertThat(controller.awaitReady().canSharePublic).isTrue()
    }
}
