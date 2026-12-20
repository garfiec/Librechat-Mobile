package com.garfiec.librechat.core.data.repository

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.Balance
import com.garfiec.librechat.core.model.config.BalanceConfig
import com.garfiec.librechat.core.model.config.StartupConfig
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.time.Duration.Companion.seconds

class BalanceStatusTest {

    @get:Rule
    val tmpFolder = TemporaryFolder()

    private val alice = AccountId("server:alice")
    private val accounts = InMemoryActiveAccountProvider(AccountState.Resolved(alice))
    private val config = MutableStateFlow<StartupConfig?>(StartupConfig(balance = BalanceConfig(enabled = true)))
    private val latest = MutableStateFlow<Balance?>(null)
    private val balanceRepository = mockk<BalanceRepository> {
        every { latest } returns this@BalanceStatusTest.latest
        coEvery { getBalance() } returns Result.Success(Balance())
    }
    private val configRepository = mockk<ConfigRepository> { every { startupConfig } returns config }

    private fun TestScope.status() = BalanceStatus(
        configRepository,
        balanceRepository,
        PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmpFolder.root, "prefs.preferences_pb") },
        accounts,
    )

    private val low = Balance(tokenCredits = 100.0, autoRefillEnabled = true, refillAmount = 1_000.0)

    @Test
    fun `nothing is read or shown while the server tracks no balances`() = runTest {
        config.value = StartupConfig()
        latest.value = low
        val status = status()

        status.refresh()

        assertThat(status.reading.first()).isNull()
        coVerify(exactly = 0) { balanceRepository.getBalance() }
    }

    @Test
    fun `a recent read is reused within the window asked for`() = runTest {
        val status = status()
        status.refresh(maxAge = 30.seconds)
        status.refresh(maxAge = 30.seconds)
        coVerify(exactly = 1) { balanceRepository.getBalance() }

        status.refresh()
        coVerify(exactly = 2) { balanceRepository.getBalance() }
    }

    @Test
    fun `the reading summarizes the latest balance`() = runTest {
        latest.value = low
        val summary = status().reading.first()?.summary

        assertThat(summary?.usedPercent).isEqualTo(90)
        assertThat(summary?.isRunningLow(BalanceStatus.LOW_BALANCE_FRACTION)).isTrue()
    }

    @Test
    fun `a dismissal is kept per account until it is cleared`() = runTest {
        latest.value = low
        val status = status()
        val summary = status.reading.first()!!.summary

        status.dismissLowBalance(summary)
        assertThat(status.lowBalanceDismissedUntil.first()).isEqualTo(BalanceStatus.resetKey(summary))

        accounts.set(AccountId("server:bob"))
        assertThat(status.lowBalanceDismissedUntil.first()).isNull()

        accounts.set(alice)
        status.clearLowBalanceDismissal()
        assertThat(status.lowBalanceDismissedUntil.first()).isNull()
    }
}
