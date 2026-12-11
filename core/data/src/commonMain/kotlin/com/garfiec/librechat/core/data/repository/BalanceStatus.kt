package com.garfiec.librechat.core.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.data.datastore.accountScopedKey
import com.garfiec.librechat.core.model.balance.BalanceDisplay
import com.garfiec.librechat.core.model.balance.BalanceSummary
import com.garfiec.librechat.core.model.balance.summarize
import com.garfiec.librechat.core.model.config.CurrencyConfig
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlin.time.Duration
import kotlin.time.TimeSource

/** The balance as one surface shows it: the summary and the deployment's display currency. */
data class BalanceReading(val summary: BalanceSummary, val currency: CurrencyConfig?)

/**
 * The balance outside Settings (upstream `useBalanceSummary`): the drawer's Usage row, the composer's
 * low-balance chip and the "Resets …" said where the user runs out. Only while the server tracks
 * balances (`balance.enabled`); every surface reads the one [BalanceRepository.latest].
 */
class BalanceStatus(
    private val configRepository: ConfigRepository,
    private val balanceRepository: BalanceRepository,
    private val dataStore: DataStore<Preferences>,
    private val activeAccountProvider: ActiveAccountProvider,
) {
    private var lastRead: Pair<AccountId, TimeSource.Monotonic.ValueTimeMark>? = null

    val reading: Flow<BalanceReading?> =
        combine(configRepository.startupConfig, balanceRepository.latest) { config, balance ->
            val settings = config?.balance?.takeIf { it.enabled } ?: return@combine null
            balance ?: return@combine null
            BalanceReading(
                summary = balance.summarize(BalanceDisplay.fromWire(settings.display), settings.startBalance),
                currency = config.interfaceConfig?.currency,
            )
        }.distinctUntilChanged()

    /** Reads the balance again unless this account's was read within [maxAge]. Nothing while balances are off. */
    suspend fun refresh(maxAge: Duration = Duration.ZERO) {
        if (configRepository.startupConfig.value?.balance?.enabled != true) return
        val account = activeAccountProvider.currentAccountId() ?: return
        val last = lastRead
        if (last != null && last.first == account && last.second.elapsedNow() < maxAge) return
        lastRead = account to TimeSource.Monotonic.markNow()
        balanceRepository.getBalance()
    }

    /** The balance read fresh, for a background notice; null while balances are off or unread. */
    suspend fun freshSummary(): BalanceSummary? {
        refresh()
        return reading.first()?.summary
    }

    /**
     * The reset the low-balance chip was dismissed until ([resetKey]), for the active account; null
     * while it isn't dismissed.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val lowBalanceDismissedUntil: Flow<Long?> =
        activeAccountProvider.state.map { (it as? AccountState.Resolved)?.id }.distinctUntilChanged()
            .flatMapLatest { account ->
                if (account == null) {
                    flowOf(null)
                } else {
                    dataStore.data.map { it[accountScopedKey(account.value, LOW_BALANCE_DISMISSED)]?.toLongOrNull() }
                }
            }
            .distinctUntilChanged()

    /** Hides the low-balance chip until the balance resets past [summary]'s period. */
    suspend fun dismissLowBalance(summary: BalanceSummary) = writeDismissal(resetKey(summary).toString())

    /** The balance is no longer low: the next time it is, the chip shows again. */
    suspend fun clearLowBalanceDismissal() = writeDismissal(null)

    private suspend fun writeDismissal(value: String?) {
        val account = activeAccountProvider.currentAccountId()?.value ?: return
        dataStore.edit { prefs ->
            val key = accountScopedKey(account, LOW_BALANCE_DISMISSED)
            if (value == null) prefs.remove(key) else prefs[key] = value
        }
    }

    companion object {
        /** Under this share of the allotment left, the composer says so. */
        const val LOW_BALANCE_FRACTION = 0.15

        private const val LOW_BALANCE_DISMISSED = "low_balance_dismissed_until"

        /** A dismissal lasts until the reset after it; without auto-refill, until the balance recovers. */
        fun resetKey(summary: BalanceSummary): Long = summary.nextRefill?.toEpochMilliseconds() ?: 0L
    }
}
