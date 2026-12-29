package com.garfiec.librechat.feature.conversations.drawer

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.network.ConnectivityObserver
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.DrawerPinsStore
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.data.repository.AllProjects
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.data.repository.EventWatchRepository
import com.garfiec.librechat.core.data.repository.ProjectRepository
import com.garfiec.librechat.core.data.repository.PullRequestRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.ScheduleRepository
import com.garfiec.librechat.core.data.repository.TagRepository
import com.garfiec.librechat.core.model.ChatProject
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DrawerProjectReorderTest {

    private val testDispatcher = StandardTestDispatcher()
    private val projectRepository = mockk<ProjectRepository>(relaxed = true)
    private val conversationRepository = mockk<ConversationRepository>(relaxed = true)
    private val account = AccountId("srv:user")
    private val accountProvider = InMemoryActiveAccountProvider(AccountState.Resolved(account))

    private fun project(id: String) = ChatProject(id = id, name = id)

    private fun all(vararg ids: String, complete: Boolean = true) =
        Result.Success(AllProjects(ids.map(::project), isComplete = complete))

    private fun viewModel(
        version: String? = null,
        role: UserRolePermissions? = null,
    ): DrawerViewModel {
        val roles = mockk<RoleRepository>(relaxed = true) {
            every { userPermissions } returns MutableStateFlow(role)
        }
        val tags = mockk<TagRepository>(relaxed = true)
        val config = mockk<ConfigRepository>(relaxed = true) {
            every { detectedBackend } returns MutableStateFlow(null)
            every { detectedBackendVersion } returns MutableStateFlow(version)
            every { endpointConfigs } returns MutableStateFlow(emptyMap())
            every { startupConfig } returns MutableStateFlow(null)
            every { serverUrl } returns flowOf("https://srv")
        }
        return DrawerViewModel(
            conversationRepository = conversationRepository,
            roleRepository = roles,
            tagRepository = tags,
            projectRepository = projectRepository,
            configRepository = config,
            shareLinkControllerFactory = mockk(relaxed = true),
            conversationExporter = mockk(relaxed = true),
            activeAccountProvider = accountProvider,
            preferences = DrawerPreferences(
                settings = mockk<SettingsDataStore>(relaxed = true) {
                    every { drawerLibraryTab } returns flowOf(null)
                },
                pins = mockk<DrawerPinsStore> { every { pinned } returns MutableStateFlow(emptyList()) },
            ),
            chatRepository = mockk(relaxed = true),
            pullRequestRepository = mockk<PullRequestRepository> {
                every { entries } returns flowOf(emptyMap())
                every { revision } returns MutableStateFlow(0L)
            },
            eventWatchRepository = mockk<EventWatchRepository> { every { watches } returns flowOf(emptyMap()) },
            messageRepository = mockk(relaxed = true),
            agentRepository = mockk(relaxed = true),
            search = mockk(relaxed = true),
            chatFilters = ChatFilterStore(
                conversationRepository, tags, config, roles,
                mockk<ConnectivityObserver> { every { isConnected } returns flowOf(true) },
            ),
            savedStateHandle = SavedStateHandle(),
            scheduleRepository = mockk<ScheduleRepository> { every { attentionCount } returns flowOf(0) },
        )
    }

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { projectRepository.revision } returns MutableStateFlow(0L)
        coEvery { projectRepository.listAllProjectsInCustomOrder(any()) } returns all("a", "b", "c")
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // The drawer runs polling loops in viewModelScope, so the scheduler is never idle: the scope is
    // cancelled at the end, or runTest waits on it for ever.
    private fun drawerTest(body: suspend TestScope.(DrawerViewModel) -> Unit) = runTest(testDispatcher) {
        val vm = viewModel()
        try {
            body(vm)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `a drop shows at once and is saved`() = drawerTest { vm ->
        vm.loadProjects()
        runCurrent()

        vm.reorderProjects(listOf("c", "a", "b"))

        assertThat(vm.projects.value.map { it.id }).containsExactly("c", "a", "b").inOrder()
        runCurrent()
        coVerify { projectRepository.saveProjectOrder(account, listOf("c", "a", "b")) }
    }

    @Test
    fun `a project the drag never saw keeps its place at the end`() = drawerTest { vm ->
        vm.loadProjects()
        runCurrent()

        vm.reorderProjects(listOf("b", "a"))
        runCurrent()

        assertThat(vm.projects.value.map { it.id }).containsExactly("b", "a", "c").inOrder()
        coVerify { projectRepository.saveProjectOrder(account, listOf("b", "a", "c")) }
    }

    @Test
    fun `a load in flight during a drop is rerun after the save, not landed over it`() = drawerTest { vm ->
        vm.loadProjects()
        runCurrent()
        val stale = CompletableDeferred<Result<AllProjects>>()
        coEvery { projectRepository.listAllProjectsInCustomOrder(any()) } coAnswers { stale.await() }
        vm.loadProjects()
        runCurrent()

        vm.reorderProjects(listOf("c", "b", "a"))
        coEvery { projectRepository.listAllProjectsInCustomOrder(any()) } returns all("c", "b", "a")
        stale.complete(all("a", "b", "c"))
        runCurrent()

        assertThat(vm.projects.value.map { it.id }).containsExactly("c", "b", "a").inOrder()
    }

    @Test
    fun `a save queued behind another goes to the account the drop was made on`() = drawerTest { vm ->
        vm.loadProjects()
        runCurrent()
        val firstSave = CompletableDeferred<Unit>()
        coEvery { projectRepository.saveProjectOrder(account, listOf("b", "a", "c")) } coAnswers { firstSave.await() }
        vm.reorderProjects(listOf("b", "a", "c"))
        runCurrent()

        vm.reorderProjects(listOf("c", "b", "a"))
        accountProvider.set(AccountId("srv:other"))
        firstSave.complete(Unit)
        runCurrent()

        coVerify(exactly = 0) { projectRepository.saveProjectOrder(AccountId("srv:other"), any()) }
    }

    @Test
    fun `a failed projects load says so until one lands`() = drawerTest { vm ->
        coEvery { projectRepository.listAllProjectsInCustomOrder(any()) } returns Result.Error(message = "offline")
        vm.loadProjects()
        runCurrent()

        assertThat(vm.projectsLoadFailed.value).isTrue()

        coEvery { projectRepository.listAllProjectsInCustomOrder(any()) } returns all("a")
        vm.loadProjects()
        runCurrent()

        assertThat(vm.projectsLoadFailed.value).isFalse()
    }

    @Test
    fun `an open folder whose chats fail to load says so, not empty`() = drawerTest { vm ->
        coEvery { conversationRepository.getConversationsForProject("a", any(), any(), any(), any()) } returns
            Result.Error(message = "offline")
        backgroundScope.launch { vm.inlineProjectChats.collect {} }

        vm.toggleProjectExpanded("a")
        runCurrent()

        assertThat(vm.inlineProjectChats.value.loadFailed).isTrue()
        assertThat(vm.inlineProjectChats.value.isLoading).isFalse()
    }

    @Test
    fun `a role without PROJECTS USE asks for no projects`() = runTest(testDispatcher) {
        val denied = UserRolePermissions(name = "USER", permissions = mapOf("PROJECTS" to mapOf("USE" to false)))
        val vm = viewModel(version = "0.8.9", role = denied)
        try {
            runCurrent()
            coVerify(exactly = 0) { projectRepository.listAllProjectsInCustomOrder(any()) }
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `PROJECTS USE without CREATE still lists projects`() = runTest(testDispatcher) {
        val useOnly =
            UserRolePermissions(name = "USER", permissions = mapOf("PROJECTS" to mapOf("USE" to true, "CREATE" to false)))
        val vm = viewModel(version = "0.8.9", role = useOnly)
        try {
            runCurrent()
            coVerify { projectRepository.listAllProjectsInCustomOrder(any()) }
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
