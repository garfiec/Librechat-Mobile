package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.Balance
import kotlinx.coroutines.flow.Flow

interface BalanceRepository {
    /** `GET /api/balance`; a success also becomes [latest]. */
    suspend fun getBalance(): Result<Balance>

    /**
     * The last balance read for the active account, wherever it was read (Settings, the drawer, the
     * chat after a turn); null until one is, and again after an account switch.
     */
    val latest: Flow<Balance?>
}
