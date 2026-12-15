package com.garfiec.librechat.core.data.util

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.lifecycle.ForegroundSignal
import com.garfiec.librechat.core.common.network.ConnectivityObserver
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.BalanceStatus
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.core.network.client.PermissionDeniedSignal
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ForegroundRoleRefreshTest {

    private val roleRepository = mockk<RoleRepository> {
        coEvery { fetchUserRole() } returns Result.Error(message = "x")
    }
    private val balanceStatus = mockk<BalanceStatus>(relaxed = true)
    private val denials = PermissionDeniedSignal()
    private val foreground = ForegroundSignal()
    private val online = MutableStateFlow(true)
    private val connectivity = object : ConnectivityObserver {
        override val isConnected: StateFlow<Boolean> = online
    }
    private val accounts = InMemoryActiveAccountProvider(AccountState.Resolved(AccountId("srv:user")))
    private var clock = 0L

    private fun TestScope.start() = ForegroundRoleRefresh(
        roleRepository = roleRepository,
        balanceStatus = balanceStatus,
        foregroundSignal = foreground,
        connectivityObserver = connectivity,
        permissionDeniedSignal = denials,
        activeAccountProvider = accounts,
        appScope = backgroundScope,
        now = { clock },
    )

    private fun resume() {
        foreground.set(false)
        foreground.set(true)
    }

    @Test
    fun `a resume re-reads the role, at most once a minute`() = runTest(UnconfinedTestDispatcher()) {
        start()
        foreground.set(true)
        coVerify(exactly = 0) { roleRepository.fetchUserRole() }

        clock += ForegroundRoleRefresh.MIN_INTERVAL_MILLIS
        resume()
        coVerify(exactly = 1) { roleRepository.fetchUserRole() }

        clock += 1_000
        resume()
        coVerify(exactly = 1) { roleRepository.fetchUserRole() }
    }

    @Test
    fun `the network coming back while on screen re-reads it too`() = runTest(UnconfinedTestDispatcher()) {
        start()
        foreground.set(true)
        online.value = false
        clock += ForegroundRoleRefresh.MIN_INTERVAL_MILLIS

        online.value = true

        coVerify(exactly = 1) { roleRepository.fetchUserRole() }
    }

    @Test
    fun `a resume re-reads the balance with the role`() = runTest(UnconfinedTestDispatcher()) {
        start()
        foreground.set(true)
        clock += ForegroundRoleRefresh.MIN_INTERVAL_MILLIS
        resume()

        coVerify(exactly = 1) { balanceStatus.refresh(any()) }
    }

    @Test
    fun `a slow refresh on return raises the reconnecting banner until it ends`() = runTest(UnconfinedTestDispatcher()) {
        val answer = CompletableDeferred<Result<UserRolePermissions>>()
        coEvery { roleRepository.fetchUserRole() } coAnswers { answer.await() }
        val refresh = start()
        foreground.set(true)
        clock += ForegroundRoleRefresh.MIN_INTERVAL_MILLIS
        resume()

        assertThat(refresh.reconnecting.value).isFalse()
        advanceTimeBy(ForegroundRoleRefresh.BANNER_DELAY_MILLIS + 1)
        assertThat(refresh.reconnecting.value).isTrue()

        answer.complete(Result.Error(message = "x"))
        assertThat(refresh.reconnecting.value).isFalse()
    }

    @Test
    fun `a permission 403 on the active account re-reads the role at most once a minute`() = runTest(UnconfinedTestDispatcher()) {
        start()
        denials.report("srv:user")
        coVerify(exactly = 1) { roleRepository.fetchUserRole() }

        clock += 1_000
        denials.report("srv:user")
        coVerify(exactly = 1) { roleRepository.fetchUserRole() }

        clock += ForegroundRoleRefresh.MIN_INTERVAL_MILLIS
        denials.report("srv:other")
        coVerify(exactly = 1) { roleRepository.fetchUserRole() }

        denials.report(null)
        coVerify(exactly = 2) { roleRepository.fetchUserRole() }
    }

    @Test
    fun `nothing is read while signed out`() = runTest(UnconfinedTestDispatcher()) {
        accounts.clear()
        start()
        clock += ForegroundRoleRefresh.MIN_INTERVAL_MILLIS
        resume()

        coVerify(exactly = 0) { roleRepository.fetchUserRole() }
    }
}
