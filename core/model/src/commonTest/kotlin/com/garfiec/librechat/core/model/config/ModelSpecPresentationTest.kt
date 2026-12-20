package com.garfiec.librechat.core.model.config

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The display keys `GET /api/config` serves on a spec. */
class ModelSpecPresentationTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun spec(fields: String): ModelSpec =
        json.decodeFromString(ModelSpec.serializer(), """{"name":"s"$fields}""")

    @Test
    fun theDisplayKeysDecode() {
        val spec = spec(
            ""","group":"Research","groupIcon":"https://x/g.png","showIconInMenu":false,""" +
                """"showIconInHeader":false,"showOnLanding":true""",
        )
        assertEquals("Research", spec.group)
        assertEquals("https://x/g.png", spec.groupIcon)
        assertEquals(false, spec.showIconInMenu)
        assertEquals(false, spec.showIconInHeader)
        assertEquals(true, spec.showOnLanding)
    }

    @Test
    fun absentKeysAreNull() {
        val spec = spec("")
        assertNull(spec.group)
        assertNull(spec.groupIcon)
        assertNull(spec.showIconInMenu)
        assertNull(spec.showIconInHeader)
        assertNull(spec.showOnLanding)
    }

    @Test
    fun aPlainLabelAndDescriptionDecodeAsText() {
        val spec = spec(""","label":"Fast","description":"Quick answers"""")
        assertEquals("Fast", spec.label)
        assertEquals("Quick answers", spec.description)
        assertEquals("Fast", spec.localized(listOf("de")).label)
    }

    @Test
    fun aLanguageKeyedLabelDecodesAndResolvesForTheReader() {
        val spec = spec(""","label":{"en":"Fast","de":"Schnell"},"description":{"fr":"Rapide"}""")
        assertEquals("Fast", spec.label)
        assertEquals("Rapide", spec.description)
        val german = spec.localized(listOf("de-DE"))
        assertEquals("Schnell", german.label)
        assertEquals("Schnell", german.displayLabel)
        assertEquals("Rapide", german.description)
    }

    @Test
    fun aLanguageKeyedLabelReEncodesAsAMap() {
        val spec = spec(""","label":{"en":"Fast","de":"Schnell"}""")
        val again = json.decodeFromString(ModelSpec.serializer(), json.encodeToString(ModelSpec.serializer(), spec))
        assertEquals("Schnell", again.localized(listOf("de")).label)
    }

    @Test
    fun aConfigWithALanguageKeyedLabelStillDecodes() {
        val config = json.decodeFromString(
            StartupConfig.serializer(),
            """{"modelSpecs":{"list":[{"name":"s","label":{"ja":"速い"},"preset":{"endpoint":"openAI"}}]}}""",
        )
        assertEquals("速い", config.withLocalizedSpecs(listOf("en")).modelSpecs?.list?.single()?.displayLabel)
    }
}
