package com.garfiec.librechat.feature.skills.viewmodel

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.SkillsRepository
import com.garfiec.librechat.core.model.Skill
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.skills.GitHubSkillChoice
import com.garfiec.librechat.core.model.skills.GitHubSkillChoices
import com.garfiec.librechat.core.model.skills.GitHubSkillImport
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

class GitHubSkillImportViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val repository = mockk<SkillsRepository>()
    private val detected = MutableStateFlow<DetectedBackend?>(DetectedBackend("0.8.10-rc1", BackendBuildClass.RC))
    private val config = mockk<ConfigRepository> {
        every { startupConfig } returns MutableStateFlow<StartupConfig?>(null)
        every { detectedBackend } returns detected
    }
    private val choices = GitHubSkillChoices(
        commit = "abc",
        choices = listOf(GitHubSkillChoice(path = "", name = "root"), GitHubSkillChoice(path = "skills/pdf", name = "pdf")),
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `an older server does not offer it`() = runTest {
        detected.value = DetectedBackend("0.8.9", BackendBuildClass.OFFICIAL)
        val vm = GitHubSkillImportViewModel(repository, config)
        advanceUntilIdle()

        assertThat(vm.uiState.value.available).isFalse()
    }

    @Test
    fun `a repository with several skills asks for one, then installs it at the listed commit`() = runTest {
        coEvery { repository.importGitHubSkill("owner/repo", null, null) } returns
            Result.Success(GitHubSkillImport.Choose(choices))
        coEvery { repository.importGitHubSkill("owner/repo", choices.choices[1], "abc") } returns
            Result.Success(GitHubSkillImport.Installed(Skill(id = "sk1", name = "pdf")))
        val vm = GitHubSkillImportViewModel(repository, config)
        advanceUntilIdle()
        assertThat(vm.uiState.value.available).isTrue()

        vm.open()
        vm.onSourceChange(" owner/repo ")
        vm.install()
        advanceUntilIdle()
        assertThat(vm.uiState.value.choices).isEqualTo(choices)
        assertThat(vm.uiState.value.selectedPath).isEmpty()

        vm.onChoose("skills/pdf")
        vm.install()
        advanceUntilIdle()

        assertThat(vm.uiState.value.open).isFalse()
        assertThat(vm.uiState.value.installedSkillId).isEqualTo("sk1")
        coVerify { repository.importGitHubSkill("owner/repo", choices.choices[1], "abc") }
    }

    @Test
    fun `the server's error code picks the message`() = runTest {
        coEvery { repository.importGitHubSkill(any(), any(), any()) } returns Result.Error(
            ApiException(statusCode = 404, message = "x", body = """{"error":"skill_not_found"}"""),
        )
        val vm = GitHubSkillImportViewModel(repository, config)
        vm.open()
        vm.onSourceChange("owner/repo")
        vm.install()
        advanceUntilIdle()

        assertThat(vm.uiState.value.error).isEqualTo(GitHubSkillImportError.NOT_FOUND)
        assertThat(vm.uiState.value.open).isTrue()
    }
}
