package com.garfiec.librechat.feature.insights.screen

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.common.datetime.ResolvedDateTimeFormat
import com.garfiec.librechat.core.common.datetime.parseIsoInstantOrNull
import com.garfiec.librechat.core.common.datetime.platformBestPattern
import com.garfiec.librechat.core.common.extensions.formatLocalizedNumber
import com.garfiec.librechat.core.model.endpoint.endpointDisplayName
import com.garfiec.librechat.core.model.insights.InsightsOverview
import com.garfiec.librechat.core.model.insights.InsightsQuality
import com.garfiec.librechat.core.model.insights.InsightsUser
import com.garfiec.librechat.core.ui.contextusage.formatCost
import com.garfiec.librechat.feature.insights.resources.Res
import com.garfiec.librechat.feature.insights.resources.insights_endpoint_agents
import com.garfiec.librechat.feature.insights.resources.insights_endpoints
import com.garfiec.librechat.feature.insights.resources.insights_other
import com.garfiec.librechat.feature.insights.resources.insights_responses_by_model
import com.garfiec.librechat.feature.insights.resources.insights_spend_by_model
import com.garfiec.librechat.feature.insights.resources.insights_unknown
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.jetbrains.compose.resources.StringResource

/** How a whole splits into named parts, largest first; no [rows] when there was nothing to split. */
@Immutable
data class InsightsShares(val title: StringResource, val rows: List<InsightsShare>)

/** One part: a [name] from the server, or a [label] of ours. */
@Immutable
data class InsightsShare(
    val name: String = "",
    val label: StringResource? = null,
    val value: String,
    val percent: String,
    /** 0 to 1. */
    val share: Float,
    /** The series colour; null for the rest that isn't named. */
    val slot: Int?,
)

@Immutable
data class InsightsAgentRow(
    val id: String,
    val name: String,
    /** As the server sent it, so it may be a path on that server. */
    val avatar: String?,
    val conversations: String,
    val people: String,
    /** Against the busiest agent, 0 to 1. */
    val share: Float,
)

/** Who wrote most, and who stopped writing. */
@Immutable
data class InsightsPeople(val top: List<InsightsPerson>, val quiet: List<InsightsPerson>)

/** [name] and [email] are null when the server knows none. */
@Immutable
data class InsightsPerson(
    val id: String,
    val name: String?,
    val email: String?,
    val messages: String,
    /** Of every message in the period; null for someone who has gone quiet. */
    val percent: String?,
    /** The day of the last message, only for someone who has gone quiet. */
    val lastSeen: String?,
)

@Immutable
data class InsightsWeek(
    /** Monday first. */
    val days: List<InsightsDay>,
    /** The start of each hour of a day, and of the next day. */
    val hours: List<String>,
)

@Immutable
data class InsightsDay(val short: String, val name: String, val messages: List<Long>)

@Immutable
data class InsightsQualityFigures(val positive: InsightsRate, val failed: InsightsRate)

/** [share] of [whole]; [percent] is null when the whole is nothing. */
@Immutable
data class InsightsRate(val percent: String?, val share: Float, val part: String, val rest: String, val whole: String)

internal fun modelShares(overview: InsightsOverview, localeTag: String): InsightsShares {
    val priced = overview.models.any { it.cost != null }
    val parts = overview.models.map { model ->
        Part(model.model, if (priced) model.cost ?: 0.0 else model.messages.toDouble())
    }
    return InsightsShares(
        title = if (priced) Res.string.insights_spend_by_model else Res.string.insights_responses_by_model,
        rows = shares(
            parts = parts,
            shown = MODELS_SHOWN,
            whole = (if (priced) overview.summary.totalCost else null) ?: overview.quality.responses.toDouble(),
            localeTag = localeTag,
            // US dollars, as the spend figure is.
            display = { if (priced) formatCost(it, null, localeTag) else formatCount(it.toLong(), localeTag) },
            slots = List(parts.size) { it + 1 },
        ),
    )
}

internal fun endpointShares(overview: InsightsOverview, localeTag: String): InsightsShares {
    val named = overview.endpoints.take(ENDPOINTS_SHOWN).map { it.endpoint }
    val free = (1..SERIES).filterNot { it in named.map(EndpointSlots::get) }.iterator()
    return InsightsShares(
        title = Res.string.insights_endpoints,
        rows = shares(
            parts = overview.endpoints.map { Part(it.endpoint, it.conversations.toDouble()) },
            shown = ENDPOINTS_SHOWN,
            whole = overview.summary.totalConversations.toDouble(),
            localeTag = localeTag,
            display = { formatCount(it.toLong(), localeTag) },
            slots = named.map { EndpointSlots[it] ?: free.next() },
        ).map {
            if (it.name == "agents") {
                it.copy(label = Res.string.insights_endpoint_agents)
            } else {
                it.copy(name = endpointDisplayName(it.name, null))
            }
        },
    )
}

private class Part(val name: String, val value: Double)

/** The first [shown] parts, then the rest of [whole], which counts what the server left out of the list. */
private fun shares(
    parts: List<Part>,
    shown: Int,
    whole: Double,
    localeTag: String,
    display: (Double) -> String,
    slots: List<Int>,
): List<InsightsShare> {
    val total = maxOf(whole, parts.sumOf { it.value })
    if (total <= 0) return emptyList()

    fun row(value: Double, name: String, label: StringResource?, slot: Int?) = InsightsShare(
        name = name,
        label = label,
        value = display(value),
        percent = percent(value / total, localeTag),
        share = (value / total).toFloat(),
        slot = slot,
    )
    val named = parts.take(shown).filter { it.value > 0 }
    val rest = total - named.sumOf { it.value }
    return named.mapIndexed { index, part ->
        row(part.value, part.name, Res.string.insights_unknown.takeIf { part.name.isBlank() }, slots[index])
    } + if (rest / total > ROUNDING) listOf(row(rest, "", Res.string.insights_other, null)) else emptyList()
}

internal fun agentRows(overview: InsightsOverview, localeTag: String): List<InsightsAgentRow> {
    val avatars = overview.agents.associate { it.id to it.avatar }
    val busiest = overview.topAgents.maxOfOrNull { it.conversations }?.coerceAtLeast(1) ?: 1
    return overview.topAgents.take(AGENTS_SHOWN).map {
        InsightsAgentRow(
            id = it.id,
            name = it.name.ifBlank { it.id },
            avatar = avatars[it.id],
            conversations = formatCount(it.conversations, localeTag),
            people = formatCount(it.users, localeTag),
            share = it.conversations.toFloat() / busiest,
        )
    }
}

internal fun insightsPeople(overview: InsightsOverview, format: ResolvedDateTimeFormat): InsightsPeople {
    fun person(user: InsightsUser, percent: String?, lastSeen: String?) = InsightsPerson(
        id = user.userId,
        name = user.name.trim().ifEmpty { null },
        email = user.email.ifBlank { null },
        messages = formatCount(user.messages, format.localeTag),
        percent = percent,
        lastSeen = lastSeen,
    )
    val total = overview.summary.totalMessages.coerceAtLeast(1)
    return InsightsPeople(
        top = overview.topUsers.map { person(it, percent(it.messages.toDouble() / total, format.localeTag), null) },
        quiet = overview.churnedUsers.map { user ->
            person(user, null, user.lastSeen?.let(::parseIsoInstantOrNull)?.let { format.format(it, format.patterns.dateWithYear) })
        },
    )
}

internal fun insightsWeek(heatmap: List<List<Long>>, format: ResolvedDateTimeFormat): InsightsWeek? {
    if (heatmap.all { day -> day.all { it == 0L } }) return null
    val short = platformBestPattern("EEE", format.localeTag)
    val full = platformBestPattern("EEEE", format.localeTag)

    // January 2023 began on a Sunday, as the server's week does.
    fun at(day: Int, hour: Int = 0) = LocalDateTime(2023, 1, day, hour, 0).toInstant(TimeZone.UTC)
    return InsightsWeek(
        days = List(DAYS) { index ->
            val weekday = (index + 1) % DAYS
            InsightsDay(
                short = format.format(at(weekday + 1), short, TimeZone.UTC),
                name = format.format(at(weekday + 1), full, TimeZone.UTC),
                messages = List(HOURS) { heatmap.getOrNull(weekday)?.getOrNull(it) ?: 0 },
            )
        },
        hours = List(HOURS + 1) { format.format(at(1, it % HOURS), format.patterns.time, TimeZone.UTC) },
    )
}

internal fun qualityFigures(quality: InsightsQuality, localeTag: String): InsightsQualityFigures {
    fun rate(part: Long, whole: Long) = InsightsRate(
        percent = if (whole > 0) percent(part.toDouble() / whole, localeTag) else null,
        share = if (whole > 0) part.toFloat() / whole else 0f,
        part = formatCount(part, localeTag),
        rest = formatCount(whole - part, localeTag),
        whole = formatCount(whole, localeTag),
    )
    return InsightsQualityFigures(
        positive = rate(quality.positive, quality.positive + quality.negative),
        failed = rate(quality.errors, quality.responses),
    )
}

/** Whole percents, with one decimal below ten, where a whole number would hide most of the change. */
private fun percent(share: Double, localeTag: String): String {
    val value = share * PERCENT
    return formatLocalizedNumber(value, localeTag, maxFractionDigits = if (value < DECIMAL_BELOW) 1 else 0) + "%"
}

/** The web's hues (`Insights/Usage.tsx`), so an endpoint keeps its colour whatever its rank. */
private val EndpointSlots = mapOf(
    "agents" to 1,
    "openAI" to 2,
    "anthropic" to 3,
    "google" to 4,
    "azureOpenAI" to 5,
    "bedrock" to 6,
    "assistants" to 7,
)

private const val SERIES = 8
private const val MODELS_SHOWN = 4
private const val ENDPOINTS_SHOWN = 5
private const val AGENTS_SHOWN = 6
private const val DAYS = 7
private const val HOURS = 24
private const val PERCENT = 100
private const val DECIMAL_BELOW = 9.95
private const val ROUNDING = 0.0005
