package com.garfiec.librechat.feature.insights.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.insights.InsightsAgent
import com.garfiec.librechat.core.model.insights.InsightsDates
import com.garfiec.librechat.core.model.insights.InsightsOverview
import com.garfiec.librechat.core.model.insights.InsightsScope

/** The rolling windows the server takes; [range] is its name on the wire. */
enum class InsightsPeriod(val range: String) { DAY("24h"), WEEK("7d"), MONTH("30d") }

/** What the figures cover. [agentId] narrows [InsightsScope.AGENTS] to one agent. */
@Immutable
data class InsightsFocus(val scope: String, val agentId: String? = null)

/**
 * What the viewer asked for. [dates] take the place of [period] until a period is picked again. [focus]
 * is null until they pick, for the widest scope they hold.
 */
@Immutable
data class InsightsFilter(
    val period: InsightsPeriod = InsightsPeriod.WEEK,
    val dates: InsightsDates? = null,
    val focus: InsightsFocus? = null,
)

@Immutable
data class InsightsUiState(
    val filter: InsightsFilter = InsightsFilter(),
    /** The scopes the account may read, widest first; empty until known. */
    val scopes: List<String> = emptyList(),
    val agents: List<InsightsAgent> = emptyList(),
    val overview: InsightsOverview? = null,
    /** The choice [overview] answers. */
    val answered: InsightsFilter? = null,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val loadFailed: Boolean = false,
    val noAccess: Boolean = false,
) {
    val focus: InsightsFocus? get() = filter.focus ?: scopes.firstOrNull()?.let(::InsightsFocus)

    val isStale: Boolean get() = overview != null && answered != filter
}
