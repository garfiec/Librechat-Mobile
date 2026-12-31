package com.garfiec.librechat.core.model.insights

import kotlinx.serialization.Serializable
import kotlin.time.Instant

/*
 * How often each skill, prompt, MCP server and agent is used (`/api/insights/usage`, served while
 * `interface.usageStats` is on). The server counts by UTC day and keeps at most 90 of them.
 */

/** What usage is counted for; [wire] is the server's name (upstream `usageKinds`). */
enum class UsageKind(val wire: String) {
    SKILL("skill"),
    PROMPT("prompt"),
    MCP("mcp"),
    AGENT("agent"),
    ;

    companion object {
        fun of(wire: String): UsageKind? = entries.firstOrNull { it.wire == wire }
    }
}

/** [id] is a prompt group's or skill's `_id`, an agent's `agent_…`, or an MCP server's `dbId`
 * (`config:` and its name for one from the server's config). */
data class UsageItem(val kind: UsageKind, val id: String)

/** The days asked about. */
sealed interface UsagePeriod {
    /** The last [days], today included. The server takes no other number. */
    enum class Rolling(val days: Int) : UsagePeriod { WEEK(7), MONTH(30), QUARTER(90) }

    /** Every UTC day between the two, both included. Only administrators may ask for it. */
    data class Between(val from: Instant, val to: Instant) : UsagePeriod
}

/** Days without a use are left out. */
@Serializable
data class UsageDay(val date: String, val uses: Long = 0)

@Serializable
data class UsageRow(
    val kind: String,
    val itemId: String,
    val name: String = "",
    val uses: Long = 0,
    val users: Long = 0,
    /** An ISO instant. */
    val lastUsed: String? = null,
)

@Serializable
data class UsagePage(val items: List<UsageRow> = emptyList(), val hasMore: Boolean = false)

/** Everything of one kind together. */
@Serializable
data class UsageSection(
    val kind: String,
    val uses: Long = 0,
    val users: Long = 0,
    val daily: List<UsageDay> = emptyList(),
)

@Serializable
data class UsageDetail(
    val name: String = "",
    val uses: Long = 0,
    val users: Long = 0,
    /** An ISO instant. */
    val lastUsed: String? = null,
    val daily: List<UsageDay> = emptyList(),
    /** The owner gets [uses] and [users] alone while fewer than five people used it. */
    val limited: Boolean = false,
    /** The server's records start after the period does. */
    val partial: Boolean = false,
)

/** One item's report. [detail] answers [period]; it is null while loading and after a failure. */
data class ItemUsageState(
    val item: UsageItem,
    val name: String = "",
    val period: UsagePeriod,
    val detail: UsageDetail? = null,
    val failed: Boolean = false,
    /** Gone, or not this account's to read. */
    val unavailable: Boolean = false,
    /** Some period has been answered or has failed; a page that can't tell whether the viewer owns [item] draws nothing before. */
    val answered: Boolean = false,
)
