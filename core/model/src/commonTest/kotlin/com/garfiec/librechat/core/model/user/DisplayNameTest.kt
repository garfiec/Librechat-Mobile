package com.garfiec.librechat.core.model.user

import com.garfiec.librechat.core.model.config.StartupConfig
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DisplayNameTest {

    @Test
    fun accepts_names_of_any_script_trimmed() {
        assertEquals("Maya O'Neil-Smith Jr.", validDisplayNameOrNull("  Maya O'Neil-Smith Jr.  "))
        assertEquals("José Müller", validDisplayNameOrNull("José Müller"))
        assertEquals("李小龍", validDisplayNameOrNull("李小龍"))
        assertEquals("Agent 47", validDisplayNameOrNull("Agent 47"))
        assertEquals("D’Angelo", validDisplayNameOrNull("D’Angelo"))
    }

    @Test
    fun refuses_blank_overlong_and_symbol_names() {
        assertNull(validDisplayNameOrNull("   "))
        assertNull(validDisplayNameOrNull("a".repeat(MAX_DISPLAY_NAME_LENGTH + 1)))
        assertEquals("a".repeat(MAX_DISPLAY_NAME_LENGTH), validDisplayNameOrNull("a".repeat(MAX_DISPLAY_NAME_LENGTH)))
        assertNull(validDisplayNameOrNull("<script>"))
        assertNull(validDisplayNameOrNull("maya@example"))
        assertNull(validDisplayNameOrNull("line\nbreak"))
    }

    @Test
    fun refuses_emoji_and_symbols_past_the_basic_plane_but_takes_letters_there() {
        assertNull(validDisplayNameOrNull("Ana\uD83D\uDE00"))
        assertNull(validDisplayNameOrNull("Ana \uD83C\uDDFA\uD83C\uDDF8"))
        assertNull(validDisplayNameOrNull("Ana\uD83D"))
        assertEquals("\uD840\uDC0B", validDisplayNameOrNull("\uD840\uDC0B"))
        assertEquals("\uD835\uDC00", validDisplayNameOrNull("\uD835\uDC00"))
    }

    @Test
    fun name_change_flag_is_off_unless_the_server_sends_it() {
        val json = Json { ignoreUnknownKeys = true }
        assertFalse(json.decodeFromString<StartupConfig>("{}").allowNameChange)
        assertTrue(json.decodeFromString<StartupConfig>("""{"allowNameChange":true}""").allowNameChange)
    }
}
