package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.network.di.librechatJson
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

class ConfigApiTest {

    private fun names(body: String) = modelNamesByEndpoint(librechatJson.decodeFromString(JsonObject.serializer(), body))

    @Test
    fun plainStringModelLists_decodeAsBefore() {
        assertEquals(
            mapOf("openAI" to listOf("gpt-4o", "gpt-4o-mini"), "google" to emptyList()),
            names("""{"openAI":["gpt-4o","gpt-4o-mini"],"google":[]}"""),
        )
    }

    @Test
    fun modelItems_readAsTheirName() {
        assertEquals(
            mapOf("groq" to listOf("llama", "mixtral")),
            names("""{"groq":["llama",{"name":"mixtral","vision":false}]}"""),
        )
    }

    @Test
    fun unreadableEntries_areSkippedNotFatal() {
        assertEquals(
            mapOf("openAI" to listOf("gpt-4o"), "odd" to emptyList()),
            names("""{"openAI":[7,"gpt-4o",{"vision":true},null],"odd":"none"}"""),
        )
    }
}
