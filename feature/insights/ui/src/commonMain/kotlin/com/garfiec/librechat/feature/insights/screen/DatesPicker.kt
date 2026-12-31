package com.garfiec.librechat.feature.insights.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DateRangePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.datetime.ResolvedDateTimeFormat
import com.garfiec.librechat.core.model.insights.InsightsDates
import com.garfiec.librechat.core.model.insights.UsagePeriod
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveFilterChip
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.LowProfileDragHandle
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.feature.insights.resources.Res
import com.garfiec.librechat.feature.insights.resources.insights_apply
import com.garfiec.librechat.feature.insights.resources.insights_choose_dates
import com.garfiec.librechat.feature.insights.resources.insights_dates
import com.garfiec.librechat.feature.insights.resources.insights_dates_hint
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.daysUntil
import kotlinx.datetime.todayIn
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

/** Picked days, in place of the rolling periods beside it. */
@Composable
internal fun DatesPicker(dates: InsightsDates?, onSelect: (InsightsDates) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val format = LocalDateTimeFormat.current
    AdaptiveFilterChip(
        selected = dates != null,
        onClick = { open = true },
        label = { Text(dates?.let { datesLabel(it, format) } ?: stringResource(Res.string.insights_dates)) },
        trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null) },
        modifier = modifier,
    )
    if (open) {
        DatesSheet(
            dates = dates,
            onSelect = {
                open = false
                onSelect(it)
            },
            onDismiss = { open = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DatesSheet(dates: InsightsDates?, onSelect: (InsightsDates) -> Unit, onDismiss: () -> Unit) {
    val today = remember { Clock.System.todayIn(TimeZone.currentSystemDefault()) }
    val state = rememberDateRangePickerState(
        initialSelectedStartDateMillis = dates?.start?.utcMillis(),
        initialSelectedEndDateMillis = dates?.end?.utcMillis(),
        initialDisplayedMonthMillis = (dates?.start ?: today).utcMillis(),
        yearRange = today.year - YEARS_BACK..today.year,
        selectableDates = remember(today) { UpTo(today) },
    )
    val picked = state.picked()
    val tooLong = picked != null && picked.start.daysUntil(picked.end) >= InsightsDates.MAX_DAYS
    AdaptiveModalBottomSheet(
        onDismissRequest = onDismiss,
        dragHandle = { LowProfileDragHandle() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(Res.string.insights_choose_dates),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    picked?.takeIf { !tooLong }?.let { datesLabel(it, LocalDateTimeFormat.current) }
                        ?: stringResource(Res.string.insights_dates_hint, InsightsDates.MAX_DAYS.toString()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = with(MaterialTheme.colorScheme) { if (tooLong) error else onSurfaceVariant },
                )
            }
            DateRangePicker(
                state = state,
                title = null,
                headline = null,
                showModeToggle = false,
                colors = DatePickerDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.weight(1f, fill = false).padding(top = 8.dp),
            )
            AdaptiveButton(
                onClick = { picked?.let(onSelect) },
                enabled = picked != null && !tooLong,
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            ) { Text(stringResource(Res.string.insights_apply)) }
        }
    }
}

// M3 asks once whether a day can be picked, so this can't depend on the first day of the range.
@OptIn(ExperimentalMaterial3Api::class)
private class UpTo(private val today: LocalDate) : SelectableDates {
    override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis <= today.utcMillis()

    override fun isSelectableYear(year: Int): Boolean = year <= today.year
}

/** A first day alone is a range of that day. */
@OptIn(ExperimentalMaterial3Api::class)
private fun DateRangePickerState.picked(): InsightsDates? {
    val start = selectedStartDateMillis ?: return null
    return InsightsDates(utcDay(start), utcDay(selectedEndDateMillis ?: start))
}

internal fun datesLabel(dates: InsightsDates, format: ResolvedDateTimeFormat): String =
    listOf(dates.start, dates.end).distinct().joinToString(" – ") {
        format.format(it.atStartOfDayIn(TimeZone.UTC), format.patterns.dateNoYear, TimeZone.UTC)
    }

/** The UTC days [period] touches. */
internal fun periodLabel(period: UsagePeriod.Between, format: ResolvedDateTimeFormat): String =
    datesLabel(InsightsDates(utcDay(period.from.toEpochMilliseconds()), utcDay(period.to.toEpochMilliseconds())), format)

// M3's picker names a day by its midnight in UTC.
private fun LocalDate.utcMillis(): Long = atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()

private fun utcDay(millis: Long): LocalDate = LocalDate.fromEpochDays((millis / DAY_MILLIS).toInt())

private const val DAY_MILLIS = 86_400_000L
private const val YEARS_BACK = 5
