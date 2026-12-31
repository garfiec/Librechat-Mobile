package com.garfiec.librechat.feature.chat.components.artifact

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ArtifactViewerHandoffTest {
    private val handoff = ArtifactViewerHandoff()
    private fun version(number: Int) =
        Artifact("pier", "text/html", "Pier", null, "v$number", version = number, place = ArtifactPlace("c1", "m$number", 0, listOf("a")))
    private val versions = (1..3).map(::version)

    @Test
    fun theFullScreenViewerComesBackOnTheVersionThatWasEdited() {
        handoff.put(versions[2], versions)
        handoff.turnTo(ArtifactViewerHandoff.Entry(versions[0], versions))
        handoff.edited(versions[0].place!!, "new")

        val entry = handoff.peek("pier", version = 3)!!
        assertEquals(versions[0].copy(content = "new"), entry.artifact)
        assertEquals(listOf("new", "v2", "v3"), entry.versions.map { it.content })
        assertNull(handoff.peek("pier", version = 1))
    }

    @Test
    fun theViewerInTheChatReopensOnceWithTheEdit() {
        handoff.reopenAfterEdit("c1", ArtifactViewerHandoff.Entry(versions[1], versions))
        handoff.edited(versions[1].place!!, "new")

        val entry = handoff.takeReopened("c1")!!
        assertEquals("new", entry.artifact.content)
        assertEquals(1, entry.versions.indexOf(entry.artifact))
        assertNull(handoff.takeReopened("c1"))
    }

    @Test
    fun aFailedSaveIsToldInItsOwnChat() {
        val unsaved = ArtifactViewerHandoff.Unsaved(versions[0].place!!, isKept = true)
        handoff.unsaved = unsaved
        assertNull(handoff.unsavedIn("c2"))
        assertEquals(unsaved, handoff.unsavedIn("c1"))
    }
}
