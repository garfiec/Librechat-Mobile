package com.garfiec.librechat.core.model.exhibits

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Outputs as the server's artifact tools write them (upstream `packages/chat/src/core/parts/exhibit.ts`). */
class ArtifactToolResultsTest {

    @Test
    fun readsAPublishedVersionWithItsEscapedTitleAndProblems() {
        val output = """{"artifact_id":"a-1","version":4,"live_version":4,"kind":"react","title":"Say \"hi\"","problems":2}"""

        val outcome = ArtifactToolResults.outcome(ArtifactTools.UPDATE, output)

        assertEquals(
            ArtifactCallOutcome.Done(ArtifactToolResult("a-1", 4, "react", "Say \"hi\"", problems = 2)),
            outcome,
        )
    }

    @Test
    fun aSharedChatsCopyIsDoneAndShared() {
        val output = """{"shared":true,"artifact_id":"a1","version":1,"kind":"html","title":"T"}"""

        val outcome = ArtifactToolResults.outcome(ArtifactTools.READ, output) as ArtifactCallOutcome.Done

        assertTrue(outcome.shared)
        assertEquals("a1", outcome.result.artifactId)
    }

    @Test
    fun aRefusedWriterCarriesItsCodeAndCountsAsFailed() {
        val output = """{"saved":false,"error":{"code":"blocked_content","message":"no"}}"""

        assertEquals(ArtifactCallOutcome.Refused("blocked_content"), ArtifactToolResults.outcome(ArtifactTools.CREATE, output))
        assertTrue(ArtifactToolResults.isRefusal(ArtifactTools.CREATE, output))
    }

    @Test
    fun anErrorWithoutSavedIsUnknownForAWriterAndNothingForAReader() {
        val output = """{"error":{"code":"server_error"}}"""

        assertEquals(ArtifactCallOutcome.Unknown, ArtifactToolResults.outcome(ArtifactTools.CREATE, output))
        assertNull(ArtifactToolResults.outcome(ArtifactTools.READ, output))
        assertFalse(ArtifactToolResults.isRefusal(ArtifactTools.READ, output))
    }

    @Test
    fun aLockedCallThatStoppedIsNotAFailureButOneThatFailedIs() {
        val stopped = """{"shared":false,"outcome":"stopped"}"""
        val failed = """{"shared":false,"outcome":"failed"}"""

        assertEquals(ArtifactCallOutcome.Locked(null, "stopped"), ArtifactToolResults.outcome(ArtifactTools.UPDATE, stopped))
        assertFalse(ArtifactToolResults.isRefusal(ArtifactTools.UPDATE, stopped))
        assertTrue(ArtifactToolResults.isRefusal(ArtifactTools.UPDATE, failed))
    }

    @Test
    fun noOutputIsNoOutcomeYet() {
        assertNull(ArtifactToolResults.outcome(ArtifactTools.CREATE, null))
        assertNull(ArtifactToolResults.outcome(ArtifactTools.CREATE, ""))
    }

    @Test
    fun readsTheToolsOfALivePageWithAndWithoutProblems() {
        val start = """{"artifact_id":"a-1","version":4,"kind":"html","title":"T""""
        val live = ""","live":[["store","get_\"stock\""],["crm","orders"]],"url":"https://c.example/a/a-1?v=4"}"""
        val tools = listOf(ArtifactLiveTool("store", "get_\"stock\""), ArtifactLiveTool("crm", "orders"))

        assertEquals(tools, ArtifactToolResults.parse(start + live)?.live)
        val withProblems = ArtifactToolResults.parse("""$start,"problems":1$live""")
        assertEquals(tools, withProblems?.live)
        assertEquals(1, withProblems?.problems)
        assertEquals(emptyList(), ArtifactToolResults.parse("""$start,"url":"https://c.example"}""")?.live)
    }
}
