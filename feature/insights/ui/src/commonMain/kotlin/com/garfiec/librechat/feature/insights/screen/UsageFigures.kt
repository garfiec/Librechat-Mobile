package com.garfiec.librechat.feature.insights.screen

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.common.datetime.ResolvedDateTimeFormat
import com.garfiec.librechat.core.common.datetime.parseIsoInstantOrNull
import com.garfiec.librechat.core.model.insights.UsageDay
import com.garfiec.librechat.core.model.insights.UsageDetail
import com.garfiec.librechat.core.model.insights.UsageKind
import com.garfiec.librechat.core.model.insights.UsagePeriod
import com.garfiec.librechat.core.model.insights.UsageRow
import com.garfiec.librechat.core.model.insights.UsageSection
import com.garfiec.librechat.feature.insights.resources.Res
import com.garfiec.librechat.feature.insights.resources.insights_endpoint_agents
import com.garfiec.librechat.feature.insights.resources.insights_usage_agent
import com.garfiec.librechat.feature.insights.resources.insights_usage_agent_help
import com.garfiec.librechat.feature.insights.resources.insights_usage_mcp_help
import com.garfiec.librechat.feature.insights.resources.insights_usage_mcp_server
import com.garfiec.librechat.feature.insights.resources.insights_usage_mcp_servers
import com.garfiec.librechat.feature.insights.resources.insights_usage_prompt
import com.garfiec.librechat.feature.insights.resources.insights_usage_prompt_help
import com.garfiec.librechat.feature.insights.resources.insights_usage_prompts
import com.garfiec.librechat.feature.insights.resources.insights_usage_skill
import com.garfiec.librechat.feature.insights.resources.insights_usage_skill_help
import com.garfiec.librechat.feature.insights.resources.insights_usage_skills
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Clock
import kotlin.time.Instant

/** [source] is what the row was drawn from. */
@Immutable
data class UsageItemRow(
    val source: UsageRow,
    val key: String,
    val name: String,
    val kind: StringResource?,
    val uses: String,
    val people: String,
    val lastUsed: Instant?,
    /** Of the most used one here, 0 to 1. */
    val share: Float,
)

@Immutable
data class UsageFigures(
    val uses: String,
    val people: String,
    val lastUsed: Instant?,
    val bars: List<ChartBar>,
    val isEmpty: Boolean,
)

fun usageItemRows(rows: List<UsageRow>, localeTag: String): List<UsageItemRow> {
    val most = rows.maxOfOrNull { it.uses }?.coerceAtLeast(1) ?: 1
    return rows.map {
        UsageItemRow(
            source = it,
            key = "${it.kind}:${it.itemId}",
            name = it.name.ifBlank { it.itemId },
            kind = UsageKind.of(it.kind)?.one,
            uses = formatCount(it.uses, localeTag),
            people = formatCount(it.users, localeTag),
            lastUsed = it.lastUsed?.let(::parseIsoInstantOrNull),
            share = it.uses.toFloat() / most,
        )
    }
}

fun usageFigures(section: UsageSection, period: UsagePeriod, format: ResolvedDateTimeFormat) =
    usageFigures(UsageDetail(uses = section.uses, users = section.users, daily = section.daily), period, format)

fun usageFigures(
    detail: UsageDetail,
    period: UsagePeriod,
    format: ResolvedDateTimeFormat,
    now: Instant = Clock.System.now(),
) = UsageFigures(
    uses = formatCount(detail.uses, format.localeTag),
    people = formatCount(detail.users, format.localeTag),
    lastUsed = detail.lastUsed?.let(::parseIsoInstantOrNull),
    bars = if (detail.limited || detail.uses == 0L) emptyList() else dayBars(detail.daily, period, format, now),
    isEmpty = detail.uses == 0L,
)

/** A bar for every day of [period], the unused ones too. */
private fun dayBars(daily: List<UsageDay>, period: UsagePeriod, format: ResolvedDateTimeFormat, now: Instant): List<ChartBar> {
    fun day(at: Instant) = at.toLocalDateTime(TimeZone.UTC).date
    val (first, last) = when (period) {
        is UsagePeriod.Rolling -> day(now).let { it.minus(period.days - 1, DateTimeUnit.DAY) to it }
        is UsagePeriod.Between -> day(period.from) to day(period.to)
    }
    val uses = daily.associate { it.date to it.uses }
    val days = generateSequence(first) { it.plus(1, DateTimeUnit.DAY) }.takeWhile { it <= last }.toList()
    val (tick, name) = dayPatterns(format, days.size)
    return days.map {
        val at = it.atStartOfDayIn(TimeZone.UTC)
        ChartBar(format.format(at, tick, TimeZone.UTC), format.format(at, name, TimeZone.UTC), uses[it.toString()] ?: 0)
    }
}

internal val UsageKind.one: StringResource
    get() = when (this) {
        UsageKind.SKILL -> Res.string.insights_usage_skill
        UsageKind.PROMPT -> Res.string.insights_usage_prompt
        UsageKind.MCP -> Res.string.insights_usage_mcp_server
        UsageKind.AGENT -> Res.string.insights_usage_agent
    }

internal val UsageKind.many: StringResource
    get() = when (this) {
        UsageKind.SKILL -> Res.string.insights_usage_skills
        UsageKind.PROMPT -> Res.string.insights_usage_prompts
        UsageKind.MCP -> Res.string.insights_usage_mcp_servers
        UsageKind.AGENT -> Res.string.insights_endpoint_agents
    }

/** What counts as a use. */
internal val UsageKind.help: StringResource
    get() = when (this) {
        UsageKind.SKILL -> Res.string.insights_usage_skill_help
        UsageKind.PROMPT -> Res.string.insights_usage_prompt_help
        UsageKind.MCP -> Res.string.insights_usage_mcp_help
        UsageKind.AGENT -> Res.string.insights_usage_agent_help
    }
