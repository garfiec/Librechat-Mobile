package com.garfiec.librechat.feature.chat.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.data.repository.BalanceStatus
import com.garfiec.librechat.feature.chat.components.BalanceReset
import com.garfiec.librechat.feature.chat.components.LowBalanceChipUi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

/** The balance as the chat shows it: the low-balance chip, and when it resets for the out-of-balance error. */
data class ChatBalanceUi(val lowBalance: LowBalanceChipUi? = null, val reset: BalanceReset? = null)

/**
 * Reads the balance when the chat opens and after each turn (web refetches after every stream), and
 * keeps the composer's low-balance chip: shown under [BalanceStatus.LOW_BALANCE_FRACTION] left, hidden
 * once dismissed until the next reset, and offered again the next time the balance runs low.
 */
class ChatBalanceViewModel(private val balanceStatus: BalanceStatus) : ViewModel() {

    val state: StateFlow<ChatBalanceUi> =
        combine(balanceStatus.reading, balanceStatus.lowBalanceDismissedUntil) { reading, dismissedUntil ->
            val summary = reading?.summary ?: return@combine ChatBalanceUi()
            val reset = summary.nextRefill?.let { BalanceReset(it, summary.reset) }
            val low = summary.isRunningLow(BalanceStatus.LOW_BALANCE_FRACTION) &&
                dismissedUntil != BalanceStatus.resetKey(summary)
            ChatBalanceUi(
                lowBalance = LowBalanceChipUi(
                    empty = summary.credits <= 0,
                    resetsAt = reset,
                    percentLeft = summary.usedPercent?.let { FULL_PERCENT - it },
                ).takeIf { low },
                reset = reset,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ChatBalanceUi())

    init {
        refresh(maxAgeSeconds = OPEN_STALE_SECONDS)
        viewModelScope.launch {
            combine(balanceStatus.reading, balanceStatus.lowBalanceDismissedUntil) { reading, dismissed ->
                dismissed != null && reading != null &&
                    !reading.summary.isRunningLow(BalanceStatus.LOW_BALANCE_FRACTION)
            }.collect { recovered -> if (recovered) balanceStatus.clearLowBalanceDismissal() }
        }
    }

    /** A turn ended, or the server refused one for the balance: read it again. */
    fun onTurnSettled() = refresh(maxAgeSeconds = 0)

    fun dismissLowBalance() {
        viewModelScope.launch {
            val summary = balanceStatus.reading.first()?.summary ?: return@launch
            balanceStatus.dismissLowBalance(summary)
        }
    }

    private fun refresh(maxAgeSeconds: Int) {
        viewModelScope.launch { balanceStatus.refresh(maxAge = maxAgeSeconds.seconds) }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
        const val OPEN_STALE_SECONDS = 30
        const val FULL_PERCENT = 100
    }
}
