package com.garfiec.librechat.core.model.insights

import com.garfiec.librechat.core.model.config.StartupConfig
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * The usage dashboard (`/api/insights`, 0.9.0-rc1). v0.8.8 and v0.8.9 answer the same paths with an
 * older shape these types can't read, so callers gate on the version first.
 */

/** Picked days, both included. The server answers for at most [MAX_DAYS]. */
data class InsightsDates(val start: LocalDate, val end: LocalDate) {
    companion object {
        const val MAX_DAYS = 30
    }
}

/** What to answer for: the rolling [range], or [dates] in its place. [agentId] narrows [scope] to one agent. */
data class InsightsQuery(val range: String, val dates: InsightsDates?, val scope: String, val agentId: String?)

/** Whose activity the figures cover, as the server names them. */
object InsightsScope {
    /** Every conversation on the server. */
    const val ALL = "all"

    /** Only the agents this viewer may see insights for. */
    const val AGENTS = "agents"
}

@Serializable
data class InsightsAccess(
    val access: Boolean = false,
    /** What this viewer can read, most inclusive first. */
    val scopes: List<String> = emptyList(),
)

@Serializable
data class InsightsOverview(
    val scope: String = InsightsScope.AGENTS,
    /** The agents this viewer can narrow the figures to. */
    val agents: List<InsightsAgent> = emptyList(),
    val range: InsightsRange = InsightsRange(),
    val summary: InsightsSummary = InsightsSummary(),
    /** The same length of time just before. */
    val previous: InsightsSummary = InsightsSummary(),
    val timeline: List<InsightsPoint> = emptyList(),
    /** Oldest first, so bucket i pairs with `timeline[i]`. */
    val previousTimeline: List<InsightsPoint> = emptyList(),
    /** Costliest first, or busiest where no spend was recorded; the server cuts the list short. */
    val models: List<InsightsModel> = emptyList(),
    /** Busiest first, uncut; only for [InsightsScope.ALL]. */
    val endpoints: List<InsightsEndpoint> = emptyList(),
    /** Busiest first; the server cuts the list short. */
    val topAgents: List<InsightsTopAgent> = emptyList(),
    /** Messages people sent, by weekday (0 is Sunday) then hour, in the time zone the request named. */
    val heatmap: List<List<Long>> = emptyList(),
    val quality: InsightsQuality = InsightsQuality(),
    /** Most messages first; the server cuts the list short. */
    val topUsers: List<InsightsUser> = emptyList(),
    /**
     * Who wrote nothing in the 28 days up to the period's end but did before that, back to 28 days
     * before its start. Latest first; the server cuts the list short.
     */
    val churnedUsers: List<InsightsUser> = emptyList(),
)

/** [name] and [email] are blank for an account that is gone. */
@Serializable
data class InsightsUser(
    val userId: String,
    val name: String = "",
    val email: String = "",
    /** In the period for the top list, ever for the churned one. */
    val messages: Long = 0,
    /** An ISO instant, only in the churned list. */
    val lastSeen: String? = null,
)

/** One page of the conversations in a period, newest first. Temporary chats are never among them. */
@Serializable
data class InsightsConversations(
    val conversations: List<InsightsConversation> = emptyList(),
    val pages: Int = 1,
) {
    companion object {
        /** The server ignores a shorter search and answers with everything (upstream `INSIGHTS_SEARCH_MIN_LENGTH`). */
        const val SEARCH_MIN_LENGTH = 3
    }
}

/** The server fills in a blank for whatever it doesn't know. */
@Serializable
data class InsightsConversation(
    val conversationId: String,
    val title: String = "",
    val agentName: String = "",
    val endpoint: String = "",
    val model: String = "",
    /** An ISO instant. */
    val date: String = "",
    val userId: String = "",
    val name: String = "",
    val firstMessage: String = "",
    val messages: Long = 0,
)

/** [cost] is US dollars; null when the server recorded no spend at all. */
@Serializable
data class InsightsModel(val model: String = "", val messages: Long = 0, val cost: Double? = null)

@Serializable
data class InsightsEndpoint(val endpoint: String = "", val conversations: Long = 0)

@Serializable
data class InsightsTopAgent(val id: String, val name: String = "", val conversations: Long = 0, val users: Long = 0)

@Serializable
data class InsightsQuality(
    val responses: Long = 0,
    val errors: Long = 0,
    val positive: Long = 0,
    val negative: Long = 0,
)

@Serializable
data class InsightsAgent(val id: String, val name: String = "", val avatar: String? = null)

@Serializable
data class InsightsRange(
    /** `hour` for the last 24 hours, `day` otherwise. */
    val bucket: String = "day",
)

@Serializable
data class InsightsSummary(
    val totalUsers: Long = 0,
    val totalConversations: Long = 0,
    val totalMessages: Long = 0,
    val totalTokens: Long = 0,
    /** US dollars; null when the server recorded no spend. */
    val totalCost: Double? = null,
    /** Accounts created in the period; only for [InsightsScope.ALL]. */
    val newUsers: Long? = null,
)

/** One day (`2026-12-08`) or hour (`2026-12-08T14`), in the time zone the request named. */
@Serializable
data class InsightsPoint(
    val date: String,
    val conversations: Long = 0,
    val users: Long = 0,
    val messages: Long = 0,
    val totalTokens: Long = 0,
)

/**
 * Whether to ask the server for Insights at all (web `insightsAvailable`): admins read it unless
 * `interface.insights` is off, everyone else once `insightsEnabled` is on. `/api/insights/access`
 * then decides.
 */
fun insightsOffered(config: StartupConfig?, isAdmin: Boolean): Boolean = when {
    config == null -> false
    config.insightsEnabled == true -> true
    else -> isAdmin && !insightsTurnedOff(config.interfaceConfig?.insights)
}

/** `interface.insights` is a boolean or `{enabled?, limit?}`; absent is on. */
private fun insightsTurnedOff(setting: JsonElement?): Boolean {
    val enabled = (setting as? JsonObject)?.get("enabled") ?: setting
    return (enabled as? JsonPrimitive)?.booleanOrNull == false
}
