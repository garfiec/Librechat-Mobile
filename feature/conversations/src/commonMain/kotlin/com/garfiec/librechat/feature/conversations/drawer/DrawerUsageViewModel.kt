package com.garfiec.librechat.feature.conversations.drawer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.data.repository.BalanceReading
import com.garfiec.librechat.core.data.repository.BalanceStatus
import com.garfiec.librechat.core.model.balance.usageFigure
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

/** The drawer's Usage row: shown while the server tracks balances and one has been read. */
class DrawerUsageViewModel(private val balanceStatus: BalanceStatus) : ViewModel() {

    val usage: StateFlow<DrawerUsageUi?> = balanceStatus.reading
        .map { it?.toDrawerUsage() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    /** The drawer opened: reads the balance again unless it was read in the last 30 s, as web's sidebar. */
    fun onDrawerShown() {
        viewModelScope.launch { balanceStatus.refresh(maxAge = STALE_AFTER) }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
        val STALE_AFTER = 30.seconds
    }
}

internal fun BalanceReading.toDrawerUsage(): DrawerUsageUi = DrawerUsageUi(
    figure = summary.usageFigure(),
    display = summary.display,
    currency = currency,
    usedPercent = summary.usedPercent,
    tone = summary.tone,
    nextReset = summary.nextRefill,
    reset = summary.reset,
)
