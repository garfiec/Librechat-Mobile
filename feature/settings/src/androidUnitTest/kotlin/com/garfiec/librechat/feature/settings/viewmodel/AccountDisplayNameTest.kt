package com.garfiec.librechat.feature.settings.viewmodel

import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.core.model.User
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.feature.settings.viewmodel.delegate.DisplayNameError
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

/** The Account tab's Display name row and its edit dialog (`PATCH /api/user/name`). */
class AccountDisplayNameTest {

    private val testDispatcher = StandardTestDispatcher()
    private val userRepository = mockk<UserRepository>(relaxed = true)
    private val configRepository = mockk<ConfigRepository>(relaxed = true)
    private val startupConfig = MutableStateFlow<StartupConfig?>(StartupConfig(allowNameChange = true))

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        coEvery { userRepository.getUser() } returns Result.Success(User(name = "Maya Chen", email = "maya@example.com"))
        every { configRepository.startupConfig } returns startupConfig
        every { configRepository.endpointConfigs } returns MutableStateFlow<Map<String, EndpointConfig>>(emptyMap())
        every { configRepository.detectedBackend } returns MutableStateFlow<DetectedBackend?>(null)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel() = AccountSettingsViewModel(
        userRepository = userRepository,
        authRepository = mockk(relaxed = true),
        balanceRepository = mockk(relaxed = true),
        contentReader = mockk(relaxed = true),
        avatarImagePreparer = { null },
        configRepository = configRepository,
        serverDataStore = mockk<ServerDataStore> {
            every { currentUrlFlow } returns MutableStateFlow("https://chat.example.com")
        },
        keyRepository = mockk(relaxed = true),
        roleRepository = mockk<RoleRepository> {
            every { userPermissions } returns MutableStateFlow<UserRolePermissions?>(null)
        },
        passkeyRepository = mockk(relaxed = true),
        insightsRepository = mockk(relaxed = true),
        artifactDrafts = mockk(relaxed = true),
        ioDispatcher = testDispatcher,
    )

    private fun refusal(status: Int) = Result.Error(
        exception = ApiException(statusCode = status, message = "refused", body = ""),
        message = "refused",
    )

    @Test
    fun `the row follows the server's allowNameChange`() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.canChangeName).isTrue()

        startupConfig.value = StartupConfig()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.canChangeName).isFalse()
    }

    @Test
    fun `save sends the trimmed name and shows the stored one`() = runTest {
        coEvery { userRepository.updateDisplayName("Maya Ortiz") } returns Result.Success("Maya Ortiz")
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.openDisplayName()
        viewModel.onDisplayNameDraft("  Maya Ortiz ")
        viewModel.saveDisplayName()
        advanceUntilIdle()

        coVerify(exactly = 1) { userRepository.updateDisplayName("Maya Ortiz") }
        assertThat(viewModel.uiState.value.displayNameEdit).isNull()
        assertThat(viewModel.uiState.value.user?.name).isEqualTo("Maya Ortiz")
    }

    @Test
    fun `an unchanged or invalid draft is never sent`() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.openDisplayName()
        viewModel.saveDisplayName()
        viewModel.onDisplayNameDraft("Maya <3")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.displayNameEdit?.showsInvalid).isTrue()
        viewModel.saveDisplayName()
        advanceUntilIdle()

        coVerify(exactly = 0) { userRepository.updateDisplayName(any()) }
    }

    @Test
    fun `each refusal status is named inside the dialog`() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()
        val cases = mapOf(
            400 to DisplayNameError.Invalid,
            403 to DisplayNameError.NotAllowed,
            404 to DisplayNameError.AccountGone,
            500 to DisplayNameError.Unknown,
        )
        cases.forEach { (status, expected) ->
            coEvery { userRepository.updateDisplayName(any()) } returns refusal(status)
            viewModel.openDisplayName()
            viewModel.onDisplayNameDraft("Maya $status")
            viewModel.saveDisplayName()
            advanceUntilIdle()
            val edit = viewModel.uiState.value.displayNameEdit
            assertThat(edit?.error).isEqualTo(expected)
            assertThat(edit?.isSaving).isFalse()
            viewModel.dismissDisplayName()
        }
        assertThat(viewModel.uiState.value.user?.name).isEqualTo("Maya Chen")
    }
}
