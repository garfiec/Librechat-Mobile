package com.garfiec.librechat.feature.settings.viewmodel

import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.CodeEnvironmentRepository
import com.garfiec.librechat.core.data.repository.CodeMachinesRepository
import com.garfiec.librechat.core.data.repository.CodePairingOutcome
import com.garfiec.librechat.core.data.repository.CodeSetupError
import com.garfiec.librechat.core.data.repository.CodeSetupOutcome
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.core.model.User
import com.garfiec.librechat.core.model.UserPersonalization
import com.garfiec.librechat.core.model.code.CodeControlPlane
import com.garfiec.librechat.core.model.code.CodeEnvironmentConfigSchema
import com.garfiec.librechat.core.model.code.CodeEnvironmentPairingResponse
import com.garfiec.librechat.core.model.code.CodeEnvironmentPermissionField
import com.garfiec.librechat.core.model.code.CodeEnvironmentPermissionSettings
import com.garfiec.librechat.core.model.code.CodeEnvironmentPermissionsSchema
import com.garfiec.librechat.core.model.code.CodeEnvironmentStatus
import com.garfiec.librechat.core.model.code.CodeEnvironmentSummary
import com.garfiec.librechat.core.model.code.CodeEnvironmentUserSettings
import com.garfiec.librechat.core.model.code.CodeEnvironmentsResponse
import com.garfiec.librechat.core.model.code.CodeSetupAttempt
import com.garfiec.librechat.core.model.code.CodeWorkerPairing
import com.garfiec.librechat.core.model.code.CodeWorkerShell
import com.garfiec.librechat.core.model.code.StatefulCodeSessionsConfig
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Instant

class CodeExecutionViewModelTest {
    private val machines = mockk<CodeMachinesRepository>()
    private val environments = mockk<CodeEnvironmentRepository>()
    private val users = mockk<UserRepository>()
    private val config = mockk<ConfigRepository> {
        every { endpointConfigs } returns MutableStateFlow(
            mapOf(
                "agents" to EndpointConfig(
                    statefulCodeSessions = StatefulCodeSessionsConfig(allowedEnvironments = listOf("user", "conversation")),
                ),
            ),
        )
    }
    private val vm = CodeEnvironmentSummary(
        id = "code-1",
        name = "Dev VM",
        type = "attached",
        canEdit = true,
        canDelete = true,
        configSchema = CodeEnvironmentConfigSchema(
            permissions = CodeEnvironmentPermissionsSchema(
                fileWrite = CodeEnvironmentPermissionField(listOf("allow", "ask"), default = "ask"),
            ),
        ),
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        coEvery { machines.list() } returns Result.Success(
            CodeEnvironmentsResponse(listOf(vm), listOf(CodeControlPlane("plane", "Main"))),
        )
        coEvery { environments.status(any()) } returns Result.Success(
            CodeEnvironmentStatus("code-1", "ready", sandboxProfile = "native", runtimes = listOf("python")),
        )
        coEvery { users.getUser() } returns Result.Success(
            User(email = "m@x.dev", personalization = UserPersonalization(statefulCodeEnvironment = "agent-user")),
        )
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = CodeExecutionViewModel(machines, environments, users, config)

    @Test
    fun `machines show their status and the permissions they offer`() = runTest {
        val state = viewModel().uiState.value
        val row = state.machines.single()
        assertThat(row.status).isEqualTo(CodeMachineStatusLabel.READY)
        assertThat(row.detail).isEqualTo("native · python")
        assertThat(row.permissions.single().options).containsExactly("allow", "ask").inOrder()
        assertThat(state.pairPlaneId).isEqualTo("plane")
    }

    @Test
    fun `a saved scope the deployment no longer allows is listed but disabled`() = runTest {
        val scope = viewModel().uiState.value.scope!!
        assertThat(scope.selected).isEqualTo("agent-user")
        assertThat(scope.disallowed).isEqualTo("agent-user")
        assertThat(scope.options).containsExactly("user", "conversation", "agent-user").inOrder()
    }

    @Test
    fun `a refused scope goes back to the saved one`() = runTest {
        coEvery { users.setStatefulCodeEnvironment("conversation") } returns Result.Error()
        val model = viewModel()
        model.selectScope("conversation")
        assertThat(model.uiState.value.scope!!.selected).isEqualTo("agent-user")
    }

    @Test
    fun `an unread saved scope is not shown as the default`() = runTest {
        coEvery { users.getUser() } returns Result.Error(message = "offline")
        val model = viewModel()
        assertThat(model.uiState.value.scope).isNull()
        assertThat(model.uiState.value.scopeLoadFailed).isTrue()

        coEvery { users.getUser() } returns Result.Success(
            User(email = "m@x.dev", personalization = UserPersonalization(statefulCodeEnvironment = "conversation")),
        )
        model.loadScope()
        assertThat(model.uiState.value.scopeLoadFailed).isFalse()
        assertThat(model.uiState.value.scope!!.selected).isEqualTo("conversation")
    }

    @Test
    fun `a failed reload after a removal says so and keeps the rows`() = runTest {
        coEvery { machines.remove("code-1") } returns null
        val model = viewModel()
        coEvery { machines.list() } returns Result.Error(message = "offline")
        model.requestRemoval("code-1")
        model.confirmRemoval()
        assertThat(model.uiState.value.loadFailed).isTrue()
        assertThat(model.uiState.value.machines).hasSize(1)
    }

    @Test
    fun `returning to the page lists a machine added meanwhile`() = runTest {
        val model = viewModel()
        model.refreshOnReturn()
        coVerify(exactly = 1) { machines.list() }

        coEvery { machines.list() } returns Result.Success(
            CodeEnvironmentsResponse(listOf(vm, vm.copy(id = "code-2", name = "Build box")), listOf(CodeControlPlane("plane", "Main"))),
        )
        model.refreshOnReturn()
        assertThat(model.uiState.value.machines.map { it.name }).containsExactly("Dev VM", "Build box").inOrder()
        coVerify(exactly = 2) { machines.list() }
    }

    @Test
    fun `a computer being set up is looked for every five seconds, without re-reading known statuses`() = runTest {
        val planes = listOf(CodeControlPlane("plane", "Main"))
        coEvery { machines.list() } returns Result.Success(CodeEnvironmentsResponse(listOf(vm), planes, "https://chat.example.com"))
        val model = viewModel()
        assertThat(model.uiState.value.setupCommand)
            .isEqualTo("npm install -g @librechat/code\nlc-code setup https://chat.example.com")

        model.startPolling()
        coEvery { machines.list() } returns Result.Success(
            CodeEnvironmentsResponse(listOf(vm, vm.copy(id = "code-2", name = "Laptop")), planes, "https://chat.example.com"),
        )
        advanceTimeBy(5_001)
        assertThat(model.uiState.value.machines.map { it.name }).containsExactly("Dev VM", "Laptop").inOrder()
        coVerify(exactly = 1) { environments.status("code-1") }
        coVerify(exactly = 1) { environments.status("code-2") }

        model.stopPolling()
        advanceTimeBy(20_000)
        coVerify(exactly = 2) { machines.list() }
        model.viewModelScope.cancel()
    }

    @Test
    fun `a server without a setup address offers only pairing and its list is not polled`() = runTest {
        val model = viewModel()
        assertThat(model.uiState.value.setupCommand).isNull()
        model.startPolling()
        advanceTimeBy(20_001)
        coVerify(exactly = 1) { machines.list() }
        model.viewModelScope.cancel()
    }

    @Test
    fun `a return reload never swaps the pairing form for a spinner or an error`() = runTest {
        coEvery { machines.list() } returns Result.Success(
            CodeEnvironmentsResponse(emptyList(), listOf(CodeControlPlane("plane", "Main"))),
        )
        val model = viewModel()
        model.refreshOnReturn()
        val reload = CompletableDeferred<Result<CodeEnvironmentsResponse>>()
        coEvery { machines.list() } coAnswers { reload.await() }

        model.refreshOnReturn()
        assertThat(model.uiState.value.loading).isFalse()
        reload.complete(Result.Error(message = "offline"))
        assertThat(model.uiState.value.loadFailed).isFalse()
    }

    @Test
    fun `a second machine's permission saves while the first is still saving`() = runTest {
        coEvery { machines.list() } returns Result.Success(
            CodeEnvironmentsResponse(listOf(vm, vm.copy(id = "code-2", name = "Build box")), emptyList()),
        )
        val first = CompletableDeferred<Boolean>()
        coEvery { machines.updatePermissions("code-1", any()) } coAnswers { first.await() }
        coEvery { machines.updatePermissions("code-2", any()) } returns true
        val model = viewModel()

        model.setPermission("code-1", CodePermissionCategory.FILE_WRITE, "allow")
        model.setPermission("code-2", CodePermissionCategory.FILE_WRITE, "ask")
        model.setPermission("code-1", CodePermissionCategory.FILE_WRITE, "ask")

        coVerify {
            machines.updatePermissions(
                "code-2",
                CodeEnvironmentUserSettings(CodeEnvironmentPermissionSettings(fileWrite = "ask")),
            )
        }
        coVerify(exactly = 1) { machines.updatePermissions("code-1", any()) }
        assertThat(model.uiState.value.savingPermissionIds).containsExactly("code-1")
        first.complete(true)
        assertThat(model.uiState.value.savingPermissionIds).isEmpty()
    }

    @Test
    fun `pairing shows the one-time command for the chosen shell`() = runTest {
        coEvery { machines.pair("Dev VM", "plane") } returns CodePairingOutcome.Paired(
            CodeEnvironmentPairingResponse(
                pairing = CodeWorkerPairing("code-2", "c0de", "2999-01-01T00:00:00.000Z", "https://code.example.com"),
            ),
        )
        val model = viewModel()
        model.setPairName("Dev VM")
        model.pair()
        assertThat(model.uiState.value.pairingCommand!!.command).startsWith("librechat-code pair 'https://code.example.com'")
        model.selectShell(CodeWorkerShell.POWERSHELL)
        assertThat(model.uiState.value.pairingCommand!!.command).contains("\$env:LIBRECHAT_CODE_WORKER_ID")
    }

    @Test
    fun `a setup link opens its attempt and anything else is flagged`() = runTest {
        val model = viewModel()
        model.setSetupLink("https://chat.example.com/nope")
        model.openSetupLink()
        assertThat(model.uiState.value.setupLinkInvalid).isTrue()
    }

    @Test
    fun `the setup page offers approve only for a pending attempt with one of its planes picked`() = runTest {
        val id = "D".repeat(43)
        coEvery { machines.setupAttempt(id) } returns CodeSetupOutcome.Attempt(
            CodeSetupAttempt(
                attemptId = id,
                status = "pending",
                expiresAt = "2999-01-01T00:00:00.000Z",
                machineName = "laptop",
                controlPlanes = listOf(CodeControlPlane("plane", "Main"), CodeControlPlane("other", "Other")),
            ),
        )
        coEvery { machines.approveSetup(id, "plane") } returns CodeSetupOutcome.Attempt(
            CodeSetupAttempt(attemptId = id, status = "approved", controlPlaneId = "plane"),
        )
        val setup = CodeSetupViewModel(id, machines, users)
        assertThat(setup.uiState.value.status).isEqualTo(CodeSetupStatusText.PENDING)
        assertThat(setup.uiState.value.canApprove).isFalse()
        setup.selectPlane("plane")
        assertThat(setup.uiState.value.canApprove).isTrue()
        setup.approve()
        assertThat(setup.uiState.value.status).isEqualTo(CodeSetupStatusText.APPROVED)
        assertThat(setup.uiState.value.decisionOpen).isFalse()
        // The page polls while approved; end it so the poll doesn't outlive the test.
        setup.viewModelScope.cancel()
    }

    private fun pendingWith(vararg planes: CodeControlPlane) = CodeSetupOutcome.Attempt(
        CodeSetupAttempt(
            attemptId = SETUP_ID,
            status = "pending",
            expiresAt = "2999-01-01T00:00:00.000Z",
            controlPlanes = planes.toList(),
        ),
    )

    @Test
    fun `a single control plane needs no pick to approve`() = runTest {
        coEvery { machines.setupAttempt(SETUP_ID) } returns pendingWith(CodeControlPlane("plane", "Main"))
        coEvery { machines.approveSetup(SETUP_ID, "plane") } returns setupAttempt("approved")
        val setup = CodeSetupViewModel(SETUP_ID, machines, users)
        assertThat(setup.uiState.value.onlyPlane?.name).isEqualTo("Main")
        coVerify(exactly = 0) { machines.approveSetup(any(), any()) }
        setup.approve()
        coVerify(exactly = 1) { machines.approveSetup(SETUP_ID, "plane") }
        setup.viewModelScope.cancel()
    }

    @Test
    fun `a pick whose plane goes away does not move to the one left`() = runTest {
        coEvery { machines.setupAttempt(SETUP_ID) } returns
            pendingWith(CodeControlPlane("plane", "Main"), CodeControlPlane("other", "Other"))
        val setup = CodeSetupViewModel(SETUP_ID, machines, users)
        setup.selectPlane("plane")
        coEvery { machines.setupAttempt(SETUP_ID) } returns pendingWith(CodeControlPlane("other", "Other"))
        setup.load()
        assertThat(setup.uiState.value.onlyPlane).isNull()
        assertThat(setup.uiState.value.canApprove).isFalse()
        setup.selectPlane("other")
        assertThat(setup.uiState.value.canApprove).isTrue()
        setup.viewModelScope.cancel()
    }

    private fun setupAttempt(status: String, expiresAt: String = "2999-01-01T00:00:00.000Z") = CodeSetupOutcome.Attempt(
        CodeSetupAttempt(attemptId = SETUP_ID, status = status, expiresAt = expiresAt, machineName = "laptop"),
    )

    @Test
    fun `a failed poll after an attempt is shown offers Retry, and Retry resumes polling`() = runTest {
        var reads = 0
        coEvery { machines.setupAttempt(SETUP_ID) } coAnswers {
            reads++
            if (reads == 2) CodeSetupOutcome.Failed(CodeSetupError.FAILED) else setupAttempt("provisioning")
        }
        val setup = CodeSetupViewModel(SETUP_ID, machines, users)
        advanceTimeBy(2_001)
        assertThat(setup.uiState.value.loadFailed).isTrue()
        setup.load()
        assertThat(setup.uiState.value.status).isEqualTo(CodeSetupStatusText.PROVISIONING)
        assertThat(setup.uiState.value.loadFailed).isFalse()
        advanceTimeBy(2_001)
        assertThat(reads).isEqualTo(4)
        setup.viewModelScope.cancel()
    }

    @Test
    fun `an approved attempt past its deadline is re-read every two seconds`() = runTest {
        var reads = 0
        coEvery { machines.setupAttempt(SETUP_ID) } coAnswers {
            reads++
            setupAttempt(if (reads >= 6) "completed" else "approved", expiresAt = "2026-01-01T00:00:00.000Z")
        }
        val clock = object : Clock {
            override fun now() = Instant.parse("2026-01-01T00:01:00.000Z")
        }
        val setup = CodeSetupViewModel(SETUP_ID, machines, users, clock)
        assertThat(reads).isEqualTo(1)
        advanceTimeBy(2_001)
        assertThat(reads).isEqualTo(2)
        setup.viewModelScope.cancel()
    }

    @Test
    fun `a read in flight at pause completes without re-arming the poll, and resuming reads once`() = runTest {
        var reads = 0
        coEvery { machines.setupAttempt(SETUP_ID) } coAnswers {
            reads++
            if (reads == 1) delay(500)
            setupAttempt("provisioning")
        }
        val setup = CodeSetupViewModel(SETUP_ID, machines, users)
        setup.resume()
        assertThat(reads).isEqualTo(1)
        setup.pause()
        advanceTimeBy(10_000)
        assertThat(reads).isEqualTo(1)
        assertThat(setup.uiState.value.status).isEqualTo(CodeSetupStatusText.PROVISIONING)
        setup.resume()
        advanceTimeBy(501)
        assertThat(reads).isEqualTo(2)
        advanceTimeBy(2_001)
        assertThat(reads).isEqualTo(3)
        setup.viewModelScope.cancel()
    }

    @Test
    fun `pausing cancels an armed poll and a poll read in flight`() = runTest {
        var reads = 0
        coEvery { machines.setupAttempt(SETUP_ID) } coAnswers {
            reads++
            if (reads == 3) delay(500)
            setupAttempt("provisioning")
        }
        val setup = CodeSetupViewModel(SETUP_ID, machines, users)
        advanceTimeBy(1_000)
        assertThat(reads).isEqualTo(1)
        setup.pause()
        advanceTimeBy(10_000)
        assertThat(reads).isEqualTo(1)
        setup.resume()
        advanceTimeBy(1)
        assertThat(reads).isEqualTo(2)
        advanceTimeBy(2_100)
        assertThat(reads).isEqualTo(3)
        setup.pause()
        advanceTimeBy(10_000)
        assertThat(reads).isEqualTo(3)
        setup.viewModelScope.cancel()
    }

    @Test
    fun `a pending attempt is re-read once at its deadline and then shown expired`() = runTest {
        var reads = 0
        coEvery { machines.setupAttempt(SETUP_ID) } coAnswers {
            reads++
            setupAttempt("pending", expiresAt = "1970-01-01T00:00:01.000Z")
        }
        val clock = object : Clock {
            override fun now() = Instant.fromEpochMilliseconds(testScheduler.currentTime)
        }
        val setup = CodeSetupViewModel(SETUP_ID, machines, users, clock)
        assertThat(reads).isEqualTo(1)
        assertThat(setup.uiState.value.status).isEqualTo(CodeSetupStatusText.PENDING)
        assertThat(setup.uiState.value.decisionOpen).isTrue()
        advanceTimeBy(1_001)
        assertThat(reads).isEqualTo(2)
        assertThat(setup.uiState.value.status).isEqualTo(CodeSetupStatusText.EXPIRED)
        assertThat(setup.uiState.value.decisionOpen).isFalse()
        advanceTimeBy(4_000)
        assertThat(reads).isEqualTo(2)
        setup.viewModelScope.cancel()
    }

    private companion object {
        val SETUP_ID = "E".repeat(43)
    }
}
