package com.garfiec.librechat.feature.chat.components.artifact

import kotlin.test.Test
import kotlin.test.assertEquals

class ArtifactFileNameTest {

    @Test
    fun `an artifact is shared as a file named for it`() {
        listOf(
            Triple("text/html", null, "Q1_Q2 plan.html"),
            Triple("application/vnd.react", null, "Q1_Q2 plan.jsx"),
            Triple("text/x-code", "python", "Q1_Q2 plan.py"),
            Triple("text/plain", null, "Q1_Q2 plan.txt"),
        ).forEach { (type, language, expected) ->
            assertEquals(expected, artifactFileName(Artifact("a", type, "Q1/Q2 plan", language, content = "")))
        }
        assertEquals("text/html", artifactFileMime("Q1 plan.v2.html"))
    }
}
