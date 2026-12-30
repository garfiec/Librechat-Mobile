package com.garfiec.librechat.feature.insights.viewmodel

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId

/** Each account's last period and scope, until the app closes. */
class InsightsFilterMemory(private val activeAccountProvider: ActiveAccountProvider) {
    private val filters = mutableMapOf<AccountId?, InsightsFilter>()

    var current: InsightsFilter
        get() = filters[activeAccountProvider.currentAccountId()] ?: InsightsFilter()
        set(value) {
            filters[activeAccountProvider.currentAccountId()] = value
        }
}
