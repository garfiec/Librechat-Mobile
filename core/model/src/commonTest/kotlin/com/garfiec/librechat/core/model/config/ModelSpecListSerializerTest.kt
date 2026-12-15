package com.garfiec.librechat.core.model.config

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class ModelSpecListSerializerTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

    @Test
    fun a_malformed_spec_is_skipped_and_the_rest_decode() {
        val specs = json.decodeFromString(
            ModelSpecs.serializer(),
            """
            {"enforce":true,"list":[
              {"name":"good","label":"Good","preset":{"endpoint":"openAI","model":"gpt-5"}},
              {"name":"bad","label":["not","a","label"],"preset":{"endpoint":"openAI"}},
              {"label":"no name"},
              {"name":"other","label":{"en":"Other","de":"Andere"},"preset":{"endpoint":"anthropic"}}
            ]}
            """.trimIndent(),
        )

        assertEquals(listOf("good", "other"), specs.list.map { it.name })
        assertEquals(true, specs.enforce)
    }

    @Test
    fun a_list_that_is_not_an_array_reads_as_empty() {
        val specs = json.decodeFromString(ModelSpecs.serializer(), """{"list":{"name":"x"}}""")

        assertEquals(emptyList(), specs.list)
    }

    @Test
    fun specs_survive_a_round_trip() {
        val original = json.decodeFromString(
            ModelSpecs.serializer(),
            """{"list":[{"name":"good","label":"Good","preset":{"endpoint":"openAI"}}]}""",
        )

        assertEquals(original, json.decodeFromString(ModelSpecs.serializer(), json.encodeToString(ModelSpecs.serializer(), original)))
    }
}
