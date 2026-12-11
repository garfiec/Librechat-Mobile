package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.Balance
import com.garfiec.librechat.core.network.api.BalanceApi
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

class BalanceRepositoryImplTest {

    private val api = mockk<BalanceApi>()
    private val alice = AccountId("server:alice")
    private val accounts = InMemoryActiveAccountProvider(AccountState.Resolved(alice))
    private val repository = BalanceRepositoryImpl(api, accounts)

    @Test
    fun `a 404 is a user with no balance record, shown as zero like web`() = runTest {
        coEvery { api.getBalance() } throws ApiException(statusCode = 404, message = "Not found")

        assertThat(repository.getBalance()).isEqualTo(Result.Success(Balance()))
    }

    @Test
    fun `a 204 for a user whose balance tracking is off is shown as zero like web`() = runTest {
        coEvery { api.getBalance() } returns null

        assertThat(repository.getBalance()).isEqualTo(Result.Success(Balance()))
    }

    @Test
    fun `any other failure is an error`() = runTest {
        coEvery { api.getBalance() } throws ApiException(statusCode = 500, message = "Server error")

        assertThat(repository.getBalance()).isInstanceOf(Result.Error::class.java)
    }

    @Test
    fun `the latest reading is the active account's and is dropped on a switch`() = runTest {
        coEvery { api.getBalance() } returns Balance(tokenCredits = 42.0)
        repository.getBalance()
        assertThat(repository.latest.first()).isEqualTo(Balance(tokenCredits = 42.0))

        accounts.set(AccountId("server:bob"))
        assertThat(repository.latest.first()).isNull()
    }

    @Test
    fun `a failed read keeps the last reading`() = runTest {
        coEvery { api.getBalance() } returns Balance(tokenCredits = 7.0)
        repository.getBalance()
        coEvery { api.getBalance() } throws ApiException(statusCode = 500, message = "Server error")
        repository.getBalance()

        assertThat(repository.latest.first()).isEqualTo(Balance(tokenCredits = 7.0))
    }
}
