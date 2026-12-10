package com.garfiec.librechat.core.model.config

import kotlin.test.Test
import kotlin.test.assertEquals

class LocalizedStringTest {

    private val labels = LocalizedString.ByLocale(
        mapOf("en" to "Fast", "de" to "Schnell", "pt-BR" to "Rápido", "zh-Hant" to "快速", "es" to ""),
    )

    @Test
    fun plainTextIsReturnedWhateverTheLocale() {
        assertEquals("Fast", LocalizedString.Plain("Fast").resolve(listOf("de")))
    }

    @Test
    fun anExactLocaleWinsBeforeAnyBaseLanguage() {
        assertEquals("Rápido", labels.resolve(listOf("pt-BR")))
        assertEquals("Schnell", labels.resolve(listOf("fr", "de")))
    }

    @Test
    fun theBaseLanguageComesAfterEveryExactCandidate() {
        assertEquals("Schnell", labels.resolve(listOf("de-AT")))
        assertEquals("Rápido", labels.resolve(listOf("de-AT", "pt-BR")))
    }

    @Test
    fun keysMatchCaseInsensitively() {
        assertEquals("Rápido", labels.resolve(listOf("pt-br")))
    }

    @Test
    fun anEmptyEntryFallsThroughToEnglishThenTheFirstEntry() {
        assertEquals("Fast", labels.resolve(listOf("es")))
        assertEquals("Uno", LocalizedString.ByLocale(mapOf("it" to "Uno", "fr" to "Un")).resolve(listOf("ja")))
        assertEquals("fallback", LocalizedString.ByLocale(mapOf("it" to "")).resolve(emptyList(), "fallback"))
    }

    @Test
    fun candidatesPutTheAppLanguageFirstAndAddChineseScripts() {
        assertEquals(listOf("de", "fr-FR"), localeCandidates("de", listOf("fr-FR")))
        assertEquals(listOf("fr-FR"), localeCandidates("system", listOf("fr-FR")))
        assertEquals(listOf("zh_TW", "zh-TW", "zh-Hant"), localeCandidates(null, listOf("zh_TW")))
        assertEquals("快速", labels.resolve(localeCandidates("zh-TW", emptyList())))
    }
}
