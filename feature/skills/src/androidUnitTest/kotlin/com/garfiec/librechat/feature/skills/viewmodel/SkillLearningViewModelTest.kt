package com.garfiec.librechat.feature.skills.viewmodel

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.SkillLearningRepository
import com.garfiec.librechat.core.data.repository.SkillsRepository
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.core.model.EndpointSkillLearning
import com.garfiec.librechat.core.model.EndpointSkills
import com.garfiec.librechat.core.model.Skill
import com.garfiec.librechat.core.model.skills.SkillRevisionSummary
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

class SkillLearningViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val repository = mockk<SkillLearningRepository>()
    private val detected = MutableStateFlow<DetectedBackend?>(null)
    private val config = mockk<ConfigRepository> {
        every { detectedBackend } returns detected
        every { endpointConfigs } returns MutableStateFlow(
            mapOf("agents" to EndpointConfig(skills = EndpointSkills(EndpointSkillLearning(enabled = true, maxMode = "review")))),
        )
    }
    private val skill = Skill(id = "sk1", name = "pdf", version = 4, learning = "review")
    private val agentEdit =
        SkillRevisionSummary(id = "r2", fromVersion = 3, toVersion = 4, actor = "agent", title = "Fix steps")
    private val restore = SkillRevisionSummary(id = "r1", fromVersion = 1, toVersion = 2, actor = "restore")

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `an unplaceable server without the routes hides the section after one probe`() = runTest {
        coEvery { repository.listRevisions("sk1") } returns Result.Error(ApiException(statusCode = 404, message = "Not found"))
        val vm = SkillLearningViewModel(mockk<SkillsRepository>(), repository, config, "sk1")

        vm.bind(skill, isOwner = true)
        advanceUntilIdle()
        vm.bind(skill.copy(version = 5), isOwner = true)
        advanceUntilIdle()

        assertThat(vm.uiState.value.available).isFalse()
        coVerify(exactly = 1) { repository.listRevisions("sk1") }
    }

    @Test
    fun `the author sees the history, with Undo on the edit that made the skill as it stands`() = runTest {
        detected.value = DetectedBackend("0.8.10-rc1", BackendBuildClass.RC)
        coEvery { repository.listRevisions("sk1") } returns Result.Success(listOf(agentEdit, restore))
        coEvery { repository.listSuggestions("sk1") } returns Result.Success(emptyList())
        val vm = SkillLearningViewModel(mockk<SkillsRepository>(), repository, config, "sk1")

        vm.bind(skill, isOwner = true)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertThat(state.available).isTrue()
        assertThat(state.modeOffered).isTrue()
        assertThat(state.mode).isEqualTo("review")
        assertThat(state.revisions.map { it.undoable }).containsExactly(true, false).inOrder()
        assertThat(state.revisions.first().title).isEqualTo("Fix steps")
    }

    @Test
    fun `Undo guards on the version the edit produced, and the page reloads the skill`() = runTest {
        detected.value = DetectedBackend("0.8.10-rc1", BackendBuildClass.RC)
        coEvery { repository.listRevisions("sk1") } returns Result.Success(listOf(agentEdit))
        coEvery { repository.listSuggestions("sk1") } returns Result.Success(emptyList())
        coEvery { repository.restoreRevision("sk1", "r2", 4) } returns Result.Success(skill.copy(version = 5))
        val vm = SkillLearningViewModel(mockk<SkillsRepository>(), repository, config, "sk1")
        vm.bind(skill, isOwner = true)
        advanceUntilIdle()

        vm.restore(vm.uiState.value.revisions.single())
        advanceUntilIdle()

        assertThat(vm.uiState.value.notice).isEqualTo(SkillLearningNotice.UNDONE)
        coVerify { repository.restoreRevision("sk1", "r2", 4) }
    }

    @Test
    fun `someone other than the author is offered nothing`() = runTest {
        detected.value = DetectedBackend("0.8.10-rc1", BackendBuildClass.RC)
        val vm = SkillLearningViewModel(mockk<SkillsRepository>(), repository, config, "sk1")

        vm.bind(skill, isOwner = false)
        advanceUntilIdle()

        assertThat(vm.uiState.value.available).isFalse()
        coVerify(exactly = 0) { repository.listRevisions(any()) }
    }
}
