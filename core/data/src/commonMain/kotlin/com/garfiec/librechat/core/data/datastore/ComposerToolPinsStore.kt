package com.garfiec.librechat.core.data.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.identity.deriveServerId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * The user's pins on the chat composer's settings line, by tool key, for the server in use: `true`
 * keeps a tool there while it is off, `false` drops one the server pins (`defaultPinnedTools`). A
 * tool with no entry follows the server. Kept per server (`srv:<id>:composer_tool_pins`), as web
 * keeps them per origin. Stored as `key=1,key=0`.
 */
class ComposerToolPinsStore(
    private val dataStore: DataStore<Preferences>,
    private val serverDataStore: ServerDataStore,
) {

    /** The pins of whichever server is in use, following a switch to another server. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(): Flow<Map<String, Boolean>> =
        serverDataStore.currentUrlFlow
            .map(::serverIdOf)
            .distinctUntilChanged()
            .flatMapLatest { serverId ->
                if (serverId == null) {
                    flowOf(emptyMap())
                } else {
                    dataStore.data
                        .map { prefs -> prefs[serverScopedKey(serverId, BASE)] }
                        .distinctUntilChanged()
                        .map(::decodeComposerToolPins)
                }
            }
            .catch { e ->
                Logger.w(e) { "Failed to read composer pins" }
                emit(emptyMap())
            }

    /** Pins or unpins [key] on the server in use. No-ops before a server is set. */
    suspend fun setPinned(key: String, pinned: Boolean) {
        val serverId = serverIdOf(serverDataStore.awaitBaseUrl()) ?: return
        val storeKey = serverScopedKey(serverId, BASE)
        withContext(NonCancellable) {
            bestEffortCache({ Logger.w(it) { "Failed to save a composer pin" } }) {
                dataStore.edit { prefs ->
                    prefs[storeKey] = encodeComposerToolPins(decodeComposerToolPins(prefs[storeKey]) + (key to pinned))
                }
            }
        }
    }

    internal companion object {
        const val BASE = "composer_tool_pins"

        /** The device-wide key the pins lived under before they were kept per server. */
        val LEGACY_KEY = stringPreferencesKey("composer_tool_pins")
    }
}

private fun serverIdOf(url: String): String? =
    url.takeIf { it.isNotBlank() }?.let { runCatching { deriveServerId(it).value }.getOrNull() }

internal fun decodeComposerToolPins(stored: String?): Map<String, Boolean> =
    stored.orEmpty().split(',').mapNotNull { entry ->
        val key = entry.substringBefore('=', missingDelimiterValue = "")
        when (entry.substringAfter('=', missingDelimiterValue = "")) {
            "1" -> key to true
            "0" -> key to false
            else -> null
        }?.takeIf { it.first.isNotEmpty() }
    }.toMap()

internal fun encodeComposerToolPins(pins: Map<String, Boolean>): String =
    pins.entries.joinToString(",") { (key, pinned) -> "$key=${if (pinned) 1 else 0}" }

/**
 * Copies the device-wide pins to every server this device knows (each signed-in account's server and
 * the server in use) and drops the device-wide key. Total: anything unreadable is skipped.
 */
internal fun MutablePreferences.copyComposerToolPinsToEachServer() {
    val legacy = this[ComposerToolPinsStore.LEGACY_KEY] ?: return
    remove(ComposerToolPinsStore.LEGACY_KEY)
    if (decodeComposerToolPins(legacy).isEmpty()) return
    val serverIds = buildSet {
        // An account id is `<serverId>:<userKey>`.
        this@copyComposerToolPinsToEachServer[ROSTER_KEY]?.let { roster ->
            runCatching { rosterJson.decodeFromString(ListSerializer(AccountEntry.serializer()), roster) }
                .getOrDefault(emptyList())
                .forEach { entry -> entry.accountId.substringBefore(':', "").takeIf { it.isNotBlank() }?.let(::add) }
        }
        this@copyComposerToolPinsToEachServer[SERVER_URL_KEY]?.let(::serverIdOf)?.let(::add)
    }
    serverIds.forEach { serverId ->
        val key = serverScopedKey(serverId, ComposerToolPinsStore.BASE)
        if (this[key] == null) this[key] = legacy
    }
}

private val ROSTER_KEY = stringPreferencesKey("account_roster")
private val SERVER_URL_KEY = stringPreferencesKey("server_url")
private val rosterJson = Json { ignoreUnknownKeys = true }
