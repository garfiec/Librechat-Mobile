package com.garfiec.librechat.feature.insights.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.insights.UsageKind
import com.garfiec.librechat.core.model.insights.UsagePeriod
import com.garfiec.librechat.core.model.insights.UsageRow
import com.garfiec.librechat.core.model.insights.UsageSection

/** What the viewer asked for; a null [kind] is every kind. */
@Immutable
data class UsageChoice(
    val filter: InsightsFilter = InsightsFilter(),
    val kind: UsageKind? = null,
    val leastFirst: Boolean = false,
)

@Immutable
data class UsageUiState(
    val choice: UsageChoice = UsageChoice(),
    val rows: List<UsageRow> = emptyList(),
    /** The picked kind's; null for every kind. */
    val totals: UsageSection? = null,
    /** The choice [rows] and [totals] answer, null until the first ones arrive, and the days it came to. */
    val answered: UsageChoice? = null,
    val period: UsagePeriod? = null,
    val hasMore: Boolean = false,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val loadFailed: Boolean = false,
    val loadMoreFailed: Boolean = false,
    val noAccess: Boolean = false,
    /** The period starts before the server's oldest figures, and it would refuse it. */
    val tooOld: Boolean = false,
) {
    val isStale: Boolean get() = answered != null && answered != choice

    val loadsMoreOnScroll: Boolean get() = hasMore && !isLoading && !isRefreshing && !isLoadingMore && !loadMoreFailed
}
