package com.garfiec.librechat.feature.chat.viewmodel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PromptInsertionHandoffTest {

    @Test
    fun takeReturnsStagedTextAndClearsIt() {
        val handoff = PromptInsertionHandoff()
        handoff.put("Summarize this", promptGroupId = "g-1")

        assertEquals(PromptInsertionHandoff.Insertion("Summarize this", promptGroupId = "g-1"), handoff.take())
        // Single-slot: a second take must not re-insert the same prompt on the next resume.
        assertNull(handoff.take())
    }

    @Test
    fun takeOnAnEmptySlotIsNull() {
        assertNull(PromptInsertionHandoff().take())
    }

    @Test
    fun stagingTwiceKeepsOnlyTheLatest() {
        val handoff = PromptInsertionHandoff()
        handoff.put("first", promptGroupId = "g-1")
        handoff.put("second")

        assertEquals(PromptInsertionHandoff.Insertion("second"), handoff.take())
        assertNull(handoff.take())
    }
}
