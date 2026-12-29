package com.garfiec.librechat.feature.chat.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ActivityRowTest {

    @Test
    fun a_thought_is_labelled_by_its_heading_without_the_markdown() {
        assertEquals("Planning the route", previewLine("**Planning the route**\n\nThe user wants…"))
        assertEquals("Compare the two APIs", previewLine("\n\n## Compare the two APIs\nFirst…"))
        assertEquals("Check run first", previewLine("- Check `run` first"))
        assertEquals("Hello there", previewLine("<think>\nHello there\n</think>"))
    }

    @Test
    fun a_command_keeps_its_characters() {
        assertEquals("ls *.txt && echo `date`", previewLine("ls *.txt && echo `date`", markdown = false))
        assertEquals("# Load the sales data", previewLine("\n# Load the sales data\nimport pandas", markdown = false))
    }

    @Test
    fun a_script_is_labelled_by_what_it_does_not_by_what_it_imports() {
        val script = "import pandas as pd\nfrom os import path\n\ndf = pd.read_csv(\"a.csv\")"
        assertEquals("df = pd.read_csv(\"a.csv\")", codePreviewLine(script))
        assertEquals("import antigravity", codePreviewLine("import antigravity"))
        assertEquals("from_date = 1", codePreviewLine("from_date = 1"))
        assertNull(codePreviewLine(null))
    }

    @Test
    fun a_first_line_that_says_nothing_is_skipped() {
        assertEquals("Next", previewLine("---\n***\nNext"))
        assertNull(previewLine("  \n---"))
        assertNull(previewLine(null))
    }

    @Test
    fun a_failed_run_names_the_line_that_explains_it() {
        val traceback = "Traceback (most recent call last):\n  File \"a.py\", line 1\nKeyError: 'total'\n"
        assertEquals("KeyError: 'total'", result(error = traceback).errorLine())
        assertEquals("KeyError: 'total'", result(output = "start\n$traceback").errorLine())
        assertNull(result(output = "all good").errorLine())
    }

    private fun result(output: String? = null, error: String? = null) =
        CodeExecutionResult(language = "python", code = "x", output = output, error = error, exitCode = null)
}
