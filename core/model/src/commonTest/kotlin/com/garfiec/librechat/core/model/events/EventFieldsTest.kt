package com.garfiec.librechat.core.model.events

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EventFieldsTest {

    private val serializer = ListSerializer(EventRule.serializer())

    private fun rules(json: String) = Json.decodeFromString(serializer, json)

    private fun sent(condition: EventCondition) = condition.toRule()?.let { Json.encodeToString(EventRule.serializer(), it) }

    @Test
    fun a_condition_goes_back_the_way_it_is_stored() {
        val stored = """[{"field":"bot","op":"is","value":false},{"field":"number","op":"gt","value":12},""" +
            """{"field":"repo","op":"in","value":["acme/app","acme/api"]},{"field":"title","op":"exists"},""" +
            """{"field":"review.state","op":"is","value":"approved"}]"""

        val conditions = rules(stored).map { EventCondition.of(it)!! }

        assertEquals(stored, Json.encodeToString(serializer, conditions.map { it.toRule()!! }))
    }

    @Test
    fun a_rule_the_app_cannot_show_is_left_alone() {
        rules(
            """[{"field":"new.field","op":"is","value":"x"},{"field":"bot","op":"near","value":true},
            {"field":"number","op":"is","value":"12"},{"field":"repo","op":"is","value":"a","fold":true},
            {"field":"repo","op":"is"},{"field":"repo","op":"is","value":{"a":1}}]""",
        ).forEach { assertNull(EventCondition.of(it), it.toString()) }
    }

    @Test
    fun a_value_has_to_suit_its_comparison() {
        val number = EventCondition.on(EventFields.named("number")!!)
        assertNull(number.toRule())
        assertNull(number.copy(value = "twelve").toRule())
        assertEquals("""{"field":"number","op":"is","value":12}""", sent(number.copy(value = " 12 ")))

        val text = EventCondition("labels", EventComparison.CONTAINS, value = " good, first ")
        assertEquals("""{"field":"labels","op":"contains","value":"good, first"}""", sent(text))
        // An entry still in the field counts.
        val list = EventCondition("repo", EventComparison.IN, value = "b", values = listOf("a"))
        assertEquals("""{"field":"repo","op":"in","value":["a","b"]}""", sent(list))
        assertEquals("""{"field":"bot","op":"is","value":true}""", sent(EventCondition.on(EventFields.named("bot")!!)))
    }

    @Test
    fun a_new_comparison_keeps_a_value_of_the_same_kind() {
        val text = EventCondition("repo", EventComparison.IS, value = "acme/app")
        assertEquals("acme/app", text.comparedBy(EventComparison.LIKE).value)
        assertEquals("", text.comparedBy(EventComparison.IN).value)

        val bot = EventCondition.on(EventFields.named("bot")!!)
        assertEquals(bot, bot.comparedBy(EventComparison.EXISTS).comparedBy(EventComparison.IS))
    }

    @Test
    fun instructions_insert_only_what_people_cannot_write() {
        val offered = EventFields.insertable(listOf("github.issues.opened", "github.pull_request.closed")).map { it.name }
        assertTrue(offered.containsAll(listOf("repo", "number", "actor", "base", "outcome")))
        assertFalse(offered.any { it in listOf("title", "labels", "body", "actor.association") })

        val prompt = "{{ title }} {{repo}} {{base}} {{team}} {{nope}}"
        assertEquals(listOf("title"), EventFields.refusedIn(prompt, "github"))
        assertEquals(listOf("base"), EventFields.emptyIn(prompt, "github", listOf("github.issues.opened")))
        // Who acted is a name anyone may choose on Linear, and a login on GitHub.
        assertEquals(listOf("actor"), EventFields.refusedIn("{{actor}}", "linear"))
        assertEquals(emptyList(), EventFields.refusedIn("{{actor}}", "github"))
    }
}
