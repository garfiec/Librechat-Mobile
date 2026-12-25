package com.garfiec.librechat.feature.conversations.viewmodel

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ProjectChatShareRepository
import com.garfiec.librechat.core.model.ChatProject
import com.garfiec.librechat.core.model.PermissionBits
import com.garfiec.librechat.core.model.ProjectChatListItem
import com.garfiec.librechat.core.model.ProjectChatListResponse
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProjectSharingViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val repository = mockk<ProjectChatShareRepository>(relaxed = true)
    private val detected = MutableStateFlow<DetectedBackend?>(DetectedBackend("0.8.10-rc1", BackendBuildClass.RC))
    private val role = MutableStateFlow<UserRolePermissions?>(
        UserRolePermissions(
            name = "USER",
            permissions = mapOf(
                "PROJECTS" to mapOf("USE" to true, "SHARE" to true),
                "PEOPLE_PICKER" to mapOf("VIEW_USERS" to true),
            ),
        ),
    )

    private fun viewModel() = ProjectSharingViewModel(
        projectId = "p1",
        repository = repository,
        configRepository = mockk(relaxed = true) { every { detectedBackend } returns detected },
        roleRepository = mockk(relaxed = true) { every { userPermissions } returns role },
        permissionsRepository = mockk(relaxed = true),
    )

    private val theirs = ProjectChatListItem(chatId = "c1", title = "Plan", author = "Ana", mine = false)
    private val mine = ProjectChatListItem(chatId = "c2", title = "Notes", author = "Me", mine = true)

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        coEvery { repository.listChats("p1", null) } returns Result.Success(ProjectChatListResponse(listOf(theirs, mine)))
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a member may stop only their own chat, and the owner may share`() = runTest {
        val vm = viewModel()
        vm.bind(ChatProject(id = "p1", name = "P", owner = "Bo", permissions = PermissionBits.VIEW))
        advanceUntilIdle()

        val state = vm.sharedChats.value
        assertThat(state.visible).isTrue()
        assertThat(state.rows.map { it.canStop }).containsExactly(false, true).inOrder()
        assertThat(vm.canShareProject.value).isFalse()

        vm.bind(ChatProject(id = "p1", name = "P", permissions = PermissionBits.VIEW or PermissionBits.SHARE or PermissionBits.DELETE))
        advanceUntilIdle()
        assertThat(vm.canShareProject.value).isTrue()
        assertThat(vm.sharedChats.value.rows.all { it.canStop }).isTrue()
    }

    @Test
    fun `an older server lists no shared chats`() = runTest {
        detected.value = DetectedBackend("0.8.9", BackendBuildClass.OFFICIAL)
        val vm = viewModel()
        vm.bind(ChatProject(id = "p1", name = "P", owner = "Bo"))
        advanceUntilIdle()

        assertThat(vm.sharedChats.value.visible).isFalse()
        coVerify(exactly = 0) { repository.listChats(any(), any()) }
    }

    @Test
    fun `stopping a chat drops its row`() = runTest {
        coEvery { repository.stop("p1", "c2") } returns Result.Success(Unit)
        val vm = viewModel()
        vm.bind(ChatProject(id = "p1", name = "P", owner = "Bo", permissions = PermissionBits.VIEW))
        advanceUntilIdle()

        vm.stop("c2")
        advanceUntilIdle()

        assertThat(vm.sharedChats.value.rows.map { it.chatId }).containsExactly("c1")
    }
}
