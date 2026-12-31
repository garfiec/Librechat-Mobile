package com.garfiec.librechat.feature.insights.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenu
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenuItem
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.theme.SeriesColors
import com.garfiec.librechat.feature.insights.resources.Res
import com.garfiec.librechat.feature.insights.resources.insights_activity
import com.garfiec.librechat.feature.insights.resources.insights_bucket
import com.garfiec.librechat.feature.insights.resources.insights_empty
import com.garfiec.librechat.feature.insights.resources.insights_previous_period
import com.garfiec.librechat.feature.insights.resources.insights_this_period
import com.garfiec.librechat.feature.insights.resources.insights_was
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ActivityCard(buckets: List<InsightsBucket>, modifier: Modifier = Modifier) {
    var metric by rememberSaveable { mutableStateOf(InsightsMetric.MESSAGES) }
    AdaptiveCard(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(Res.string.insights_activity),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                MetricMenu(metric, onSelect = { metric = it })
            }
            val max = remember(buckets, metric) {
                buckets.maxOfOrNull { maxOf(metric.of(it.current), it.previous?.let(metric.of) ?: 0) } ?: 0
            }
            if (max == 0L) {
                Text(
                    stringResource(Res.string.insights_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            } else {
                // The latest day or hour is the one most looked for.
                var selected by remember(buckets) { mutableIntStateOf(buckets.lastIndex) }
                Readout(buckets[selected], metric)
                val localeTag = LocalDateTimeFormat.current.localeTag
                val bars = remember(buckets, metric) {
                    buckets.map { ChartBar(it.tick, it.name, metric.of(it.current), it.previous?.let(metric.of)) }
                }
                BarChart(bars, selected, onSelect = { selected = it }) { bar ->
                    stringResource(
                        Res.string.insights_bucket,
                        bar.name,
                        metric.format(bar.value, localeTag),
                        metric.format(bar.previous ?: 0, localeTag),
                    )
                }
                Legend()
            }
        }
    }
}

@Composable
private fun MetricMenu(metric: InsightsMetric, onSelect: (InsightsMetric) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AdaptiveTextButton(onClick = { open = true }) {
            Text(stringResource(metric.label))
            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
        }
        AdaptiveDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            InsightsMetric.entries.forEach { entry ->
                AdaptiveDropdownMenuItem(
                    text = { Text(stringResource(entry.label)) },
                    onClick = {
                        open = false
                        onSelect(entry)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Readout(bucket: InsightsBucket, metric: InsightsMetric) {
    val localeTag = LocalDateTimeFormat.current.localeTag
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(bottom = 12.dp),
    ) {
        Text(
            metric.format(metric.of(bucket.current), localeTag),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.flowText(),
        )
        Text(bucket.name, modifier = Modifier.flowText(), style = MaterialTheme.typography.bodyMedium, color = muted)
        bucket.previous?.let { previous ->
            Text(
                stringResource(Res.string.insights_was, metric.format(metric.of(previous), localeTag)),
                style = MaterialTheme.typography.bodyMedium,
                color = muted,
                modifier = Modifier.flowText(),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend() {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.padding(top = 12.dp),
    ) {
        LegendKey(SeriesColors.slot(1), stringResource(Res.string.insights_this_period))
        LegendKey(
            MaterialTheme.colorScheme.outline.copy(alpha = PREVIOUS_ALPHA),
            stringResource(Res.string.insights_previous_period),
        )
    }
}

@Composable
private fun LegendKey(color: Color, label: String) {
    Row(Modifier.flowText(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).background(color, RoundedCornerShape(4.dp)))
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
