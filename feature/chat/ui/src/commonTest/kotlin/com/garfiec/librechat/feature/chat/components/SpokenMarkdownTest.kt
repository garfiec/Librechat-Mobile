package com.garfiec.librechat.feature.chat.components

import kotlin.test.Test
import kotlin.test.assertEquals

class SpokenMarkdownTest {

    @Test
    fun markersAndAddressesAreNotSpoken() {
        assertEquals("Result", spokenMarkdown("## Result"))
        assertEquals("An important point, gone.", spokenMarkdown("An **important** _point_, ~~gone~~."))
        assertEquals("See the docs.", spokenMarkdown("See [the docs](https://x.test/a \"Title\")."))
        for (address in listOf("https://x.test/l_(1).png", "data:image/png;base64," + "A".repeat(100_000))) {
            assertEquals("And a logo.", spokenMarkdown("And ![a logo]($address)."))
        }
    }

    @Test
    fun listItemsKeepTheirNumbersAndCheckBoxes() {
        assertEquals("First\nSecond", spokenMarkdown("- First\n- Second"))
        assertEquals("1. First\n2. Second", spokenMarkdown("1. First\n2. > Second"))
        assertEquals("[x] First\n[ ] Second", spokenMarkdown("- [x] First\n- [ ] Second"))
        assertEquals("1. [x] First", spokenMarkdown("1. [x] First"))
        assertEquals("1. x is first", spokenMarkdown("1. \$x\$ is first"))
    }

    @Test
    fun aTableRowIsOneLineWithoutItsBars() {
        assertEquals("Name, Note\nA, b", spokenMarkdown("> | Name | Note |\n> |---|---|\n> | **A** | b |"))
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
        for (code in listOf("```sh\nls -la\n```", "```c++\nls -la\n```", "~~~\nls -la\n~~~", "    ls -la")) {
            assertEquals("Run:\nls -la\nDone.", spokenMarkdown("Run:\n\n$code\n\nDone."), code)
        }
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
