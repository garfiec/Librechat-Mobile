package com.garfiec.librechat.feature.insights.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.usage.formatTokens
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
                BarChart(buckets, metric, axisTop(max), selected, onSelect = { selected = it })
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

@Composable
private fun BarChart(
    buckets: List<InsightsBucket>,
    metric: InsightsMetric,
    top: Long,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = BarColors(
        current = SeriesColors.slot(1),
        previous = MaterialTheme.colorScheme.outline.copy(alpha = PREVIOUS_ALPHA),
    )
    val grid = MaterialTheme.colorScheme.outlineVariant
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val labelStyle = MaterialTheme.typography.labelSmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.End,
            modifier = Modifier.height(CHART_HEIGHT),
        ) {
            listOf(top, top / 2, 0L).forEach { Text(formatTokens(it), style = labelStyle, color = muted) }
        }
        Column(Modifier.weight(1f)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(CHART_HEIGHT)
                    .drawBehind {
                        listOf(0f, size.height / 2, size.height).forEach { y ->
                            drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                        }
                    }
                    .pointerInput(buckets.size, rtl, onSelect) {
                        // Thirty days leave each bar narrower than a finger, so a slide along the chart picks too.
                        detectHorizontalDragGestures { change, _ ->
                            val along = (change.position.x / size.width).coerceIn(0f, 1f)
                            val fromStart = if (rtl) 1 - along else along
                            onSelect((fromStart * buckets.size).toInt().coerceAtMost(buckets.lastIndex))
                        }
                    },
            ) {
                buckets.forEachIndexed { index, bucket ->
                    BucketBars(bucket, metric, top, colors, index == selected, { onSelect(index) }, Modifier.weight(1f))
                }
            }
            Ticks(buckets)
        }
    }
}

private class BarColors(val current: Color, val previous: Color)

@Composable
private fun BucketBars(
    bucket: InsightsBucket,
    metric: InsightsMetric,
    top: Long,
    colors: BarColors,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val localeTag = LocalDateTimeFormat.current.localeTag
    val current = metric.of(bucket.current)
    val previous = bucket.previous?.let(metric.of) ?: 0
    val description = stringResource(
        Res.string.insights_bucket,
        bucket.name,
        metric.format(current, localeTag),
        metric.format(previous, localeTag),
    )
    Box(
        modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
            .then(if (selected) Modifier.background(MaterialTheme.colorScheme.onSurface.copy(alpha = SELECTED_ALPHA)) else Modifier)
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = description
                this.selected = selected
            }
            .drawBehind {
                val gap = if (size.width > WIDE_BUCKET.toPx()) 2.dp.toPx() else 1.dp.toPx()
                val bar = ((size.width * BARS_SHARE - gap) / 2).coerceAtMost(MAX_BAR.toPx())
                val middle = size.width / 2
                bar(previous, top, colors.previous, middle - gap / 2 - bar, bar)
                bar(current, top, colors.current, middle + gap / 2, bar)
            },
    )
}

/** Any value above zero shows, however small. */
private fun DrawScope.bar(value: Long, top: Long, color: Color, x: Float, width: Float) {
    if (value <= 0) return
    val height = (size.height * value / top).coerceAtLeast(2.dp.toPx())
    val radius = CornerRadius(minOf(width / 2, 4.dp.toPx(), height))
    val shape = RoundRect(
        Rect(Offset(x, size.height - height), Size(width, height)),
        topLeft = radius,
        topRight = radius,
    )
    drawPath(Path().apply { addRoundRect(shape) }, color)
}

@Composable
private fun Ticks(buckets: List<InsightsBucket>) {
    val base = when {
        buckets.size <= FEW_BUCKETS -> 1
        buckets.size <= FEW_BUCKETS * 2 -> 3
        else -> BUCKETS_PER_TICK
    }
    val stride = if (LocalDensity.current.fontScale > LARGE_TEXT) base * 2 else base
    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        buckets.chunked(stride).forEach { run ->
            Box(
                Modifier.weight(run.size.toFloat()),
                contentAlignment = if (stride == 1) Alignment.Center else Alignment.CenterStart,
            ) {
                if (run.size * 2 > stride) {
                    Text(
                        run.first().tick,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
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

private val CHART_HEIGHT: Dp = 160.dp
private val MAX_BAR = 16.dp
private val WIDE_BUCKET = 24.dp
private const val BARS_SHARE = 0.8f
private const val PREVIOUS_ALPHA = 0.6f
private const val SELECTED_ALPHA = 0.08f
private const val FEW_BUCKETS = 7
private const val BUCKETS_PER_TICK = 6
private const val LARGE_TEXT = 1.5f
