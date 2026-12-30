package com.garfiec.librechat.core.model.insights

import com.garfiec.librechat.core.model.config.StartupConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * The usage dashboard (`/api/insights`, 0.9.0-rc1). v0.8.8 and v0.8.9 answer the same paths with an
 * older shape these types can't read, so callers gate on the version first.
 */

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
)

@Serializable
data class InsightsAgent(val id: String, val name: String = "")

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
