package com.garfiec.librechat.feature.agents.viewmodel.delegate

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.SkillsRepository
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.core.model.SkillSummary
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.core.model.response.SkillListResponse
import com.garfiec.librechat.feature.agents.viewmodel.AgentEditorStateHandle
import com.garfiec.librechat.feature.agents.viewmodel.AgentEditorUiState
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * The agent editor's skill catalog must be walked to the end, not sampled. The list it produces
 * also resolves chip names, so a saved skill sitting past page one would render as a raw id on an
 * agent the user already configured.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AgentCapabilitiesSkillPagingTest {

    private val skillsRepository = mockk<SkillsRepository>()

    private fun page(ids: List<String>, after: String?, hasMore: Boolean) = Result.Success(
        SkillListResponse(
            skills = ids.map { SkillSummary(id = it, name = "skill-$it") },
            after = after,
            hasMore = hasMore,
        ),
    )

    /** Serves each cursor its page; an unexpected cursor fails loudly rather than as an empty list. */
    private fun serving(pages: Map<String?, Result<SkillListResponse>>) {
        coEvery { skillsRepository.listSkills(any(), any(), any(), any()) } answers {
            val cursor = arg<String?>(3)
            pages[cursor] ?: error("unexpected cursor: $cursor")
        }
    }

    /**
     * Drives the delegate through its public entry point with [agentsConfig] as the agents entry,
     * runs [act] on it, and returns the editor state.
     *
     * The availability observers collect StateFlows that never complete, so the delegate gets a
     * scope of its own: on the test's own scope `runTest` fails the test over the still-live
     * collectors, and `TestScope.backgroundScope` is not drained by `advanceUntilIdle` here.
     * Sharing the scheduler is what matters; the scope is cancelled before returning.
     */
    private fun editorState(
        scope: TestScope,
        agentsConfig: EndpointConfig,
        detected: DetectedBackend? = null,
        memoriesEnabled: Boolean? = null,
        role: UserRolePermissions? = null,
        act: AgentCapabilitiesDelegate.() -> Unit = {},
    ): AgentEditorUiState {
        val flow = MutableStateFlow(AgentEditorUiState())
        val configRepository = mockk<ConfigRepository>(relaxed = true)
        every { configRepository.endpointConfigs } returns MutableStateFlow(mapOf("agents" to agentsConfig))
        every { configRepository.detectedBackendVersion } returns MutableStateFlow(null)
        every { configRepository.detectedBackend } returns MutableStateFlow(detected)
        // Every StateFlow the delegate collects has to be stubbed, not left relaxed: `collect`
        // returns `Nothing` there, which a relaxed mock cannot produce, so it throws — and the
        // delegate's scope is not supervised, so that one failure cancels the skills walk too.
        every { configRepository.startupConfig } returns MutableStateFlow(null)
        val roleRepository = mockk<RoleRepository>(relaxed = true)
        every { roleRepository.userPermissions } returns MutableStateFlow(role)

        val delegateScope = CoroutineScope(StandardTestDispatcher(scope.testScheduler))
        val delegate = AgentCapabilitiesDelegate(
            stateHandle = AgentEditorStateHandle(flow, delegateScope),
            configRepository = configRepository,
            roleRepository = roleRepository,
            skillsRepository = skillsRepository,
            memoryRepository = mockk(relaxed = true) { every { this@mockk.memoriesEnabled } returns MutableStateFlow(memoriesEnabled) },
        )
        delegate.observeAvailability()
        scope.advanceUntilIdle()
        delegate.act()
        delegateScope.cancel()
        return flow.value
    }

    private fun loadedSkillIds(scope: TestScope): List<String> =
        editorState(scope, EndpointConfig(capabilities = listOf("skills"))).availableSkills.map { it.id }

    private fun subagentsConfig(maxSubagents: Int?) =
        EndpointConfig(capabilities = listOf("subagents"), maxSubagents = maxSubagents)

    @Test
    fun `stops adding subagents at the server's lowered cap`() = runTest(StandardTestDispatcher()) {
        val state = editorState(this, subagentsConfig(maxSubagents = 2)) {
            listOf("a", "b", "c").forEach(::addSubagent)
        }

        assertThat(state.maxSubagents).isEqualTo(2)
        assertThat(state.selectedSubagentIds).containsExactly("a", "b").inOrder()
    }

    @Test
    fun `allows subagents up to the server's raised cap`() = runTest(StandardTestDispatcher()) {
        val state = editorState(this, subagentsConfig(maxSubagents = 12)) {
            (1..11).forEach { addSubagent("agent-$it") }
        }

        assertThat(state.selectedSubagentIds).hasSize(11)
    }

    @Test
    fun `falls back to ten when the server sends no cap`() = runTest(StandardTestDispatcher()) {
        val state = editorState(this, subagentsConfig(maxSubagents = null)) {
            (1..11).forEach { addSubagent("agent-$it") }
        }

        assertThat(state.selectedSubagentIds).hasSize(10)
    }

    @Test
    fun `walks the cursor to the end of the catalog`() = runTest(StandardTestDispatcher()) {
        serving(
            mapOf(
                null to page(listOf("a", "b"), after = "cur-1", hasMore = true),
                "cur-1" to page(listOf("c", "d"), after = "cur-2", hasMore = true),
                "cur-2" to page(listOf("e"), after = null, hasMore = false),
            ),
        )

        assertThat(loadedSkillIds(this)).containsExactly("a", "b", "c", "d", "e").inOrder()
    }

    @Test
    fun `collapses ids repeated across overlapping pages`() = runTest(StandardTestDispatcher()) {
        serving(
            mapOf(
                null to page(listOf("a", "b"), after = "cur-1", hasMore = true),
                "cur-1" to page(listOf("b", "c"), after = null, hasMore = false),
            ),
        )

        assertThat(loadedSkillIds(this)).containsExactly("a", "b", "c").inOrder()
    }

    /**
     * A server that reports `has_more` while handing back the cursor it was given would loop
     * forever without the guard; the walk must stop and keep what it has.
     */
    @Test
    fun `stops on a cursor that does not advance`() = runTest(StandardTestDispatcher()) {
        serving(mapOf(null to page(listOf("a"), after = null, hasMore = true)))

        assertThat(loadedSkillIds(this)).containsExactly("a")
    }

    /**
     * A page that fails mid-walk keeps the earlier pages — a partial catalog resolves more chip
     * names than none.
     */
    @Test
    fun `keeps the pages that landed when a later page fails`() = runTest(StandardTestDispatcher()) {
        serving(
            mapOf(
                null to page(listOf("a", "b"), after = "cur-1", hasMore = true),
                "cur-1" to Result.Error(RuntimeException("boom"), "boom"),
            ),
        )

        assertThat(loadedSkillIds(this)).containsExactly("a", "b").inOrder()
    }

    @Test
    fun `the memory choice needs the release, the capability, the role's write set and the user's consent`() =
        runTest(StandardTestDispatcher()) {
            val rc1 = DetectedBackend("0.9.0-rc1")
            val memory = EndpointConfig(capabilities = listOf("memory"))
            val readOnlyRole = UserRolePermissions("USER", permissions = mapOf("MEMORIES" to mapOf("UPDATE" to false)))

            assertThat(editorState(this, memory, rc1).isMemoryOffered).isTrue()
            assertThat(editorState(this, memory, DetectedBackend("0.8.9")).isMemoryOffered).isFalse()
            assertThat(editorState(this, memory).isMemoryOffered).isFalse()
            val dayBefore = DetectedBackend("0.8.9", BackendBuildClass.DEV, commitDate = "2026-12-24")
            assertThat(editorState(this, memory, dayBefore).isMemoryOffered).isFalse()
            assertThat(editorState(this, memory, dayBefore.copy(commitDate = "2026-12-25")).isMemoryOffered).isTrue()
            assertThat(editorState(this, EndpointConfig(capabilities = listOf("tools")), rc1).isMemoryOffered).isFalse()
            assertThat(editorState(this, memory, rc1, role = readOnlyRole).isMemoryOffered).isFalse()
            assertThat(editorState(this, memory, rc1, memoriesEnabled = false).isMemoryOffered).isFalse()
        }

    @Test
    fun `the artifact library needs its capability and the role's grant`() = runTest(StandardTestDispatcher()) {
        coEvery { skillsRepository.listSkills(any(), any(), any(), any()) } returns Result.Error(message = "unused")
        val library = EndpointConfig(capabilities = listOf("artifact_tools"))
        val denied = UserRolePermissions("USER", permissions = mapOf("ARTIFACTS" to mapOf("USE" to false)))

        assertThat(editorState(this, library).isArtifactLibraryOffered).isTrue()
        assertThat(editorState(this, library, role = denied).isArtifactLibraryOffered).isFalse()
        assertThat(editorState(this, EndpointConfig(capabilities = listOf("artifacts"))).isArtifactLibraryOffered).isFalse()
        assertThat(editorState(this, EndpointConfig()).isArtifactLibraryOffered).isFalse()
    }
}
