package com.garfiec.librechat.feature.chat.components.artifact

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class ScriptDialogLimitTest {

    private val clock = TestTimeSource()
    private val limit = ScriptDialogLimit(clock)

    /** Shows and closes one dialog; returns whether it offered to stop them. */
    private fun dialog(): Boolean = limit.onShow().also {
        clock += 5.seconds
        limit.onClosed()
    }

    @Test
    fun `the offer comes once dialogs follow each other straight away`() {
        assertEquals(listOf(false, false, false, true, true), List(5) { dialog().also { clock += 50.milliseconds } })
    }

    @Test
    fun `dialogs with time to act between them never bring it`() {
        assertEquals(List(6) { false }, List(6) { dialog().also { clock += 2.seconds } })
    }

    @Test
    fun `stopping lasts until another page loads`() {
        repeat(4) { dialog() }
        limit.stopped = true
        assertTrue(limit.stopped)
        limit.onPageLoaded()
        assertFalse(limit.stopped)
        assertFalse(dialog())
    }
}
