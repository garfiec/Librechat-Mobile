package com.garfiec.librechat.feature.skills.viewmodel

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.SkillStatesUpdateResult
import com.garfiec.librechat.core.data.repository.SkillsRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.model.Skill
import com.garfiec.librechat.core.model.User
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.feature.skills.SkillSaveNotices
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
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

/** [SkillDetailViewModel.toggleActiveInSelectedAgents]: the second switch, for agents that selected the skill. */
@OptIn(ExperimentalCoroutinesApi::class)
class SkillDetailSelectedAgentsTest {

    private val testDispatcher = StandardTestDispatcher()
    private val repo = mockk<SkillsRepository>(relaxed = true)
    private val roleRepository = mockk<RoleRepository>(relaxed = true)
    private val userRepository = mockk<UserRepository>(relaxed = true)
    private val configRepository = mockk<ConfigRepository>(relaxed = true)
    private val detectedBackend = MutableStateFlow<DetectedBackend?>(null)

    private val me = "65f0c0ffee0000000000abcd"
    private val someoneElse = "65f0c0ffee00000000002222"

    private fun skill(author: String = me) = Skill(id = "sk-1", name = "pdf-tools", author = author, source = "inline")

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { roleRepository.userPermissions } returns MutableStateFlow(UserRolePermissions(name = "USER"))
        every { configRepository.startupConfig } returns MutableStateFlow(null)
        every { configRepository.detectedBackend } returns detectedBackend
        coEvery { repo.getSkill("sk-1") } returns Result.Success(skill())
        coEvery { repo.getSkillStates() } returns Result.Success(emptyMap())
        coEvery { repo.getSkillEffectivePermissions() } returns Result.Success(emptyMap())
        coEvery { userRepository.getUser() } returns Result.Success(User(id = me, email = "ada@example.com"))
    }

    @After
    fun teardown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.loaded(): SkillDetailViewModel {
        val viewModel =
            SkillDetailViewModel(repo, roleRepository, userRepository, configRepository, SkillSaveNotices(), "sk-1")
        viewModel.load()
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `turning the selected agents switch off stores false and turning it on removes the key`() = runTest(testDispatcher) {
        detectedBackend.value = DetectedBackend("0.9.0-rc1", BackendBuildClass.RC)
        coEvery { repo.getSkill("sk-1") } returns Result.Success(skill(author = someoneElse))
        coEvery { repo.getSkillStates() } returns Result.Success(mapOf("other" to true))
        coEvery { repo.updateSkillStates(any()) } answers { SkillStatesUpdateResult.Success(firstArg()) }
        val viewModel = loaded()
        assertThat(viewModel.uiState.value.isActive).isFalse()
        assertThat(viewModel.uiState.value.isActiveInSelectedAgents).isTrue()

        viewModel.toggleActiveInSelectedAgents()
        advanceUntilIdle()
        coVerify { repo.updateSkillStates(mapOf("other" to true, "sk-1" to false)) }
        assertThat(viewModel.uiState.value.isActive).isFalse()
        assertThat(viewModel.uiState.value.isActiveInSelectedAgents).isFalse()

        viewModel.toggleActiveInSelectedAgents()
        advanceUntilIdle()
        coVerify { repo.updateSkillStates(mapOf("other" to true)) }
        assertThat(viewModel.uiState.value.isActiveInSelectedAgents).isTrue()
    }

    @Test
    fun `the selected agents switch shows only while the skill is off by default and off`() = runTest(testDispatcher) {
        detectedBackend.value = DetectedBackend("0.9.0-rc1", BackendBuildClass.RC)
        // Owned and turned off: on by default, so one switch covers it.
        coEvery { repo.getSkillStates() } returns Result.Success(mapOf("sk-1" to false))
        assertThat(loaded().uiState.value.isActiveInSelectedAgents).isNull()
        // Shared and turned on.
        coEvery { repo.getSkill("sk-1") } returns Result.Success(skill(author = someoneElse))
        coEvery { repo.getSkillStates() } returns Result.Success(mapOf("sk-1" to true))
        assertThat(loaded().uiState.value.isActiveInSelectedAgents).isNull()
    }

    @Test
    fun `a server that ignores the selection shows one switch`() = runTest(testDispatcher) {
        detectedBackend.value = DetectedBackend("0.8.9", BackendBuildClass.OFFICIAL)
        coEvery { repo.getSkill("sk-1") } returns Result.Success(skill(author = someoneElse))
        val viewModel = loaded()
        assertThat(viewModel.uiState.value.isActiveInSelectedAgents).isNull()
        viewModel.toggleActiveInSelectedAgents()
        advanceUntilIdle()
        coVerify(exactly = 0) { repo.updateSkillStates(any()) }
    }
}
