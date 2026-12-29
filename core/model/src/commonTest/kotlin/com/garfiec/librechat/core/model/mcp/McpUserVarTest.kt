package com.garfiec.librechat.core.model.mcp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class McpUserVarTest {

    private val token = McpUserVar("TOKEN", "Token", "")
    private val user = McpUserVar("USER", "User", "", sensitive = false)
    private val org = McpUserVar("ORG", "Org", "", sensitive = false, optional = true)
    private val vars = listOf(token, user, org)

    private fun saved(vararg values: Pair<String, String>) = McpUserVarFlags(
        flags = vars.associate { it.key to (it == token || it.key in values.toMap()) },
        canClearOne = true,
        values = values.toMap(),
        signedIn = false,
    )

    @Test
    fun an_untouched_form_sends_nothing_and_owes_only_required_values() {
        assertEquals(McpUserVarChanges(emptyMap(), setOf("USER")), saved().changes(vars, emptyMap(), emptySet()))
        assertEquals(
            McpUserVarChanges(emptyMap(), emptySet()),
            saved("USER" to "ada", "ORG" to "acme").changes(vars, emptyMap(), emptySet()),
        )
    }

    @Test
    fun only_text_that_differs_from_the_shown_value_is_sent() {
        val changes = saved("USER" to "ada", "ORG" to "acme")
            .changes(vars, mapOf("TOKEN" to "new", "USER" to "ada", "ORG" to "initech"), emptySet())

        assertEquals(mapOf<String, String?>("TOKEN" to "new", "ORG" to "initech"), changes.send)
    }

    @Test
    fun emptying_a_shown_value_clears_an_optional_one_and_is_owed_for_a_required_one() {
        val changes = saved("USER" to "ada", "ORG" to "acme").changes(vars, mapOf("USER" to "", "ORG" to " "), emptySet())

        assertEquals(McpUserVarChanges(mapOf("ORG" to null), setOf("USER")), changes)
    }

    @Test
    fun a_blank_secret_keeps_what_is_saved_unless_it_is_marked_to_clear() {
        val old = McpUserVarFlags(mapOf("TOKEN" to true), canClearOne = true)

        assertEquals(McpUserVarChanges(emptyMap(), emptySet()), old.changes(listOf(token), mapOf("TOKEN" to " "), emptySet()))
        assertEquals(mapOf<String, String?>("TOKEN" to null), old.changes(listOf(token), emptyMap(), setOf("TOKEN")).send)
    }

    @Test
    fun a_required_value_is_cleared_alone_only_where_the_server_predates_optional() {
        assertFalse(saved().canClear(token))
        assertTrue(saved("ORG" to "acme").canClear(org))
        assertFalse(saved().canClear(org))
        assertTrue(McpUserVarFlags(mapOf("TOKEN" to true), canClearOne = true).canClear(token))
        assertFalse(McpUserVarFlags(mapOf("TOKEN" to true)).canClear(token))
    }
}
