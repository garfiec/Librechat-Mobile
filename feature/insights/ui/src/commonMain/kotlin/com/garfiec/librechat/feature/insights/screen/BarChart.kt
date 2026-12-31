package com.garfiec.librechat.feature.insights.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.usage.formatTokens
import com.garfiec.librechat.core.ui.theme.SeriesColors

/** One place along a [BarChart]: [tick] is its axis label, [name] its full one. */
@Immutable
data class ChartBar(val tick: String, val name: String, val value: Long, val previous: Long? = null)

/** [describe] is what a screen reader says for a bar. */
@Composable
internal fun BarChart(
    bars: List<ChartBar>,
    selected: Int,
    onSelect: (Int) -> Unit,
    describe: @Composable (ChartBar) -> String,
) {
    val top = remember(bars) { axisTop(bars.maxOfOrNull { maxOf(it.value, it.previous ?: 0) } ?: 0) }
    val paired = bars.any { it.previous != null }
    val colors = BarColors(
        current = SeriesColors.slot(1),
        previous = MaterialTheme.colorScheme.outline.copy(alpha = PREVIOUS_ALPHA),
        paired = paired,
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
                    .pointerInput(bars.size, rtl, onSelect) {
                        // Thirty days leave each bar narrower than a finger, so a slide along the chart picks too.
                        detectHorizontalDragGestures { change, _ ->
                            val along = (change.position.x / size.width).coerceIn(0f, 1f)
                            val fromStart = if (rtl) 1 - along else along
                            onSelect((fromStart * bars.size).toInt().coerceAtMost(bars.lastIndex))
                        }
                    },
            ) {
                bars.forEachIndexed { index, bar ->
                    Slot(bar, top, colors, index == selected, describe(bar), { onSelect(index) }, Modifier.weight(1f))
                }
            }
            Ticks(bars)
        }
    }
}

/** [paired] leaves room beside each bar for the previous period's. */
private class BarColors(val current: Color, val previous: Color, val paired: Boolean)

@Composable
private fun Slot(
    bar: ChartBar,
    top: Long,
    colors: BarColors,
    selected: Boolean,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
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
                val middle = size.width / 2
                if (colors.paired) {
                    val gap = if (size.width > WIDE_SLOT.toPx()) 2.dp.toPx() else 1.dp.toPx()
                    val width = ((size.width * BARS_SHARE - gap) / 2).coerceAtMost(MAX_BAR.toPx())
                    drawBar(bar.previous ?: 0, top, colors.previous, middle - gap / 2 - width, width)
                    drawBar(bar.value, top, colors.current, middle + gap / 2, width)
                } else {
                    val width = (size.width * BARS_SHARE).coerceAtMost(MAX_BAR.toPx())
                    drawBar(bar.value, top, colors.current, middle - width / 2, width)
                }
            },
    )
}

/** Any value above zero shows, however small. */
private fun DrawScope.drawBar(value: Long, top: Long, color: Color, x: Float, width: Float) {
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
private fun Ticks(bars: List<ChartBar>) {
    val base = when {
        bars.size <= FEW_BARS -> 1
        bars.size <= FEW_BARS * 2 -> 3
        else -> maxOf(MIN_BARS_PER_TICK, bars.size / MAX_TICKS)
    }
    val stride = if (LocalDensity.current.fontScale > LARGE_TEXT) base * 2 else base
    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        bars.chunked(stride).forEach { run ->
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

private val CHART_HEIGHT: Dp = 160.dp
private val MAX_BAR = 16.dp
private val WIDE_SLOT = 24.dp
private const val BARS_SHARE = 0.8f
internal const val PREVIOUS_ALPHA = 0.6f
private const val SELECTED_ALPHA = 0.08f
private const val FEW_BARS = 7
private const val MIN_BARS_PER_TICK = 6
private const val MAX_TICKS = 5
private const val LARGE_TEXT = 1.5f
