package com.garfiec.librechat.feature.settings.viewmodel

import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.InsightsRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.core.model.User
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.insights.InsightsScope
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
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

class AccountInsightsRowTest {

    private val testDispatcher = StandardTestDispatcher()
    private val userRepository = mockk<UserRepository>(relaxed = true)
    private val configRepository = mockk<ConfigRepository>(relaxed = true)
    private val scopes = MutableStateFlow<List<String>>(emptyList())
    private val insightsRepository = mockk<InsightsRepository> {
        every { offered(any()) } answers { MutableStateFlow(firstArg()) }
        every { scopes } returns this@AccountInsightsRowTest.scopes
        coEvery { loadScopes() } answers {
            this@AccountInsightsRowTest.scopes.value = listOf(InsightsScope.ALL)
            Result.Success(listOf(InsightsScope.ALL))
        }
    }

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { configRepository.startupConfig } returns MutableStateFlow<StartupConfig?>(StartupConfig())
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
        insightsRepository = insightsRepository,
        artifactDrafts = mockk(relaxed = true),
        ioDispatcher = testDispatcher,
    )

    @Test
    fun `it shows once the server grants a scope`() = runTest {
        coEvery { userRepository.getUser() } returns Result.Success(User(email = "maya@example.com", role = "ADMIN"))
        val viewModel = createViewModel()
        assertThat(viewModel.uiState.value.showInsights).isFalse()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.showInsights).isTrue()
    }

    @Test
    fun `access is not asked for where insights are not offered`() = runTest {
        coEvery { userRepository.getUser() } returns Result.Success(User(email = "maya@example.com", role = "USER"))
        val viewModel = createViewModel()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.showInsights).isFalse()
        coVerify(exactly = 0) { insightsRepository.loadScopes() }
    }
}
