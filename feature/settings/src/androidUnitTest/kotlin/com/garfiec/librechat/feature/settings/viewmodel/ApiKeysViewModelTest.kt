package com.garfiec.librechat.feature.settings.viewmodel

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ApiKeyRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.model.ApiKey
import com.garfiec.librechat.core.model.ApiKeyAgent
import com.garfiec.librechat.core.model.ApiKeysResponse
import com.garfiec.librechat.core.model.request.CreateApiKeyRequest
import com.garfiec.librechat.core.model.schedule.ScheduleAuthorization
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentOffer
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import com.garfiec.librechat.core.model.schedule.ScheduledMcpResource
import com.garfiec.librechat.core.model.schedule.ScheduledMcpTarget
import com.garfiec.librechat.core.model.schedule.ScheduledMcpToolSelection
import com.garfiec.librechat.core.ui.grant.ConsentMessage
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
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
class ApiKeysViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val repository = mockk<ApiKeyRepository>(relaxed = true)
    private val version = MutableStateFlow<String?>(null)
    private val config = mockk<ConfigRepository> { every { detectedBackendVersion } returns version }

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `a 404 says the server has no API keys`() = runTest {
        coEvery { repository.listApiKeys() } returns
            Result.Error(exception = ApiException(statusCode = 404, message = "Not Found"), message = "Not Found")

        val viewModel = ApiKeysViewModel(repository, config)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.loadFailure).isEqualTo(ApiKeysLoadFailure.NotSupported)
        assertThat(viewModel.uiState.value.error).isNull()
    }

    @Test
    fun `any other failure keeps its message, and Retry clears it once the list loads`() = runTest {
        coEvery { repository.listApiKeys() } returns
            Result.Error(exception = ApiException(statusCode = 500, message = "Server error"), message = "Server error")

        val viewModel = ApiKeysViewModel(repository, config)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.loadFailure).isEqualTo(ApiKeysLoadFailure.Failed("Server error"))

        coEvery { repository.listApiKeys() } returns Result.Success(ApiKeysResponse())
        viewModel.loadKeys()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.loadFailure).isNull()
    }

    @Test
    fun `the page says when the server limits key runs to MCP grants`() = runTest {
        coEvery { repository.listApiKeys() } returns
            Result.Success(ApiKeysResponse(keys = listOf(ApiKey(id = "k1", name = "CI")), grants = true))

        val viewModel = ApiKeysViewModel(repository, config)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.keys.map { it.id }).containsExactly("k1")
        assertThat(viewModel.uiState.value.mcpGrantsRequired).isTrue()
    }

    private val key = ApiKey(id = "k1", name = "CI")
    private val offered = ScheduleMcpConsentView(
        state = "missing",
        targets = listOf(
            ScheduledMcpTarget(
                resource = ScheduledMcpResource(serverName = "github"),
                permittedTools = listOf(ScheduledMcpToolSelection(agentId = "agent_a", tools = listOf("search"))),
            ),
        ),
        offer = ScheduleMcpConsentOffer(digest = "d1", maxLifetimeHours = 24),
    )

    private suspend fun kotlinx.coroutines.test.TestScope.withGrantSheetOpen(): ApiKeysViewModel {
        coEvery { repository.listApiKeys() } returns Result.Success(ApiKeysResponse(keys = listOf(key), grants = true))
        coEvery { repository.listGrantAgents() } returns Result.Success(listOf(ApiKeyAgent("agent_a", "Helper"), ApiKeyAgent("agent_b")))
        coEvery { repository.getMcpGrant("k1", "agent_a") } returns Result.Success(offered)
        val viewModel = ApiKeysViewModel(repository, config)
        advanceUntilIdle()
        viewModel.openGrants(key)
        advanceUntilIdle()
        viewModel.selectGrantAgent("agent_a")
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `the grant sheet lists the agents and reads the picked agent's grant`() = runTest {
        val viewModel = withGrantSheetOpen()

        val grant = viewModel.uiState.value.grant!!
        assertThat(grant.agents?.map { it.label }).containsExactly("Helper", "agent_b").inOrder()
        assertThat(grant.consent?.view).isEqualTo(offered)
        // A key's grant starts at one hour, not the longest the operator allows.
        assertThat(grant.consent?.hoursShown).isEqualTo("1")
    }

    @Test
    fun `confirm sends the owner's choice and shows what the server then reports`() = runTest {
        val viewModel = withGrantSheetOpen()
        val sent = slot<ScheduleAuthorization>()
        val active = offered.copy(state = "active", revision = "r1")
        coEvery { repository.confirmMcpGrant("k1", "agent_a", capture(sent)) } returns Result.Success(active)
        coEvery { repository.getMcpGrant("k1", "agent_a") } returns Result.Success(active)

        viewModel.onGrantChoiceChanged(viewModel.uiState.value.grant!!.consent!!.choice!!.allowingEverything(offered))
        viewModel.confirmGrant()
        advanceUntilIdle()

        assertThat(sent.captured.allow).containsExactly("github", listOf("search"))
        assertThat(sent.captured.expectedRevision).isNull()
        val consent = viewModel.uiState.value.grant!!.consent!!
        assertThat(consent.view?.state).isEqualTo("active")
        assertThat(consent.message).isEqualTo(ConsentMessage.CONFIRMED)
    }

    @Test
    fun `a refused write keeps the server's state and says it failed`() = runTest {
        val viewModel = withGrantSheetOpen()
        coEvery { repository.confirmMcpGrant(any(), any(), any()) } returns
            Result.Error(exception = ApiException(statusCode = 409, message = "stale"), message = "stale")

        viewModel.onGrantChoiceChanged(viewModel.uiState.value.grant!!.consent!!.choice!!.allowingEverything(offered))
        viewModel.confirmGrant()
        advanceUntilIdle()

        val consent = viewModel.uiState.value.grant!!.consent!!
        assertThat(consent.view?.state).isEqualTo("missing")
        assertThat(consent.message).isEqualTo(ConsentMessage.FAILED)
        coVerify(exactly = 2) { repository.getMcpGrant("k1", "agent_a") }
    }

    @Test
    fun `revoke sends the revision shown`() = runTest {
        val viewModel = withGrantSheetOpen()
        val active = offered.copy(state = "active", revision = "r1")
        coEvery { repository.getMcpGrant("k1", "agent_a") } returns Result.Success(active)
        viewModel.loadGrant()
        advanceUntilIdle()
        coEvery { repository.revokeMcpGrant("k1", "agent_a", "r1") } returns Result.Success(Unit)

        viewModel.revokeGrant()
        advanceUntilIdle()

        coVerify { repository.revokeMcpGrant("k1", "agent_a", "r1") }
        assertThat(viewModel.uiState.value.grant!!.consent!!.message).isEqualTo(ConsentMessage.REVOKED)
    }

    @Test
    fun `grants are not offered while the server does not limit key runs`() = runTest {
        coEvery { repository.listApiKeys() } returns Result.Success(ApiKeysResponse(keys = listOf(key)))
        val viewModel = ApiKeysViewModel(repository, config)
        advanceUntilIdle()

        viewModel.openGrants(key)
        assertThat(viewModel.uiState.value.grant).isNull()
    }

    @Test
    fun `own chats only is offered and sent from the release that applies it`() = runTest {
        val viewModel = ApiKeysViewModel(repository, config)
        advanceUntilIdle()

        // Unknown and older servers would drop the field and leave the key unlimited.
        listOf(null, "0.8.9").forEach {
            version.value = it
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.canLimitToOwnChats).isFalse()
            viewModel.createKey("CI", ownChatsOnly = true)
            advanceUntilIdle()
        }
        coVerify(exactly = 2) { repository.createApiKey(CreateApiKeyRequest(name = "CI", ownChatsOnly = null)) }

        version.value = "0.9.0-rc1"
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.canLimitToOwnChats).isTrue()
        viewModel.createKey("CI", ownChatsOnly = true)
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.createApiKey(CreateApiKeyRequest(name = "CI", ownChatsOnly = true)) }
    }
}
