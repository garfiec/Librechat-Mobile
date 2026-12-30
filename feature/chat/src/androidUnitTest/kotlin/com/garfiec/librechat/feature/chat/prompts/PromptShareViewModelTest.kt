package com.garfiec.librechat.feature.chat.prompts

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.PermissionsRepository
import com.garfiec.librechat.core.data.repository.PromptRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.model.AccessRole
import com.garfiec.librechat.core.model.Principal
import com.garfiec.librechat.core.model.ResourcePermissions
import com.garfiec.librechat.core.model.ResourceType
import com.garfiec.librechat.core.model.UpdateResourcePermissionsRequest
import com.garfiec.librechat.core.model.User
import com.garfiec.librechat.core.model.acl.AclError
import com.garfiec.librechat.core.model.acl.AclState
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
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
class PromptShareViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val permissionsRepository = mockk<PermissionsRepository>()
    private val roleRepository = mockk<RoleRepository>()
    private val userRepository = mockk<UserRepository>()
    private val promptRepository = mockk<PromptRepository>(relaxed = true)
    private val bodies = mutableListOf<UpdateResourcePermissionsRequest>()

    private val me = Principal(type = "user", id = "u-me", accessRoleId = "promptGroup_owner")
    private val ada = Principal(type = "user", id = "u-ada", name = "Ada", accessRoleId = "promptGroup_owner")
    private val bob = Principal(type = "user", id = "u-bob", name = "Bob")

    private var signedIn = User(id = "u-me", email = "me@example.com")
    private var bits: Result<Map<String, Int>> = Result.Success(mapOf("g-owned" to 15, "g-editable" to 3))
    private var grants = ResourcePermissions(principals = listOf(me, ada))
    private var saved: Result<ResourcePermissions> = Result.Success(ResourcePermissions())
    private val role = MutableStateFlow<UserRolePermissions?>(roleWith(share = true))

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { roleRepository.userPermissions } returns role
        coEvery { userRepository.getUser() } answers { Result.Success(signedIn) }
        coEvery { permissionsRepository.getAllEffectivePermissions(ResourceType.PROMPT_GROUP) } answers { bits }
        coEvery { permissionsRepository.getResourceRoles(ResourceType.PROMPT_GROUP) } returns
            Result.Success(listOf("viewer", "editor", "owner").map { AccessRole(accessRoleId = "promptGroup_$it") })
        coEvery { permissionsRepository.getResourcePermissions(ResourceType.PROMPT_GROUP, "g-owned") } answers { Result.Success(grants) }
        coEvery { permissionsRepository.updateResourcePermissions(ResourceType.PROMPT_GROUP, "g-owned", capture(bodies)) } answers { saved }
    }

    @After
    fun teardown() = Dispatchers.resetMain()

    private fun roleWith(share: Boolean, name: String = "USER") = UserRolePermissions(
        name = name,
        permissions = mapOf(
            "PEOPLE_PICKER" to mapOf("VIEW_USERS" to true),
            "PROMPTS" to mapOf("USE" to true, "SHARE" to share, "SHARE_PUBLIC" to share),
        ),
    )

    private fun TestScope.loaded() = PromptShareViewModel(permissionsRepository, roleRepository, userRepository, promptRepository).also {
        it.load()
        advanceUntilIdle()
    }

    private fun TestScope.opened() = loaded().also {
        it.access.open("g-owned")
        advanceUntilIdle()
    }

    private fun PromptShareViewModel.canShare(groupId: String, authorId: String = "u-other") =
        uiState.value.canShare(groupId, authorId)

    @Test
    fun `sharing is offered to a holder of SHARE, and to the author when that can't be read`() = runTest(testDispatcher) {
        val viewModel = loaded()
        assertThat(viewModel.canShare("g-owned")).isTrue()
        assertThat(viewModel.canShare("g-editable", authorId = "u-me")).isFalse()

        bits = Result.Error(message = "Offline")
        val offline = loaded()
        assertThat(offline.canShare("g-editable")).isFalse()
        assertThat(offline.canShare("g-editable", authorId = "u-me")).isTrue()
    }

    @Test
    fun `a role that can't share prompts is offered nothing, an admin's too`() = runTest(testDispatcher) {
        signedIn = signedIn.copy(role = "ADMIN")
        role.value = roleWith(share = false, name = "ADMIN")
        val viewModel = loaded()
        assertThat(viewModel.canShare("g-owned", authorId = "u-me")).isFalse()

        role.value = roleWith(share = true, name = "ADMIN")
        advanceUntilIdle()
        assertThat(viewModel.canShare("g-editable")).isTrue()
    }

    @Test
    fun `adding a person and opening it to everyone save to the prompt group`() = runTest(testDispatcher) {
        val viewModel = opened()

        viewModel.actions.onGrant(bob)
        advanceUntilIdle()
        viewModel.actions.onPublicChange(true)
        advanceUntilIdle()

        assertThat(bodies[0].updated).containsExactly(bob.copy(accessRoleId = "promptGroup_viewer"))
        assertThat(bodies[1].public).isTrue()
        assertThat(bodies[1].publicAccessRoleId).isEqualTo("promptGroup_viewer")
    }

    @Test
    fun `a refused save says so and keeps the sheet open`() = runTest(testDispatcher) {
        saved = Result.Error(ApiException(403, "Forbidden"))
        val viewModel = opened()

        viewModel.actions.onGrant(bob)
        advanceUntilIdle()

        assertThat((viewModel.access.state.value as AclState.Ready).error).isEqualTo(AclError.FORBIDDEN)
    }

    @Test
    fun `giving up one's own access closes the sheet and reloads the library`() = runTest(testDispatcher) {
        val viewModel = opened()

        viewModel.actions.onRevoke(me)
        advanceUntilIdle()

        assertThat(bodies.single().removed).containsExactly(me)
        assertThat(viewModel.access.state.value).isEqualTo(AclState.Closed)
        verify(exactly = 1) { promptRepository.invalidatePrompts() }
    }
}
