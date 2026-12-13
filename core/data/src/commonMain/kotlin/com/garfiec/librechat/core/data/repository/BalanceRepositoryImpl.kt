package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.apiCallCatching
import com.garfiec.librechat.core.common.result.toSafeError
import com.garfiec.librechat.core.model.Balance
import com.garfiec.librechat.core.network.api.BalanceApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

class BalanceRepositoryImpl(
    private val balanceApi: BalanceApi,
    private val activeAccountProvider: ActiveAccountProvider,
) : BalanceRepository {

    private val read = MutableStateFlow<Pair<AccountId, Balance>?>(null)

    // Keyed on the account it was read for, so a switch never shows the last account's balance.
    override val latest: Flow<Balance?> =
        combine(read, activeAccountProvider.state) { reading, state ->
            reading?.takeIf { it.first == (state as? AccountState.Resolved)?.id }?.second
        }.distinctUntilChanged()

    /**
     * A 404 is the server saying the user has no balance record yet, and a 204 (null) that balance
     * tracking is off for this user; web shows both as a zero balance. The 404 is mapped here rather
     * than through [toSafeError] so it is neither logged as a failure nor shown as one.
     */
    override suspend fun getBalance(): Result<Balance> {
        val account = activeAccountProvider.currentAccountId()
        val result = apiCallCatching({ Result.Success(balanceApi.getBalance() ?: Balance()) }) { e ->
            if (e is ApiException && e.statusCode == HTTP_NOT_FOUND) Result.Success(Balance()) else e.toSafeError()
        }
        if (result is Result.Success && account != null) read.value = account to result.data
        return result
    }

    private companion object {
        const val HTTP_NOT_FOUND = 404
    }
}
