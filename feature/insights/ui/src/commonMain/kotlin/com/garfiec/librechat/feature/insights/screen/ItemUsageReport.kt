package com.garfiec.librechat.feature.insights.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.datetime.listLabel
import com.garfiec.librechat.core.model.insights.ItemUsageState
import com.garfiec.librechat.core.model.insights.UsagePeriod
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveSectionHeader
import com.garfiec.librechat.core.ui.components.AdaptiveSegmentedChoice
import com.garfiec.librechat.core.ui.components.ErrorBanner
import com.garfiec.librechat.core.ui.components.LowProfileDragHandle
import com.garfiec.librechat.core.ui.components.adaptiveSection
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.datetime.LocalRelativeTimeReference
import com.garfiec.librechat.core.ui.datetime.resolve
import com.garfiec.librechat.feature.insights.resources.Res
import com.garfiec.librechat.feature.insights.resources.insights_last_used
import com.garfiec.librechat.feature.insights.resources.insights_people
import com.garfiec.librechat.feature.insights.resources.insights_period_month
import com.garfiec.librechat.feature.insights.resources.insights_period_quarter
import com.garfiec.librechat.feature.insights.resources.insights_period_week
import com.garfiec.librechat.feature.insights.resources.insights_usage
import com.garfiec.librechat.feature.insights.resources.insights_usage_failed
import com.garfiec.librechat.feature.insights.resources.insights_usage_gone
import com.garfiec.librechat.feature.insights.resources.insights_usage_limited
import com.garfiec.librechat.feature.insights.resources.insights_usage_none
import com.garfiec.librechat.feature.insights.resources.insights_usage_partial
import com.garfiec.librechat.feature.insights.resources.insights_uses
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** One item's usage, over the list it was tapped in. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemUsageSheet(
    state: ItemUsageState,
    onPeriodChange: (UsagePeriod) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    AdaptiveModalBottomSheet(
        onDismissRequest = onDismiss,
        dragHandle = { LowProfileDragHandle() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        SheetColumn {
            Text(state.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            ItemUsageReport(state, onPeriodChange, onRetry)
        }
    }
}

/** An item's usage on its own page, for its owner; draws nothing for anyone the server refuses. */
@Composable
fun ItemUsageCard(
    state: ItemUsageState?,
    onPeriodChange: (UsagePeriod) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state == null || !state.isShown) return
    InsightsCard(stringResource(Res.string.insights_usage), modifier) { ItemUsageReport(state, onPeriodChange, onRetry) }
}

/** [ItemUsageCard] for a page made of grouped sections. */
fun LazyListScope.itemUsageSection(state: ItemUsageState?, onPeriodChange: (UsagePeriod) -> Unit, onRetry: () -> Unit) {
    if (state == null || !state.isShown) return
    item(key = "usage_header", contentType = "section_header") { AdaptiveSectionHeader(stringResource(Res.string.insights_usage)) }
    adaptiveSection {
        row("usage", contentType = "usage") {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ItemUsageReport(state, onPeriodChange, onRetry)
            }
        }
    }
}

private val ItemUsageState.isShown: Boolean get() = answered && !unavailable

@Composable
internal fun SheetColumn(content: @Composable ColumnScope.() -> Unit) = Column(
    verticalArrangement = Arrangement.spacedBy(12.dp),
    modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .navigationBarsPadding()
        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
    content = content,
)

@Composable
internal fun ColumnScope.ItemUsageReport(state: ItemUsageState, onPeriodChange: (UsagePeriod) -> Unit, onRetry: () -> Unit) {
    if (state.unavailable) {
        CardNote(stringResource(Res.string.insights_usage_gone))
        return
    }
    val format = LocalDateTimeFormat.current
    // Days picked on the page behind belong to none of these.
    (state.period as? UsagePeriod.Between)?.let { CardNote(periodLabel(it, format)) }
    AdaptiveSegmentedChoice(
        options = UsagePeriod.Rolling.entries.map { stringResource(it.label) },
        selectedIndex = UsagePeriod.Rolling.entries.indexOf(state.period),
        onSelect = { onPeriodChange(UsagePeriod.Rolling.entries[it]) },
        modifier = Modifier.fillMaxWidth(),
    )
    val detail = state.detail
    if (detail == null) {
        if (state.failed) ErrorBanner(stringResource(Res.string.insights_usage_failed), onRetry = onRetry) else PageSpinner()
        return
    }
    val figures = remember(detail, state.period, format) { usageFigures(detail, state.period, format) }
    UsageSummary(figures)
    if (detail.limited) CardNote(stringResource(Res.string.insights_usage_limited))
    if (detail.partial) CardNote(stringResource(Res.string.insights_usage_partial))
    Text(
        stringResource(state.item.kind.help),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The totals over a bar for each day. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.UsageSummary(figures: UsageFigures) {
    if (figures.isEmpty) {
        CardNote(stringResource(Res.string.insights_usage_none))
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Metric(Res.string.insights_uses, figures.uses)
        Metric(Res.string.insights_people, figures.people)
        figures.lastUsed?.let {
            val label = it.listLabel(LocalDateTimeFormat.current, LocalRelativeTimeReference.current)
            Metric(Res.string.insights_last_used, label.resolve())
        }
    }
    if (figures.bars.isEmpty()) return
    var selected by remember(figures.bars) { mutableIntStateOf(figures.bars.lastIndex) }
    val localeTag = LocalDateTimeFormat.current.localeTag
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        val bar = figures.bars[selected]
        Text(
            formatCount(bar.value, localeTag),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        CardNote(bar.name)
    }
    BarChart(figures.bars, selected, onSelect = { selected = it }) { "${it.name}: ${formatCount(it.value, localeTag)}" }
}

@Composable
private fun Metric(label: StringResource, value: String) {
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(
            stringResource(label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, style = MaterialTheme.typography.titleLarge)
    }
}

private val UsagePeriod.Rolling.label: StringResource
    get() = when (this) {
        UsagePeriod.Rolling.WEEK -> Res.string.insights_period_week
        UsagePeriod.Rolling.MONTH -> Res.string.insights_period_month
        UsagePeriod.Rolling.QUARTER -> Res.string.insights_period_quarter
    }
