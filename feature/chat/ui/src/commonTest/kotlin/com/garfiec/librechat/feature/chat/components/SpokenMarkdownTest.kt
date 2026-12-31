package com.garfiec.librechat.feature.chat.components

import kotlin.test.Test
import kotlin.test.assertEquals

class SpokenMarkdownTest {

    @Test
    fun markersAndAddressesAreNotSpoken() {
        assertEquals("Result", spokenMarkdown("## Result"))
        assertEquals("An important point, gone.", spokenMarkdown("An **important** _point_, ~~gone~~."))
        assertEquals("See the docs.", spokenMarkdown("See [the docs](https://x.test/a \"Title\")."))
        assertEquals("And a logo.", spokenMarkdown("And ![a logo](https://x.test/l.png)."))
    }

    @Test
    fun listItemsKeepTheirNumbers() {
        assertEquals("First\nSecond", spokenMarkdown("- First\n- Second"))
        assertEquals("1. First\n2. Second", spokenMarkdown("1. First\n2. Second"))
    }

    @Test
    fun aTableRowIsOneLineWithoutItsBars() {
        val table = """
            Before.

            | Name | Note |
            |:---|---:|
            | **A** | [b](https://x.test) |
            | C | |
        """.trimIndent()
        assertEquals("Before.\nName, Note\nA, b\nC", spokenMarkdown(table))
    }

    @Test
    fun codeAndMathAreSpokenWithoutTheirFences() {
        assertEquals("Run:\nls -la", spokenMarkdown("Run:\n\n```sh\nls -la\n```"))
        assertEquals("E = mc^2", spokenMarkdown("$$\nE = mc^2\n$$"))
    }

    @Test
    fun aMarkerInsideANameIsTextAndStays() {
        for (name in listOf("CYP2C19*2", "HLA-A*02:01", "a__b", "3 < 4 > 2", "~/x", "#7")) {
            assertEquals("Found $name here.", spokenMarkdown("Found $name here."))
            assertEquals("Name, Found\n$name, yes", spokenMarkdown("| Name | Found |\n|---|---|\n| $name | yes |"))
        }
    }
}
