package com.garfiec.librechat.feature.agents.marketplace

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.MarketplaceRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.model.User
import com.garfiec.librechat.core.model.marketplace.InstallListingRequest
import com.garfiec.librechat.core.model.marketplace.ListingCard
import com.garfiec.librechat.core.model.marketplace.ListingDetail
import com.garfiec.librechat.core.model.marketplace.ListingInstall
import com.garfiec.librechat.core.model.marketplace.ListingRequirement
import com.garfiec.librechat.core.model.marketplace.ListingSummary
import com.garfiec.librechat.core.model.marketplace.UninstallListingRequest
import com.garfiec.librechat.core.model.marketplace.UninstallListingResponse
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ListingDetailViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val users = mockk<UserRepository>()
    private val installs = mutableListOf<InstallListingRequest>()
    private var keys = 0
    private val repository = mockk<MarketplaceRepository>(relaxed = true) {
        every { canPublish } returns flowOf(false)
        coEvery { detail("haiku") } returns Result.Success(ListingDetail(listing = ListingSummary(id = "l1", kind = "prompt")))
        coEvery { install("l1") } returns Result.Success(
            ListingInstall(requirements = listOf(ListingRequirement(listingId = "dep", versionId = "v3", state = "ok"))),
        )
    }

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = ListingDetailViewModel(repository, users, "haiku", newKey = { "k${++keys}" })

    private fun failure(status: Int) = Result.Error(ApiException(statusCode = status, message = "failed"))

    @Test
    fun `an install retried after a 5xx keeps its key, and after a refusal gets a new one`() = runTest(dispatcher) {
        coEvery { repository.install("l1", any()) } answers {
            installs += secondArg<InstallListingRequest>()
            when (installs.size) {
                1 -> failure(502)
                2 -> failure(409)
                else -> Result.Success(ListingInstall(installed = true, state = "installed"))
            }
        }
        val vm = viewModel()
        advanceUntilIdle()
        repeat(3) {
            vm.confirm(ListingConfirm.INSTALL)
            vm.run()
            advanceUntilIdle()
        }

        assertThat(installs.map { it.idempotencyKey }).containsExactly("k1", "k1", "k2").inOrder()
        assertThat(installs.first().dependencies).containsExactly("dep", "v3")
        assertThat(vm.uiState.value.install.installed).isTrue()
    }

    @Test
    fun `uninstalling with delete copy reports a copy the server kept`() = runTest(dispatcher) {
        coEvery { repository.uninstall("l1", any()) } returns Result.Success(UninstallListingResponse(ok = true, copy = "kept"))
        val vm = viewModel()
        advanceUntilIdle()
        vm.confirm(ListingConfirm.UNINSTALL)
        vm.setDeleteCopy(true)
        vm.run()
        advanceUntilIdle()

        coVerify { repository.uninstall("l1", UninstallListingRequest(deleteCopy = true, targetId = null)) }
        assertThat(vm.uiState.value.notice).isEqualTo(ListingNotice.COPY_KEPT)
    }

    @Test
    fun `a missing listing reads as not found`() = runTest(dispatcher) {
        coEvery { repository.detail("haiku") } returns failure(404)
        val vm = viewModel()
        advanceUntilIdle()

        assertThat(vm.uiState.value.notFound).isTrue()
    }

    @Test
    fun `an agent's summary addresses the reader, and no other kind's does`() = runTest(dispatcher) {
        coEvery { users.getUser() } returns Result.Success(User(id = "u1", name = "Ana", email = "ana@example.com"))
        fun listing(kind: String) = Result.Success(
            ListingDetail(ListingSummary(id = "l1", kind = kind, card = ListingCard(summary = "Hi, {{user.name}}"))),
        )

        coEvery { repository.detail("haiku") } returns listing("agent")
        val agent = viewModel()
        advanceUntilIdle()
        assertThat(agent.uiState.value.summary).isEqualTo("Hi, Ana")

        coEvery { repository.detail("haiku") } returns listing("prompt")
        val prompt = viewModel()
        advanceUntilIdle()
        assertThat(prompt.uiState.value.summary).isEqualTo("Hi, {{user.name}}")
    }
}
