package com.garfiec.librechat.core.model

import com.garfiec.librechat.core.common.EndpointConstants
import kotlinx.serialization.Serializable

/**
 * Lightweight persisted agent summary used by quick-access surfaces (drawer, landing rail,
 * launcher shortcuts, Direct Share, widgets) before [AgentRepository] finishes warming up.
 */
@Serializable
data class CachedAgentSummary(
    val id: String,
    val name: String,
    val avatarUrl: String? = null,
    val model: String? = null,
)

/**
 * A user-pinned home-screen launcher shortcut pointing to a specific agent on a specific account.
 * Persisted locally so Settings can list/disable shortcuts and background sync can refresh labels
 * or avatars when an agent is renamed.
 */
@Serializable
data class AgentShortcutRecord(
    val shortcutId: String,
    val accountId: String,
    val agentId: String,
    val label: String,
    val customLabel: String? = null,
    val emoji: String? = null,
    val avatarUrl: String? = null,
) {
    /** The label shown under the launcher icon: custom override when set, else the synced name. */
    val displayLabel: String
        get() = customLabel?.takeIf { it.isNotBlank() } ?: label

    companion object {
        const val PREFIX = "agent:"
        const val PIN_PREFIX = "agent_pin:"
        private val VALID_AGENT_ID = Regex("^[A-Za-z0-9_-]{1,128}$")

        /** Deterministic ID for dynamic launcher shortcuts and Direct Share targets. */
        fun idFor(accountId: String, agentId: String): String = "$PREFIX$accountId:$agentId"

        /** Unique ID for a user-pinned home-screen shortcut so it never collides with dynamic shortcuts. */
        fun pinnedIdFor(accountId: String, agentId: String, uniqueSuffix: String): String =
            "$PIN_PREFIX$accountId:$agentId:$uniqueSuffix"

        /**
         * Parses a dynamic/Direct Share shortcut id produced by [idFor] into `(accountId, agentId)`,
         * or null when the id is not an agent shortcut or carries an invalid agent id.
         */
        fun parseId(shortcutId: String): Pair<String, String>? {
            if (!shortcutId.startsWith(PREFIX)) return null
            val rest = shortcutId.removePrefix(PREFIX)
            val sep = rest.lastIndexOf(':')
            if (sep <= 0 || sep >= rest.lastIndex) return null
            val accountId = rest.substring(0, sep)
            val agentId = rest.substring(sep + 1)
            if (accountId.isBlank() || !VALID_AGENT_ID.matches(agentId)) return null
            return accountId to agentId
        }
    }
}

/**
 * Pure ranking and ordering helpers shared across Android, iOS, and UI modules for starred agents
 * and launcher shortcuts.
 */
object AgentQuickAccess {
    /**
     * Additive virtual-send boost applied to starred items when ranking the 4-slot dynamic shortcut
     * menu, so starring an agent surfaces it quickly without permanently displacing a heavily used
     * daily model.
     */
    const val FAVORITE_SCORE_BOOST = 5

    /**
     * Resolves and orders the user's starred agents for quick-access surfaces (drawer, landing
     * rail). Combines live [liveAgents] with persisted [cachedAgents] (live wins on metadata),
     * drops unknown IDs that have neither live nor cached metadata, and orders MRU-first according
     * to [recentAgentIds] (falling back to the server-synced [favorites] order).
     */
    fun resolveStarredAgents(
        favorites: List<UserFavorite>,
        liveAgents: List<Agent>,
        cachedAgents: List<CachedAgentSummary>,
        recentAgentIds: List<String> = emptyList(),
    ): List<CachedAgentSummary> {
        val starredIds = favorites.mapNotNull { it.agentId?.takeIf(String::isNotBlank) }.distinct()
        if (starredIds.isEmpty()) return emptyList()

        val liveById = liveAgents.associateBy { it.id }
        val cachedById = cachedAgents.associateBy { it.id }
        val mruRank = recentAgentIds.withIndex().associate { (idx, id) -> id to idx }
        val favRank = starredIds.withIndex().associate { (idx, id) -> id to idx }

        return starredIds.mapNotNull { id ->
            val live = liveById[id]
            val cached = cachedById[id]
            when {
                live != null -> CachedAgentSummary(
                    id = live.id,
                    name = live.name?.takeIf { it.isNotBlank() } ?: cached?.name ?: return@mapNotNull null,
                    avatarUrl = live.avatarUrl ?: cached?.avatarUrl,
                    model = live.model ?: cached?.model,
                )
                cached != null && cached.name.isNotBlank() -> cached
                else -> null
            }
        }.sortedWith(
            compareBy<CachedAgentSummary> { mruRank[it.id] ?: Int.MAX_VALUE }
                .thenBy { favRank[it.id] ?: Int.MAX_VALUE },
        )
    }

    /**
     * Merges usage-ranked [topUsed] entries with server-synced [favorites] for the 4-slot app-icon
     * long-press menu (Android dynamic shortcuts & iOS quick actions):
     * 1. Bare agents without a human-readable label are dropped so opaque IDs never leak.
     * 2. Items in [favorites] get a [FAVORITE_SCORE_BOOST] virtual rank lift over unstarred items.
     * 3. If fewer than [limit] items are present (e.g. fresh install), remaining slots are
     *    backfilled directly from [favorites] (agents first, resolved via [knownAgents]).
     */
    fun rankShortcutsWithFavorites(
        topUsed: List<ModelRef>,
        favorites: List<UserFavorite>,
        knownAgents: List<CachedAgentSummary>,
        limit: Int,
    ): List<ModelRef> {
        if (limit <= 0) return emptyList()
        val agentsById = knownAgents.associateBy { it.id }
        val favoriteAgentIds = favorites.mapNotNull { it.agentId }.toSet()
        val favoriteSpecs = favorites.mapNotNull { it.spec }.toSet()
        val favoriteModels = favorites.mapNotNull { fav ->
            val ep = fav.endpoint
            val m = fav.model
            if (ep != null && m != null) ep to m else null
        }.toSet()

        fun ModelRef.isFavorite(): Boolean = when {
            spec != null -> spec in favoriteSpecs
            endpoint == EndpointConstants.AGENTS -> model in favoriteAgentIds
            else -> (endpoint to model) in favoriteModels
        }

        // Enrich bare agents from knownAgents and drop any whose display name is still unknown.
        val validUsed = topUsed.mapNotNull { enrichBareAgent(it, agentsById) }

        // Score descending by inverse position + favorite boost, keeping relative order on ties.
        val baseSize = validUsed.size
        val scoredUsed = validUsed.mapIndexed { index, ref ->
            val score = (baseSize - index) + if (ref.isFavorite()) FAVORITE_SCORE_BOOST else 0
            Triple(score, index, ref)
        }.sortedWith(
            compareByDescending<Triple<Int, Int, ModelRef>> { it.first }
                .thenBy { it.second },
        ).map { it.third }

        val result = mutableListOf<ModelRef>()
        val seenKeys = mutableSetOf<String>()
        fun addUnique(ref: ModelRef) {
            if (result.size >= limit) return
            val key = ref.shortcutDedupKey
            if (seenKeys.add(key)) result.add(ref)
        }

        scoredUsed.forEach(::addUnique)

        // Backfill remaining slots from favorites (agents first, then raw models).
        if (result.size < limit) {
            backfillFromFavorites(favorites, agentsById, ::addUnique)
        }
        return result
    }

    private fun backfillFromFavorites(
        favorites: List<UserFavorite>,
        agentsById: Map<String, CachedAgentSummary>,
        addUnique: (ModelRef) -> Unit,
    ) {
        favorites.mapNotNull { it.agentId }.forEach { agentId ->
            val summary = agentsById[agentId] ?: return@forEach
            if (summary.name.isNotBlank()) {
                addUnique(
                    ModelRef(
                        endpoint = EndpointConstants.AGENTS,
                        model = summary.id,
                        label = summary.name,
                        avatarUrl = summary.avatarUrl,
                    ),
                )
            }
        }
        favorites.forEach { fav ->
            val ep = fav.endpoint
            val model = fav.model
            if (fav.agentId == null && fav.spec == null && !ep.isNullOrBlank() && !model.isNullOrBlank()) {
                addUnique(ModelRef(endpoint = ep, model = model))
            }
        }
    }

    private fun enrichBareAgent(ref: ModelRef, agentsById: Map<String, CachedAgentSummary>): ModelRef? {
        if (!ref.isBareAgent) return ref
        val summary = agentsById[ref.model]
        val label = summary?.name?.takeIf { it.isNotBlank() }
            ?: ref.label?.takeIf { it.isNotBlank() && it != ref.model }
            ?: return null
        return ref.copy(label = label, avatarUrl = summary?.avatarUrl ?: ref.avatarUrl)
    }
}
