package com.garfiec.librechat.core.model.content

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class ToolDispatchTest {

    @Test
    fun dispatchedWinsOverTheDispatcherArgs() {
        val call = AgentToolCall(
            name = TOOL_DISPATCHER_NAME,
            args = JsonPrimitive("""{"name":"other","arguments":{}}"""),
            dispatched = DispatchedToolCall(name = "web_search", args = buildJsonObject { put("query", "kotlin") }),
        )
        val shown = call.displayed()
        assertEquals("web_search", shown.name)
        assertEquals(buildJsonObject { put("query", "kotlin") }, shown.args)
    }

    @Test
    fun dispatcherArgsNameTheToolBeforeItCompletes() {
        val call = AgentToolCall(
            name = TOOL_DISPATCHER_NAME,
            args = Json.parseToJsonElement("""{"name":"read_file","arguments":{"path":"a.txt"}}"""),
        )
        val shown = call.displayed()
        assertEquals("read_file", shown.name)
        assertEquals(JsonPrimitive("""{"path":"a.txt"}"""), shown.args)
    }

    @Test
    fun anUnparsedOrOrdinaryCallIsShownAsItIs() {
        val streaming = AgentToolCall(name = TOOL_DISPATCHER_NAME, args = JsonPrimitive("""{"name":"rea"""))
        assertSame(streaming, streaming.displayed())
        val plain = AgentToolCall(name = "web_search", args = JsonPrimitive("{}"))
        assertSame(plain, plain.displayed())
        assertEquals("skill" to """{"id":1}""", displayedToolCall(TOOL_DISPATCHER_NAME, """{"name":"skill","arguments":"{\"id\":1}"}"""))
        assertEquals(TOOL_DISPATCHER_NAME to "{", displayedToolCall(TOOL_DISPATCHER_NAME, "{"))
    }
}
