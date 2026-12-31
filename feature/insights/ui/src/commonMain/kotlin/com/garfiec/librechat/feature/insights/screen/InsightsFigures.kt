package com.garfiec.librechat.feature.insights.screen

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.common.datetime.DateFormatStyle
import com.garfiec.librechat.core.common.datetime.ResolvedDateTimeFormat
import com.garfiec.librechat.core.common.datetime.platformBestPattern
import com.garfiec.librechat.core.common.extensions.formatLocalizedNumber
import com.garfiec.librechat.core.model.insights.InsightsOverview
import com.garfiec.librechat.core.model.insights.InsightsPoint
import com.garfiec.librechat.core.model.insights.InsightsScope
import com.garfiec.librechat.core.model.usage.formatTokens
import com.garfiec.librechat.core.ui.contextusage.formatCost
import com.garfiec.librechat.feature.insights.resources.Res
import com.garfiec.librechat.feature.insights.resources.insights_active_users
import com.garfiec.librechat.feature.insights.resources.insights_conversations
import com.garfiec.librechat.feature.insights.resources.insights_messages
import com.garfiec.librechat.feature.insights.resources.insights_people
import com.garfiec.librechat.feature.insights.resources.insights_spend
import com.garfiec.librechat.feature.insights.resources.insights_tokens
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toInstant
import org.jetbrains.compose.resources.StringResource
import kotlin.math.absoluteValue
import kotlin.math.roundToLong
import kotlin.time.Instant

/** The overview as the screen draws it. */
@Immutable
data class InsightsFigures(
    val tiles: List<InsightsTile>,
    val buckets: List<InsightsBucket>,
    /** Nobody chatted in this period or the one before, so there is nothing to compare either. */
    val isEmpty: Boolean,
    val models: InsightsShares,
    /** Null where one agent is in focus, which leaves nothing to rank. */
    val agents: List<InsightsAgentRow>?,
    /** Null where nobody wrote a message. */
    val week: InsightsWeek?,
    val quality: InsightsQualityFigures,
    /** Null under the agents scope, whose conversations all share one endpoint. */
    val endpoints: InsightsShares?,
    val people: InsightsPeople,
    val conversations: String,
)

@Immutable
data class InsightsTile(
    val label: StringResource,
    val value: String,
    val change: InsightsChange?,
    /** The previous period's value; null when it was nothing. */
    val previous: String? = null,
    /** Accounts created in the period, where the server counts them. */
    val newAccounts: String? = null,
)

sealed interface InsightsChange {
    /** Something where there was nothing. */
    data object New : InsightsChange

    /** [percent] is unsigned; [direction] is -1, 0 or 1. [neutral] when neither way is good news. */
    data class By(val percent: String, val direction: Int, val neutral: Boolean) : InsightsChange
}

@Immutable
data class InsightsBucket(
    /** The axis label. */
    val tick: String,
    /** The full name, for the readout. */
    val name: String,
    val current: InsightsPoint,
    val previous: InsightsPoint?,
)

enum class InsightsMetric(val label: StringResource, val of: (InsightsPoint) -> Long) {
    MESSAGES(Res.string.insights_messages, InsightsPoint::messages),
    CONVERSATIONS(Res.string.insights_conversations, InsightsPoint::conversations),
    PEOPLE(Res.string.insights_people, InsightsPoint::users),
    TOKENS(Res.string.insights_tokens, InsightsPoint::totalTokens),
    ;

    fun format(value: Long, localeTag: String): String =
        if (this == TOKENS) formatTokens(value) else formatCount(value, localeTag)
}

/** [oneAgent] when the figures cover a single agent. */
fun insightsFigures(overview: InsightsOverview, format: ResolvedDateTimeFormat, oneAgent: Boolean = false): InsightsFigures {
    val now = overview.summary
    val before = overview.previous
    val locale = format.localeTag
    fun count(label: StringResource, current: Long, previous: Long, newAccounts: Long? = null) = InsightsTile(
        label = label,
        value = formatCount(current, locale),
        change = changeOf(current.toDouble(), previous.toDouble(), locale),
        previous = previous.takeIf { it > 0 }?.let { formatCount(it, locale) },
        newAccounts = newAccounts?.let { formatCount(it, locale) },
    )
    val cost = now.totalCost
    val costBefore = before.totalCost ?: 0.0
    return InsightsFigures(
        tiles = listOf(
            count(Res.string.insights_active_users, now.totalUsers, before.totalUsers, now.newUsers),
            count(Res.string.insights_conversations, now.totalConversations, before.totalConversations),
            count(Res.string.insights_messages, now.totalMessages, before.totalMessages),
            // Always US dollars: the server doesn't convert it to `interface.currency`.
            if (cost != null) {
                InsightsTile(
                    label = Res.string.insights_spend,
                    value = formatCost(cost, null, locale),
                    change = changeOf(cost, costBefore, locale, neutral = true),
                    previous = costBefore.takeIf { it > 0 }?.let { formatCost(it, null, locale) },
                )
            } else {
                InsightsTile(
                    label = Res.string.insights_tokens,
                    value = formatTokens(now.totalTokens),
                    change = changeOf(now.totalTokens.toDouble(), before.totalTokens.toDouble(), locale),
                    previous = before.totalTokens.takeIf { it > 0 }?.let { formatTokens(it) },
                )
            },
        ),
        buckets = buckets(overview, format),
        isEmpty = listOf(now, before).all { it.totalMessages == 0L && it.totalConversations == 0L },
        models = modelShares(overview, locale),
        agents = if (oneAgent) null else agentRows(overview, locale),
        week = insightsWeek(overview.heatmap, format),
        quality = qualityFigures(overview.quality, locale),
        endpoints = if (overview.scope == InsightsScope.ALL) endpointShares(overview, locale) else null,
        people = insightsPeople(overview, format),
        conversations = formatCount(now.totalConversations, locale),
    )
}

private fun changeOf(current: Double, previous: Double, localeTag: String, neutral: Boolean = false): InsightsChange? {
    if (previous <= 0) return if (current > 0) InsightsChange.New else null
    val percent = ((current - previous) / previous * PERCENT).roundToLong()
    return InsightsChange.By(
        percent = formatCount(percent.absoluteValue, localeTag),
        direction = percent.compareTo(0),
        neutral = neutral || percent == 0L,
    )
}

private fun buckets(overview: InsightsOverview, format: ResolvedDateTimeFormat): List<InsightsBucket> {
    val (tick, name) = if (overview.range.bucket == "hour") {
        format.patterns.time to format.patterns.weekdayTime
    } else {
        dayPatterns(format, overview.timeline.size)
    }
    return overview.timeline.mapIndexed { index, point ->
        val at = bucketStart(point.date)
        InsightsBucket(
            tick = at?.let { format.format(it, tick, TimeZone.UTC) } ?: point.date,
            name = at?.let { format.format(it, name, TimeZone.UTC) } ?: point.date,
            current = point,
            previous = overview.previousTimeline.getOrNull(index),
        )
    }
}

/** How a chart of [days] days labels one on its axis, and names it in full. */
internal fun dayPatterns(format: ResolvedDateTimeFormat, days: Int): Pair<String, String> {
    val weekday = platformBestPattern("EEE", format.localeTag)
    val date = format.patterns.dateNoYear
    return Pair(
        if (days <= DAYS_IN_WEEK) weekday else date,
        if (format.prefs.date == DateFormatStyle.SYSTEM) platformBestPattern("EEEMMMd", format.localeTag) else "$weekday, $date",
    )
}

/** A bucket key is already local time (`2026-12-08`, `2026-12-08T14`); read as UTC and shown in UTC it stays as sent. */
private fun bucketStart(key: String): Instant? = runCatching {
    if ('T' in key) {
        LocalDateTime.parse("$key:00").toInstant(TimeZone.UTC)
    } else {
        LocalDate.parse(key).atStartOfDayIn(TimeZone.UTC)
    }
}.getOrNull()

/** The smallest round axis top, split in two whole halves, that fits [max]. */
internal fun axisTop(max: Long): Long {
    var magnitude = 1L
    while (true) {
        AXIS_STEPS.firstOrNull { it * magnitude * 2 >= max }?.let { return it * magnitude * 2 }
        magnitude *= AXIS_BASE
    }
}

internal fun formatCount(value: Long, localeTag: String): String = formatLocalizedNumber(value.toDouble(), localeTag)

private const val PERCENT = 100
private const val DAYS_IN_WEEK = 7
private const val AXIS_BASE = 10L
private val AXIS_STEPS = listOf(1L, 2L, 3L, 4L, 5L, 7L)
