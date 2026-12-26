package com.garfiec.librechat.feature.chat.components

import com.garfiec.librechat.core.model.RunStepStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Upstream `readA2AStep` / `isUnreported` (`packages/chat/src/core/parts/steps.ts`). */
class A2aStepTest {

    private fun step(args: String?, output: String? = "ok") = a2aStep("a2a_step", args, output, RunStepStatus.COMPLETED)!!

    @Test
    fun a_step_reads_the_remote_agents_words_from_its_args() {
        val args = """{"tool":"search_flights","host":"agent.example","input":"{\"to\":\"LIS\"}","cut":["input"]}"""
        val step = step(args)
        assertEquals("search_flights", step.tool)
        assertEquals("agent.example", step.host)
        assertEquals("""{"to":"LIS"}""", step.input)
        assertTrue(step.shortened)
        assertFalse(step.unreported)
    }

    @Test
    fun a_preview_cut_inside_the_args_still_reads() {
        val step = step("""{"tool":"search_flights","input":"{\"to\":\"LI""")
        assertEquals("search_flights", step.tool)
        assertEquals("""{"to":"LI""", step.input)
        assertFalse(step.shortened)
    }

    @Test
    fun only_a_completed_step_with_no_output_is_unreported() {
        assertTrue(step("{}", output = null).unreported)
        assertFalse(step("{}", output = "").unreported)
        assertFalse(a2aStep("a2a_step", "{}", null, RunStepStatus.FAILED)!!.unreported)
        assertFalse(a2aStep("a2a_step", "{}", null, null)!!.unreported)
    }

    @Test
    fun another_tool_is_no_remote_step() {
        assertNull(a2aStep("a2a_files", "{}", null, RunStepStatus.COMPLETED))
        assertNull(a2aStep("a2a_step_mcp_srv", "{}", null, RunStepStatus.COMPLETED))
    }
}
