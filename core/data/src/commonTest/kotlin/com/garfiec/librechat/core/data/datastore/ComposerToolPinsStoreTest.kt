package com.garfiec.librechat.core.data.datastore

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.garfiec.librechat.core.common.identity.deriveServerId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ComposerToolPinsStoreTest {
    private val legacy = stringPreferencesKey("composer_tool_pins")
    private val roster = stringPreferencesKey("account_roster")
    private val serverUrl = stringPreferencesKey("server_url")

    private fun pinsOf(serverId: String) = stringPreferencesKey("srv:$serverId:composer_tool_pins")

    @Test
    fun pinsRoundTripAndSkipWhatTheyCannotRead() {
        val pins = mapOf("web_search" to true, "memory" to false)
        assertEquals(pins, decodeComposerToolPins(encodeComposerToolPins(pins)))
        assertEquals(mapOf("memory" to false), decodeComposerToolPins("memory=0,=1,artifacts=yes,stray"))
        assertEquals(emptyMap(), decodeComposerToolPins(null))
    }

    @Test
    fun theDeviceWidePinsAreCopiedToEveryKnownServerAndDropped() {
        val inUse = "https://chat.example.com"
        val inUseId = deriveServerId(inUse).value
        val prefs = mutablePreferencesOf(
            legacy to "memory=1,web_search=0",
            serverUrl to inUse,
            roster to """[{"accountId":"aaa111:u1","serverUrl":"https://a.example","displayLabel":"A",""" +
                """"lastActiveAt":0},{"accountId":"bbb222:u2","serverUrl":"https://b.example",""" +
                """"displayLabel":"B","lastActiveAt":0}]""",
            pinsOf("bbb222") to "skills=1",
        )
        prefs.copyComposerToolPinsToEachServer()
        assertNull(prefs[legacy])
        assertEquals("memory=1,web_search=0", prefs[pinsOf("aaa111")])
        assertEquals("memory=1,web_search=0", prefs[pinsOf(inUseId)])
        // A server that already keeps its own pins keeps them.
        assertEquals("skills=1", prefs[pinsOf("bbb222")])
    }

    @Test
    fun anUnreadableRosterStillCopiesToTheServerInUse() {
        val inUse = "https://chat.example.com"
        val prefs = mutablePreferencesOf(legacy to "memory=1", serverUrl to inUse, roster to "not json")
        prefs.copyComposerToolPinsToEachServer()
        assertEquals("memory=1", prefs[pinsOf(deriveServerId(inUse).value)])
    }

    @Test
    fun withNoDeviceWidePinsNothingIsWritten() {
        val prefs = mutablePreferencesOf(serverUrl to "https://chat.example.com")
        prefs.copyComposerToolPinsToEachServer()
        assertEquals(1, prefs.asMap().size)
    }
}
