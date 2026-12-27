package com.garfiec.librechat.core.data.share

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ProjectChatShareRepository
import com.garfiec.librechat.core.data.repository.ProjectRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.model.ChatProject
import com.garfiec.librechat.core.model.ProjectChat
import com.garfiec.librechat.core.model.ProjectChatStatus
import com.garfiec.librechat.core.model.ShareProjectChatRequest
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.core.model.share.ProjectChatShareError
import com.garfiec.librechat.core.model.share.ProjectChatShareNotice
import com.garfiec.librechat.core.model.share.ProjectChatShareState
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

class ProjectChatShareControllerTest {

    private val repository = mockk<ProjectChatShareRepository>(relaxed = true)
    private val projects = mockk<ProjectRepository>(relaxed = true) {
        coEvery { getProject("p1") } returns Result.Success(ChatProject(id = "p1", name = "Thesis", sharedWith = 2))
    }
    private val detected = MutableStateFlow<DetectedBackend?>(DetectedBackend("0.9.0-rc1", BackendBuildClass.RC))
    private val config = mockk<ConfigRepository>(relaxed = true) { every { detectedBackend } returns detected }
    private val role = MutableStateFlow<UserRolePermissions?>(
        UserRolePermissions(name = "USER", permissions = mapOf("PROJECTS" to mapOf("USE" to true, "SHARE_CHATS" to true))),
    )
    private val roles = mockk<RoleRepository>(relaxed = true) { every { userPermissions } returns role }

    private fun TestScope.controller() = ProjectChatShareController(repository, projects, config, roles, backgroundScope)

    private suspend fun ProjectChatShareController.awaitReady(): ProjectChatShareState.Ready =
        state.first { it is ProjectChatShareState.Ready && !it.busy } as ProjectChatShareState.Ready

    private val unshared = ProjectChatStatus(projectId = "p1", messages = 3, files = 2, canIncludeFiles = true)

    @Test
    fun `a chat in a project can be shared, with the files choice`() = runTest {
        coEvery { repository.getStatus("c1") } returns Result.Success(unshared)
        val sent = slot<ShareProjectChatRequest>()
        coEvery { repository.share("p1", capture(sent)) } returns Result.Success(ProjectChat(chatId = "s1", projectId = "p1"))
        val controller = controller()
        controller.open("c1", target = null)

        val ready = controller.awaitReady()
        assertThat(ready.projectName).isEqualTo("Thesis")
        assertThat(ready.files).isEqualTo(2)
        controller.setIncludeFiles(false)
        coEvery { repository.getStatus("c1") } returns Result.Success(
            unshared.copy(shared = ProjectChat(chatId = "s1", projectId = "p1", files = false)),
        )
        controller.share()

        val after = controller.state.first { it is ProjectChatShareState.Ready && it.shared } as ProjectChatShareState.Ready
        assertThat(sent.captured).isEqualTo(ShareProjectChatRequest(conversationId = "c1", files = false))
        assertThat(after.notice).isEqualTo(ProjectChatShareNotice.SHARED)
        assertThat(after.includeFiles).isFalse()
    }

    @Test
    fun `without SHARE_CHATS only a chat shared already shows, to be stopped`() = runTest {
        role.value = UserRolePermissions(name = "USER", permissions = mapOf("PROJECTS" to mapOf("USE" to true)))
        coEvery { repository.getStatus("c1") } returns Result.Success(
            unshared.copy(shared = ProjectChat(chatId = "s1", projectId = "p1")),
        )
        val controller = controller()
        controller.open("c1", target = null)

        val ready = controller.awaitReady()
        assertThat(ready.canSubmit).isFalse()
        controller.stop()
        testScheduler.runCurrent()
        coVerify { repository.stop("p1", "s1") }
    }

    @Test
    fun `a temporary chat refusal says so`() = runTest {
        coEvery { repository.getStatus("c1") } returns Result.Success(unshared)
        coEvery { repository.share(any(), any()) } returns
            Result.Error(ApiException(400, "x", body = """{"error":"Chat not shared","code":"temporary"}"""))
        val controller = controller()
        controller.open("c1", target = null)
        controller.awaitReady()

        controller.share()

        val failed = controller.state.first { it is ProjectChatShareState.Ready && it.error != null } as ProjectChatShareState.Ready
        assertThat(failed.error).isEqualTo(ProjectChatShareError.TEMPORARY)
    }

    @Test
    fun `a refused update drops the last share's notice`() = runTest {
        coEvery { repository.getStatus("c1") } returns Result.Success(
            unshared.copy(shared = ProjectChat(chatId = "s1", projectId = "p1")),
        )
        coEvery { repository.share(any(), any()) } returns Result.Success(ProjectChat(chatId = "s1", projectId = "p1"))
        val controller = controller()
        controller.open("c1", target = null)
        controller.awaitReady()
        controller.share()
        controller.state.first { it is ProjectChatShareState.Ready && it.notice == ProjectChatShareNotice.UPDATED }

        coEvery { repository.share(any(), any()) } returns Result.Error(ApiException(429, "x"))
        controller.share()

        val failed = controller.state.first { it is ProjectChatShareState.Ready && it.error != null } as ProjectChatShareState.Ready
        assertThat(failed.notice).isNull()
    }

    @Test
    fun `an older server shows nothing and asks nothing`() = runTest {
        detected.value = DetectedBackend("0.8.9", BackendBuildClass.OFFICIAL)
        val controller = controller()
        controller.open("c1", target = null)

        assertThat(controller.state.value).isEqualTo(ProjectChatShareState.Hidden)
        coVerify(exactly = 0) { repository.getStatus(any(), any()) }
    }
}
