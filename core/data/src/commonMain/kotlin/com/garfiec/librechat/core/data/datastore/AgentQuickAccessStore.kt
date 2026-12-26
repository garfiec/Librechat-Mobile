package com.garfiec.librechat.core.data.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.AgentShortcutRecord
import com.garfiec.librechat.core.model.CachedAgentSummary
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Account-scoped persistence for fast agent access across in-app surfaces (drawer, new-chat
 * landing rail, default startup agent) and OS entry points (dynamic shortcuts, Direct Share,
 * pinned home-screen shortcuts, widgets).
 *
 * Stored under `acct:<accountId>:…` keys on the shared preferences DataStore so account removal
 * and sign-out sweep them automatically via `AccountScopedPrefsPurger`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AgentQuickAccessStore(
    private val dataStore: DataStore<Preferences>,
    private val activeAccountProvider: ActiveAccountProvider,
) {
    /** User-chosen default startup agent for new chats on the active account, or null if unset. */
    val defaultAgentId: Flow<String?> = activeAccountFlow(default = null) { accountId, prefs ->
        prefs[accountScopedKey(accountId, KEY_DEFAULT_AGENT)]?.takeIf { it.isNotBlank() }
    }

    /** Persisted lightweight metadata for known agents on the active account (cold-start safe). */
    val cachedAgents: Flow<List<CachedAgentSummary>> = activeAccountFlow(default = emptyList()) { accountId, prefs ->
        decodeList(prefs[accountScopedKey(accountId, KEY_CACHED_AGENTS)])
    }

    /** Most-recently-used agent IDs on the active account (newest first, capped at [MAX_RECENT]). */
    val recentAgentIds: Flow<List<String>> = activeAccountFlow(default = emptyList()) { accountId, prefs ->
        decodeList(prefs[accountScopedKey(accountId, KEY_RECENT_AGENTS)])
    }

    /** Pinned home-screen agent shortcuts created on this device for the active account. */
    val pinnedShortcuts: Flow<List<AgentShortcutRecord>> =
        activeAccountFlow(default = emptyList()) { accountId, prefs ->
            decodeList(prefs[accountScopedKey(accountId, KEY_PINNED_SHORTCUTS)])
        }

    suspend fun setDefaultAgentId(agentId: String?) {
        val accountId = activeAccountProvider.currentAccountId()?.value ?: return
        val key = accountScopedKey(accountId, KEY_DEFAULT_AGENT)
        withContext(NonCancellable) {
            bestEffortCache({ Logger.w(it) { "Failed to persist default agent" } }) {
                dataStore.edit { prefs ->
                    val cleaned = agentId?.trim()?.takeIf { it.isNotEmpty() }
                    if (cleaned != null) prefs[key] = cleaned else prefs.remove(key)
                }
            }
        }
    }

    /** Merges newly fetched [agents] into [expectedAccountId]'s (or active account's) lightweight metadata cache. */
    suspend fun rememberAgents(agents: List<Agent>, expectedAccountId: String? = null) {
        val summaries = agents.mapNotNull { it.toSummaryOrNull() }
        if (summaries.isEmpty()) return
        val accountId = activeAccountProvider.currentAccountId()?.value ?: return
        if (expectedAccountId != null && expectedAccountId != accountId) return
        val key = accountScopedKey(accountId, KEY_CACHED_AGENTS)
        withContext(NonCancellable) {
            bestEffortCache({ Logger.w(it) { "Failed to cache agent summaries" } }) {
                dataStore.edit { prefs ->
                    val current = decodeList<CachedAgentSummary>(prefs[key])
                    val merged = mergeAgentSummaries(current, summaries)
                    if (merged != current) prefs[key] = json.encodeToString(merged)
                }
            }
        }
    }

    suspend fun rememberAgent(agent: Agent, expectedAccountId: String? = null) =
        rememberAgents(listOf(agent), expectedAccountId)

    /** Removes a deleted agent from cached summaries, recent list, default slot, and pinned shortcuts. */
    suspend fun forgetAgent(agentId: String, expectedAccountId: String? = null) {
        if (agentId.isBlank()) return
        val accountId = activeAccountProvider.currentAccountId()?.value ?: return
        if (expectedAccountId != null && expectedAccountId != accountId) return
        withContext(NonCancellable) {
            bestEffortCache({ Logger.w(it) { "Failed to forget deleted agent" } }) {
                dataStore.edit { prefs ->
                    val cacheKey = accountScopedKey(accountId, KEY_CACHED_AGENTS)
                    val cached = decodeList<CachedAgentSummary>(prefs[cacheKey])
                    val nextCached = cached.filterNot { it.id == agentId }
                    if (nextCached != cached) prefs[cacheKey] = json.encodeToString(nextCached)

                    val recentKey = accountScopedKey(accountId, KEY_RECENT_AGENTS)
                    val recent = decodeList<String>(prefs[recentKey])
                    val nextRecent = recent.filterNot { it == agentId }
                    if (nextRecent != recent) prefs[recentKey] = json.encodeToString(nextRecent)

                    val defaultKey = accountScopedKey(accountId, KEY_DEFAULT_AGENT)
                    if (prefs[defaultKey] == agentId) prefs.remove(defaultKey)

                    val pinnedKey = accountScopedKey(accountId, KEY_PINNED_SHORTCUTS)
                    val pinned = decodeList<AgentShortcutRecord>(prefs[pinnedKey])
                    val nextPinned = pinned.filterNot { it.agentId == agentId }
                    if (nextPinned != pinned) prefs[pinnedKey] = json.encodeToString(nextPinned)
                }
            }
        }
    }

    private val _agentUsedEvents = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 16)

    /** Emits `(accountId, agentId)` whenever the user sends a message to an agent. */
    val agentUsedEvents: SharedFlow<Pair<String, String>> = _agentUsedEvents.asSharedFlow()

    /** Records an agent interaction for MRU ordering in drawer and landing quick-access surfaces. */
    suspend fun recordAgentUsed(agentId: String) {
        if (agentId.isBlank()) return
        val accountId = activeAccountProvider.currentAccountId()?.value ?: return
        val key = accountScopedKey(accountId, KEY_RECENT_AGENTS)
        _agentUsedEvents.tryEmit(accountId to agentId)
        withContext(NonCancellable) {
            bestEffortCache({ Logger.w(it) { "Failed to record agent usage" } }) {
                dataStore.edit { prefs ->
                    val current = decodeList<String>(prefs[key])
                    val updated = (listOf(agentId) + current.filterNot { it == agentId }).take(MAX_RECENT)
                    if (updated != current) prefs[key] = json.encodeToString(updated)
                }
            }
        }
    }

    suspend fun savePinnedShortcut(record: AgentShortcutRecord) {
        val accountId = record.accountId.takeIf { it.isNotBlank() }
            ?: activeAccountProvider.currentAccountId()?.value
            ?: return
        val key = accountScopedKey(accountId, KEY_PINNED_SHORTCUTS)
        withContext(NonCancellable) {
            bestEffortCache({ Logger.w(it) { "Failed to save pinned agent shortcut" } }) {
                dataStore.edit { prefs ->
                    val current = decodeList<AgentShortcutRecord>(prefs[key])
                    val next = listOf(record) + current.filterNot { it.shortcutId == record.shortcutId }
                    prefs[key] = json.encodeToString(next)
                }
            }
        }
    }

    suspend fun removePinnedShortcut(shortcutId: String) {
        val accountId = activeAccountProvider.currentAccountId()?.value ?: return
        val key = accountScopedKey(accountId, KEY_PINNED_SHORTCUTS)
        withContext(NonCancellable) {
            bestEffortCache({ Logger.w(it) { "Failed to remove pinned agent shortcut" } }) {
                dataStore.edit { prefs ->
                    val current = decodeList<AgentShortcutRecord>(prefs[key])
                    val next = current.filterNot { it.shortcutId == shortcutId }
                    if (next != current) prefs[key] = json.encodeToString(next)
                }
            }
        }
    }

    private fun <T> activeAccountFlow(default: T, read: (accountId: String, Preferences) -> T): Flow<T> =
        activeAccountProvider.state.flatMapLatest { state ->
            when (state) {
                AccountState.Warming -> emptyFlow()
                is AccountState.Resolved ->
                    state.id?.let { id ->
                        dataStore.data.map { prefs -> read(id.value, prefs) }.distinctUntilChanged()
                    } ?: flowOf(default)
            }
        }

    private inline fun <reified T> decodeList(raw: String?): List<T> =
        raw?.let { runCatching { json.decodeFromString<List<T>>(it) }.getOrNull() } ?: emptyList()

    internal companion object {
        const val KEY_DEFAULT_AGENT = "default_startup_agent_id"
        const val KEY_CACHED_AGENTS = "cached_agent_summaries"
        const val KEY_RECENT_AGENTS = "recent_agent_ids"
        const val KEY_PINNED_SHORTCUTS = "pinned_agent_shortcuts"
        const val MAX_CACHED_AGENTS = 60
        const val MAX_RECENT = 30
        val json = Json { ignoreUnknownKeys = true }

        fun mergeAgentSummaries(
            current: List<CachedAgentSummary>,
            incoming: List<CachedAgentSummary>,
        ): List<CachedAgentSummary> {
            val freshById = incoming.associateBy { it.id }
            val preserved = current.filter { it.id !in freshById }
            return (incoming.distinctBy { it.id } + preserved).take(MAX_CACHED_AGENTS)
        }
    }
}

private fun Agent.toSummaryOrNull(): CachedAgentSummary? {
    val resolvedName = name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return CachedAgentSummary(
        id = id,
        name = resolvedName,
        avatarUrl = avatarUrl,
        model = model,
    )
}
