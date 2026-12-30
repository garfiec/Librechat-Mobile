package com.garfiec.librechat.feature.insights.viewmodel

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.model.insights.InsightsQuery
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * What each account last chose and was shown, until the app closes, shared by the Insights pages. The
 * figures name people, so they are never written to disk.
 */
class InsightsMemory(private val activeAccountProvider: ActiveAccountProvider) {
    private val states = mutableMapOf<AccountId?, MutableStateFlow<InsightsUiState>>()

    /** The active account's. A ViewModel keeps the one it started with, so a late answer can't reach another account. */
    fun state(): MutableStateFlow<InsightsUiState> =
        states.getOrPut(activeAccountProvider.currentAccountId()) { MutableStateFlow(InsightsUiState()) }
}

internal fun InsightsFilter.query(focus: InsightsFocus) = InsightsQuery(period.range, dates, focus.scope, focus.agentId)
