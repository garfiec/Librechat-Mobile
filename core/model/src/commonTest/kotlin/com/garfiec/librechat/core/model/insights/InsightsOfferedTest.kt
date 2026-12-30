package com.garfiec.librechat.core.model.insights

import com.garfiec.librechat.core.model.config.StartupConfig
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InsightsOfferedTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun config(body: String) = json.decodeFromString<StartupConfig>(body)

    @Test
    fun everyoneIsOfferedInsightsOnceTheServerTurnsThemOn() {
        assertTrue(insightsOffered(config("""{"insightsEnabled":true}"""), isAdmin = false))
        assertFalse(insightsOffered(config("""{"insightsEnabled":false}"""), isAdmin = false))
        assertFalse(insightsOffered(config("{}"), isAdmin = false))
        assertFalse(insightsOffered(null, isAdmin = true))
    }

    @Test
    fun adminsAreOfferedInsightsUnlessTheInterfaceTurnsThemOff() {
        assertTrue(insightsOffered(config("{}"), isAdmin = true))
        assertTrue(insightsOffered(config("""{"interface":{"insights":{"limit":5}}}"""), isAdmin = true))
        assertFalse(insightsOffered(config("""{"interface":{"insights":false}}"""), isAdmin = true))
        assertFalse(insightsOffered(config("""{"interface":{"insights":{"enabled":false}}}"""), isAdmin = true))
    }
}
