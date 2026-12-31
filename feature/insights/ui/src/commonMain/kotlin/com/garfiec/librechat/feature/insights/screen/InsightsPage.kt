package com.garfiec.librechat.feature.insights.screen

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.insights.InsightsAgent
import com.garfiec.librechat.core.model.insights.InsightsScope
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.EmptyState
import com.garfiec.librechat.core.ui.components.ErrorBanner
import com.garfiec.librechat.core.ui.components.UnderBarsPullToRefreshBox
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarAction
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.core.ui.components.topbar.MaterialBarStyle
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.feature.insights.resources.Res
import com.garfiec.librechat.feature.insights.resources.insights_load_failed
import com.garfiec.librechat.feature.insights.resources.insights_no_access
import com.garfiec.librechat.feature.insights.resources.insights_no_access_detail
import com.garfiec.librechat.feature.insights.resources.insights_period_day
import com.garfiec.librechat.feature.insights.resources.insights_period_month
import com.garfiec.librechat.feature.insights.resources.insights_period_week
import com.garfiec.librechat.feature.insights.resources.insights_retry
import com.garfiec.librechat.feature.insights.resources.insights_stale
import com.garfiec.librechat.feature.insights.viewmodel.InsightsFilter
import com.garfiec.librechat.feature.insights.viewmodel.InsightsFocus
import com.garfiec.librechat.feature.insights.viewmodel.InsightsPeriod
import com.garfiec.librechat.feature.insights.viewmodel.InsightsUiState
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The bar and pull to refresh every Insights page has. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InsightsPage(
    title: String,
    isRefreshing: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: List<BarAction> = emptyList(),
    content: @Composable (barPadding: PaddingValues) -> Unit,
) {
    AdaptiveScaffold(
        modifier = modifier,
        topBar = {
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Back, null, onBack),
                    title = BarTitle(title, subtitle = subtitle),
                    actions = actions,
                ),
                materialStyle = MaterialBarStyle(translucent = true),
            )
        },
    ) { barPadding ->
        UnderBarsPullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            barPadding = barPadding,
            modifier = Modifier.fillMaxSize(),
        ) { content(barPadding) }
    }
}

/** [content] draws the figures, under a modifier that dims the ones for an earlier choice; notices stand in for them. */
internal fun LazyListScope.overviewItems(
    uiState: InsightsUiState,
    figures: InsightsFigures?,
    onRetry: () -> Unit,
    header: @Composable () -> Unit,
    loading: @Composable () -> Unit,
    content: LazyListScope.(InsightsFigures, Modifier) -> Unit,
) {
    if (uiState.noAccess) {
        item(key = "no_access") { NoAccessNotice() }
        return
    }
    item(key = "header") { header() }
    when {
        figures != null -> {
            if (uiState.loadFailed) {
                item(key = "stale") { ErrorBanner(stringResource(Res.string.insights_stale), onRetry = onRetry) }
            }
            content(figures, Modifier.alpha(if (uiState.isStale) STALE_ALPHA else 1f))
        }
        uiState.loadFailed -> item(key = "failed") {
            FailedNotice(stringResource(Res.string.insights_load_failed), onRetry)
        }
        else -> item(key = "loading") { loading() }
    }
}

/** A notice in place of the figures, still inside the list so the page can be pulled to refresh. */
@Composable
internal fun LazyItemScope.PageNotice(
    title: String,
    detail: String?,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    EmptyState(
        title = title,
        description = detail,
        action = action,
        modifier = modifier.fillParentMaxHeight(NOTICE_HEIGHT),
    )
}

@Composable
internal fun LazyItemScope.NoAccessNotice() = PageNotice(
    title = stringResource(Res.string.insights_no_access),
    detail = stringResource(Res.string.insights_no_access_detail),
)

@Composable
internal fun LazyItemScope.FailedNotice(title: String, onRetry: () -> Unit) = PageNotice(title = title, detail = null) {
    AdaptiveButton(onClick = onRetry) { Text(stringResource(Res.string.insights_retry)) }
}

/** What a page opened from the overview covers, for under its title. */
@Composable
internal fun coverage(filter: InsightsFilter, focus: InsightsFocus?, agents: List<InsightsAgent>): String {
    val agent = agents.firstOrNull { it.id == focus?.agentId } ?: agents.singleOrNull()?.takeIf { focus?.scope == InsightsScope.AGENTS }
    val scope = agent?.name ?: focus?.let { scopeLabel(it.scope) }
    val period = filter.dates?.let { datesLabel(it, LocalDateTimeFormat.current) } ?: stringResource(filter.period.label)
    return listOfNotNull(scope, period).joinToString(" · ")
}

internal val InsightsPeriod.label: StringResource
    get() = when (this) {
        InsightsPeriod.DAY -> Res.string.insights_period_day
        InsightsPeriod.WEEK -> Res.string.insights_period_week
        InsightsPeriod.MONTH -> Res.string.insights_period_month
    }

internal val PagePadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp)
internal const val STALE_ALPHA = 0.5f
private const val NOTICE_HEIGHT = 0.7f
