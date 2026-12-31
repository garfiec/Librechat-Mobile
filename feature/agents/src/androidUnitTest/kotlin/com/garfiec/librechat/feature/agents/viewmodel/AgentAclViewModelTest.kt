package com.garfiec.librechat.feature.agents.viewmodel

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.data.repository.PermissionsRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.model.AccessRole
import com.garfiec.librechat.core.model.Principal
import com.garfiec.librechat.core.model.ResourcePermissions
import com.garfiec.librechat.core.model.ResourceType
import com.garfiec.librechat.core.model.UpdateResourcePermissionsRequest
import com.garfiec.librechat.core.model.User
import com.garfiec.librechat.core.model.acl.AclState
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.core.model.skills.SkillViewer
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AgentAclViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val permissionsRepository = mockk<PermissionsRepository>(relaxed = true)
    private val roleRepository = mockk<RoleRepository>(relaxed = true)
    private val userRepository = mockk<UserRepository>(relaxed = true)
    private val agentRepository = mockk<AgentRepository>(relaxed = true)
    private val bodies = mutableListOf<UpdateResourcePermissionsRequest>()

    private val ada = Principal(type = "user", id = "u-ada", name = "Ada", accessRoleId = "agent_viewer")
    private val bob = Principal(type = "user", id = "u-bob", name = "Bob")

    /** What the server holds: a public agent shared with Ada. */
    private var serverGrants = ResourcePermissions(
        principals = listOf(ada),
        public = true,
        publicAccessRoleId = "agent_viewer",
    )

    /** A USER whose admin turned the people picker and agent sharing (public too) on. */
    private val sharingUser = UserRolePermissions(
        name = "USER",
        permissions = mapOf(
            "PEOPLE_PICKER" to mapOf("VIEW_USERS" to true),
            "AGENTS" to mapOf("USE" to true, "CREATE" to true, "SHARE" to true, "SHARE_PUBLIC" to true),
        ),
    )
    private val role = MutableStateFlow<UserRolePermissions?>(sharingUser)

    private val viewer = AccessRole(accessRoleId = "agent_viewer", name = "Viewer")

    /** The signed-in user: not the author, not an admin. */
    private var signedIn = User(id = "u-me", email = "me@example.com")

    /** The viewer's ACL bits per agent `_id`: an owner's 15 (VIEW|EDIT|DELETE|SHARE) on agent-1. */
    private var effectiveBits = mapOf("agent-1" to 15)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { roleRepository.userPermissions } returns role
        coEvery { userRepository.getUser() } answers { Result.Success(signedIn) }
        coEvery { permissionsRepository.getAllEffectivePermissions(ResourceType.AGENT) } answers { Result.Success(effectiveBits) }
        coEvery { permissionsRepository.getResourceRoles(ResourceType.AGENT) } returns Result.Success(listOf(viewer))
        coEvery { permissionsRepository.getResourcePermissions(ResourceType.AGENT, "agent-1") } answers {
            Result.Success(serverGrants)
        }
        // The PUT answers `{ message, results }`, which decodes to an empty ResourcePermissions.
        coEvery { permissionsRepository.updateResourcePermissions(ResourceType.AGENT, "agent-1", capture(bodies)) } returns
            Result.Success(ResourcePermissions())
    }

    @After
    fun teardown() = Dispatchers.resetMain()

    private fun newViewModel() =
        AgentAclViewModel(permissionsRepository, roleRepository, userRepository, agentRepository, mockk(relaxed = true))

    private fun TestScope.loaded(): AgentAclViewModel {
        val viewModel = newViewModel()
        viewModel.load("agent-1", AUTHOR)
        advanceUntilIdle()
        return viewModel
    }

    /** The stock USER role (`roles.ts`): agents usable and creatable, not shareable. */
    private val stockUser = UserRolePermissions(
        name = "USER",
        permissions = mapOf(
            "PEOPLE_PICKER" to mapOf("VIEW_USERS" to true),
            "AGENTS" to mapOf("USE" to true, "CREATE" to true, "SHARE" to false, "SHARE_PUBLIC" to false),
        ),
    )

    private fun TestScope.opened(): AgentAclViewModel = loaded().also {
        it.open()
        advanceUntilIdle()
    }

    private fun AgentAclViewModel.ready() = access.state.value as AclState.Ready

    // --- may the viewer share THIS agent ---

    @Test
    fun `an editor without the agent's SHARE bit is offered nothing and fetches no grants`() = runTest(testDispatcher) {
        // agent_editor: VIEW|EDIT, no SHARE. The role may share, but the server checks the ACL bit too.
        effectiveBits = mapOf("agent-1" to 3)
        val viewModel = loaded()

        assertThat(viewModel.uiState.value.canShare).isFalse()
        viewModel.open()
        advanceUntilIdle()
        assertThat(viewModel.access.state.value).isEqualTo(AclState.Closed)
        coVerify(exactly = 0) { permissionsRepository.getResourcePermissions(any(), any()) }
    }

    @Test
    fun `an admin may share without the bit, the author only while it is unknown`() {
        val me = SkillViewer(userId = "u-me", isAdmin = false)
        val admin = me.copy(isAdmin = true)
        assertThat(resolveAgentCanShare(sharingUser, me, authorId = "u-me", agentBits = null)).isTrue()
        assertThat(resolveAgentCanShare(sharingUser, me, authorId = "u-me", agentBits = 1)).isFalse()
        assertThat(resolveAgentCanShare(sharingUser, me, authorId = AUTHOR, agentBits = null)).isFalse()
        assertThat(resolveAgentCanShare(sharingUser, admin, authorId = AUTHOR, agentBits = 0)).isTrue()
        assertThat(resolveAgentCanShare(stockUser, admin, authorId = AUTHOR, agentBits = 0)).isTrue()
        assertThat(resolveAgentCanShare(sharingUser, me, authorId = AUTHOR, agentBits = 8)).isTrue()
        assertThat(resolveAgentCanShare(stockUser, me, authorId = "u-me", agentBits = 15)).isFalse()
        // A user who failed to load is neither author nor admin.
        assertThat(resolveAgentCanShare(sharingUser, null, authorId = "u-me", agentBits = 3)).isFalse()
    }

    @Test
    fun `sharing waits for every input, then opens on the agent's database id`() = runTest(testDispatcher) {
        val user = CompletableDeferred<Result<User>>()
        coEvery { userRepository.getUser() } coAnswers { user.await() }
        val viewModel = loaded()
        assertThat(viewModel.uiState.value.canShare).isFalse()

        user.complete(Result.Success(signedIn))
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.canShare).isTrue()
        viewModel.open()
        advanceUntilIdle()
        coVerify(exactly = 1) { permissionsRepository.getResourcePermissions(ResourceType.AGENT, "agent-1") }
    }

    @Test
    fun `losing the role's sharing closes the sheet`() = runTest(testDispatcher) {
        val viewModel = opened()
        role.value = stockUser
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.canShare).isFalse()
        assertThat(viewModel.access.state.value).isEqualTo(AclState.Closed)
    }

    // --- a failed share check is said and retried, not final ---

    @Test
    fun `a failed user load is reported with a retry that brings sharing back`() = runTest(testDispatcher) {
        signedIn = User(id = "u-me", email = "me@example.com", role = "ADMIN")
        effectiveBits = emptyMap()
        coEvery { userRepository.getUser() } returns Result.Error(message = "offline") andThenAnswer {
            Result.Success(signedIn)
        }
        val viewModel = loaded()
        assertThat(viewModel.uiState.value.canShare).isFalse()
        assertThat(viewModel.uiState.value.shareCheckFailed).isTrue()

        viewModel.retryShareCheck()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.canShare).isTrue()
        assertThat(state.shareCheckFailed).isFalse()
    }

    @Test
    fun `a failed bits load is reported with a retry that refetches them`() = runTest(testDispatcher) {
        coEvery { permissionsRepository.getAllEffectivePermissions(ResourceType.AGENT) } returns
            Result.Error(message = "offline") andThenAnswer { Result.Success(effectiveBits) }
        val viewModel = loaded()
        assertThat(viewModel.uiState.value.canShare).isFalse()
        assertThat(viewModel.uiState.value.shareCheckFailed).isTrue()

        viewModel.retryShareCheck()
        // The failure stays up, marked as being checked, until the retry answers.
        assertThat(viewModel.uiState.value.shareCheckFailed).isTrue()
        assertThat(viewModel.uiState.value.isCheckingShare).isTrue()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.canShare).isTrue()
        assertThat(viewModel.uiState.value.shareCheckFailed).isFalse()
        assertThat(viewModel.uiState.value.isCheckingShare).isFalse()
        coVerify(exactly = 2) { permissionsRepository.getAllEffectivePermissions(ResourceType.AGENT) }
    }

    @Test
    fun `a failed bits load without the role to share says nothing`() = runTest(testDispatcher) {
        role.value = stockUser
        coEvery { permissionsRepository.getAllEffectivePermissions(ResourceType.AGENT) } returns
            Result.Error(message = "offline")
        val viewModel = loaded()

        assertThat(viewModel.uiState.value.canShare).isFalse()
        assertThat(viewModel.uiState.value.shareCheckFailed).isFalse()
    }

    // --- changes ---

    @Test
    fun `a public change that lands drops the cached agents, a grant or a failure doesn't`() = runTest(testDispatcher) {
        val viewModel = opened()
        viewModel.access.grant(bob)
        advanceUntilIdle()
        coVerify(exactly = 0) { agentRepository.invalidateAgents() }

        viewModel.setPublic(false)
        advanceUntilIdle()
        coVerify(exactly = 1) { agentRepository.invalidateAgents() }

        serverGrants = serverGrants.copy(public = false)
        viewModel.access.close()
        viewModel.open()
        advanceUntilIdle()
        coEvery { permissionsRepository.updateResourcePermissions(any(), any(), any()) } returns Result.Error(message = "no")
        viewModel.setPublic(true)
        advanceUntilIdle()
        coVerify(exactly = 1) { agentRepository.invalidateAgents() }
    }

    @Test
    fun `the last owner stays, whoever wrote the agent`() = runTest(testDispatcher) {
        // The server leaves `author` out for everyone but the creator.
        val owner = ada.copy(accessRoleId = "agent_owner")
        serverGrants = serverGrants.copy(principals = listOf(owner))
        val viewModel = newViewModel()
        viewModel.load("agent-1", authorId = null)
        advanceUntilIdle()
        viewModel.open()
        advanceUntilIdle()

        assertThat(viewModel.ready().entries.single().locked).isTrue()
        viewModel.revoke(owner)
        viewModel.setRole(owner, "agent_viewer")
        advanceUntilIdle()
        assertThat(bodies).isEmpty()
    }

    @Test
    fun `giving up one's own access closes the sheet and checks again what they may do`() = runTest(testDispatcher) {
        val me = Principal(type = "user", id = "u-me", accessRoleId = "agent_owner")
        serverGrants = serverGrants.copy(principals = listOf(ada.copy(accessRoleId = "agent_owner"), me))
        val viewModel = opened()
        effectiveBits = emptyMap()

        viewModel.revoke(me)
        advanceUntilIdle()

        assertThat(bodies.single().removed).containsExactly(me)
        assertThat(viewModel.access.state.value).isEqualTo(AclState.Closed)
        assertThat(viewModel.uiState.value.canShare).isFalse()
        coVerify { agentRepository.invalidateAgents() }
    }

    private companion object {
        const val AUTHOR = "u-author"
    }
}
