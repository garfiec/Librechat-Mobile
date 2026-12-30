package com.garfiec.librechat.feature.insights.screen

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.theme.SeriesColors
import com.garfiec.librechat.feature.insights.resources.Res
import com.garfiec.librechat.feature.insights.resources.insights_empty
import com.garfiec.librechat.feature.insights.resources.insights_less
import com.garfiec.librechat.feature.insights.resources.insights_message_count
import com.garfiec.librechat.feature.insights.resources.insights_more
import com.garfiec.librechat.feature.insights.resources.insights_week
import com.garfiec.librechat.feature.insights.resources.insights_week_busiest
import com.garfiec.librechat.feature.insights.resources.insights_week_slot
import org.jetbrains.compose.resources.stringResource

/** When in the week people write, in blocks of [blockHours]. */
@Composable
internal fun WeekCard(week: InsightsWeek?, blockHours: Int, modifier: Modifier = Modifier) {
    InsightsCard(stringResource(Res.string.insights_week), modifier) {
        if (week == null) {
            CardNote(stringResource(Res.string.insights_empty))
            return@InsightsCard
        }
        val rows = remember(week, blockHours) { week.days.map { day -> day.messages.chunked(blockHours) { it.sum() } } }
        val blocks = rows.first().size
        val cells = remember(rows) { rows.flatten() }
        var selected by remember(rows) { mutableIntStateOf(cells.indexOf(cells.max())) }
        SlotReadout(week, cells[selected], selected / blocks, selected % blocks * blockHours, blockHours)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column {
                week.days.forEach {
                    Box(Modifier.height(ROW_HEIGHT).clearAndSetSemantics {}, contentAlignment = Alignment.CenterStart) {
                        Text(it.short, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                WeekGrid(week, rows, cells.max(), blockHours, selected, onSelect = { selected = it })
                HourTicks(week.hours)
            }
        }
        Scale()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SlotReadout(week: InsightsWeek, messages: Long, day: Int, hour: Int, blockHours: Int) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(Res.string.insights_message_count, formatCount(messages, LocalDateTimeFormat.current.localeTag)),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.flowText(),
        )
        Text(
            stringResource(Res.string.insights_week_slot, week.days[day].name, week.hours[hour], week.hours[hour + blockHours]),
            modifier = Modifier.flowText(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WeekGrid(
    week: InsightsWeek,
    rows: List<List<Long>>,
    max: Long,
    blockHours: Int,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val blocks = rows.first().size
    val empty = emptyMark()
    val full = SeriesColors.slot(1)
    val outline = MaterialTheme.colorScheme.onSurface
    fun cellAt(at: Offset, size: IntSize): Int {
        val along = (at.x / size.width).coerceIn(0f, 1f).let { if (rtl) 1 - it else it }
        val block = (along * blocks).toInt().coerceAtMost(blocks - 1)
        val day = (at.y / size.height * rows.size).toInt().coerceIn(rows.indices)
        return day * blocks + block
    }
    Column(
        Modifier
            .fillMaxWidth()
            .pointerInput(rows, rtl, onSelect) { detectTapGestures { onSelect(cellAt(it, size)) } }
            .pointerInput(rows, rtl, onSelect) {
                detectHorizontalDragGestures { change, _ -> onSelect(cellAt(change.position, size)) }
            },
    ) {
        rows.forEachIndexed { day, values ->
            val description = dayDescription(week, day, values, blockHours)
            Canvas(Modifier.fillMaxWidth().height(ROW_HEIGHT).semantics { contentDescription = description }) {
                val gap = 2.dp.toPx()
                val width = size.width / blocks
                val corner = CornerRadius(4.dp.toPx())
                values.forEachIndexed { block, value ->
                    val left = width * (if (rtl) blocks - 1 - block else block)
                    val cell = Size(width - gap, size.height - gap)
                    drawRoundRect(cellColor(value, max, empty, full), Offset(left + gap / 2, gap / 2), cell, corner)
                    if (day * blocks + block == selected) {
                        drawRoundRect(outline, Offset(left + gap / 2, gap / 2), cell, corner, Stroke(2.dp.toPx()))
                    }
                }
            }
        }
    }
}

/** A day is read out as one line: a reader can't step through cells this small. */
@Composable
private fun dayDescription(week: InsightsWeek, day: Int, values: List<Long>, blockHours: Int): String {
    val name = week.days[day].name
    val count = formatCount(values.sum(), LocalDateTimeFormat.current.localeTag)
    val total = stringResource(Res.string.insights_message_count, count)
    val top = values.indexOf(values.max()) * blockHours
    val busiest = stringResource(Res.string.insights_week_busiest, week.hours[top], week.hours[top + blockHours])
    return if (values.sum() == 0L) "$name, $total" else "$name, $total, $busiest"
}

@Composable
private fun HourTicks(hours: List<String>) {
    val every = if (LocalDensity.current.fontScale > LARGE_TEXT) TICK_HOURS * 2 else TICK_HOURS
    Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
        hours.dropLast(1).filterIndexed { hour, _ -> hour % every == 0 }.forEach {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun Scale() {
    val empty = emptyMark()
    val full = SeriesColors.slot(1)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.clearAndSetSemantics {},
    ) {
        val style = MaterialTheme.typography.labelMedium
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        Text(stringResource(Res.string.insights_less), style = style, color = muted)
        for (step in 0L..SCALE_STEPS) {
            Box(Modifier.size(12.dp).background(cellColor(step, SCALE_STEPS, empty, full), RoundedCornerShape(4.dp)))
        }
        Text(stringResource(Res.string.insights_more), style = style, color = muted)
    }
}

/** One hue from faint to full; a single message already stands apart from none. */
private fun cellColor(value: Long, max: Long, empty: Color, full: Color): Color =
    if (value <= 0) empty else full.copy(alpha = FAINTEST + (1 - FAINTEST) * value / max)

private val ROW_HEIGHT = 28.dp
private const val TICK_HOURS = 6
private const val LARGE_TEXT = 1.5f
private const val SCALE_STEPS = 4L
private const val FAINTEST = 0.2f
