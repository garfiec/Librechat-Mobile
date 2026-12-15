package com.garfiec.librechat.core.data.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.identity.AccountId
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Side chat conversations created on the server and not yet deleted, per account, so a launch after
 * the app died deletes what a side chat left behind. Account-scoped (`acct:<id>:…`): a copy belongs
 * to the server and user that made it, and the logout purge sweeps the list with the account.
 */
class SideChatCleanupStore(
    private val dataStore: DataStore<Preferences>,
) {

    suspend fun pending(accountId: AccountId): Set<String> = bestEffortCache({
        Logger.w(it) { "Failed to read the side chat cleanup list" }
        emptySet()
    }) {
        decode(dataStore.data.first()[accountScopedKey(accountId.value, BASE)])
    }

    /** Records [conversationId] before anything else is done with it, so a crash can't orphan it. */
    suspend fun add(accountId: AccountId, conversationId: String) = edit(accountId) { it + conversationId }

    suspend fun remove(accountId: AccountId, conversationId: String) = edit(accountId) { it - conversationId }

    private suspend fun edit(accountId: AccountId, change: (Set<String>) -> Set<String>) {
        val key = accountScopedKey(accountId.value, BASE)
        withContext(NonCancellable) {
            bestEffortCache({ Logger.w(it) { "Failed to update the side chat cleanup list" } }) {
                dataStore.edit { prefs ->
                    val next = change(decode(prefs[key]))
                    if (next.isEmpty()) prefs.remove(key) else prefs[key] = json.encodeToString(next)
                }
            }
        }
    }

    private fun decode(raw: String?): Set<String> =
        raw?.let { runCatching { json.decodeFromString<Set<String>>(it) }.getOrNull() } ?: emptySet()

    private companion object {
        const val BASE = "side_chat_cleanup"
        val json = Json { ignoreUnknownKeys = true }
    }
}
