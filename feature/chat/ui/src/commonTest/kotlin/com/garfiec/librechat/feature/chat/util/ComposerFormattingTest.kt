package com.garfiec.librechat.feature.chat.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ComposerFormattingTest {

    private fun shown(text: String): String {
        val formatting = ComposerFormatting(text)
        return text.indices.filterNot(formatting::isHidden)
            .map { if (it in formatting.bullets) '•' else text[it] }.joinToString("")
    }

    /** Replaces the visible text [old] the way a keyboard does, taking the markers either side of it. */
    private fun type(before: String, old: String, new: String): String {
        val formatting = ComposerFormatting(before)
        val visible = before.indices.filterNot(formatting::isHidden)
        val at = visible.map { before[it] }.joinToString("").indexOf(old)
        var start = visible[at]
        var end = visible[at + old.length - 1] + 1
        while (formatting.isHidden(start - 1)) start--
        while (formatting.isHidden(end)) end++
        return keepComposerFormatting(before, start, end, new)?.text ?: before.replaceRange(start, end, new)
    }

    private fun insert(before: String, at: Int, new: String): String =
        keepComposerFormatting(before, at, at, new)?.text ?: before.replaceRange(at, at, new)

    @Test
    fun `closed markers are hidden and unclosed ones are not`() {
        assertEquals("a bold and both gone x", shown("a **bold** and ***both*** ~~gone~~ `x`"))
        assertEquals("a **bold", shown("a **bold"))
        assertEquals("bold and gone too", shown("**bold and ~~gone~~ too**"))
        assertEquals("Title\n• one\n  • the docs", shown("# Title\n- one\n  - [the docs](https://example.com)"))
    }

    @Test
    fun `symbols that are not formatting stay`() {
        listOf("2*3*4", "a * b * c", "**", "****", "# ", "#tag", "- ", "x[1](y)", "```\n**a**\n```").forEach {
            assertEquals(it, shown(it))
        }
    }

    @Test
    fun `a correction or a suggestion keeps the word's formatting`() {
        assertEquals("a **bold** b", type("a **bodl** b", "bodl", "bold"))
        assertEquals("a **bolder** b", type("a **bold** b", "bold", "bolder"))
        assertEquals("a **light** b", type("a **bold** b", "bold", "light"))
        assertEquals("an ***odd*** b", type("a ***odd*** b", "a", "an"))
        assertEquals("[docs](https://example.com)", type("[dosc](https://example.com)", "dosc", "docs"))
    }

    @Test
    fun `letters carry the formatting on and a space or punctuation steps out of it`() {
        for (at in listOf(6, 8)) {
            assertEquals("**bolds**", insert("**bold**", at, "s"))
            assertEquals("**bold** ", insert("**bold**", at, " "))
            assertEquals("**bold**.", insert("**bold**", at, "."))
        }
    }

    @Test
    fun `one backspace at the end removes the formatting and the next a letter`() {
        assertEquals(ComposerEdit("a bold", 6), keepComposerFormatting("a **bold**", 7, 10, ""))
        assertEquals(ComposerEdit("a bold", 6), keepComposerFormatting("a **bold**", 9, 10, ""))
        assertNull(keepComposerFormatting("a bold", 5, 6, ""))
        assertEquals(ComposerEdit("x\nTitle", 2), keepComposerFormatting("x\n# Title", 1, 4, ""))
    }

    @Test
    fun `deleting a selected letter and shortening a word are not a backspace`() {
        assertEquals(" b", keepComposerFormatting("**a** b", 0, 5, "", backspace = false)?.text)
        assertEquals("**bol**", keepComposerFormatting("**bold**", 5, 8, "", backspace = false)?.text)
        assertEquals("a **bold** ", type("a **bolds**", "bolds", "bold "))
    }

    @Test
    fun `only an offset between fences is in a code block`() {
        val text = "a\n```\ncode\n```\nb"
        assertEquals(listOf(false, true, false), listOf(0, text.indexOf("code") + 2, text.length).map { isInCodeBlock(text, it) })
    }

    @Test
    fun `a field that edits the draft itself gets the same edits`() {
        assertEquals(ComposerEdit("a bold", 6), keepComposerFormatting("a **bold**", "a **bol**", 7))
        assertEquals(ComposerEdit("a bold", 6), keepComposerFormatting("a **bold**", "a **bold*", 9))
        assertEquals("**bold** ", keepComposerFormatting("**bold**", "**bold **", 7)?.text)
        assertEquals("**bolds**", keepComposerFormatting("**bold**", "**bold**s", 9)?.text)
        assertNull(keepComposerFormatting("**boold**", "**bood**", 5))
        assertEquals("**bold**", keepComposerFormatting("**bodl**", "**bold**", 6)?.text)
    }

    @Test
    fun `markers move to the text an edit leaves them`() {
        assertEquals("**very** ", type("**very bold**", "bold", ""))
        assertEquals(" **bold**", type("**very bold**", "very", ""))
        assertEquals("**~~a~~** ", type("**~~a bc~~**", "bc", ""))
        assertEquals(ComposerEdit("**ve**\n**ry**", 7), keepComposerFormatting("**very**", 4, 4, "\n"))
        assertEquals("[a](http://x)\n[b](http://x)", insert("[ab](http://x)", 2, "\n"))
        assertEquals("**a**\n- x\n**b**", insert("**ab**", 3, "\n- x\n"))
        assertNull(keepComposerFormatting("**very**", 4, 4, " "))
        assertNull(keepComposerFormatting("**a** b", 6, 6, "\n"))
    }

    @Test
    fun `italic beside a letter and italic at the edge of bold are read`() {
        assertEquals("ait b", shown("a*it* b"))
        assertEquals("itb", shown("*it*b"))
        assertEquals("one two three", shown("***one* two *three***"))
        assertEquals("one two", shown("*one **two***"))
        assertEquals("one two three", shown("***one *two* three***"))
        assertEquals("a * b c", shown("**a * b** c"))
        assertEquals("oldi b", shown("**old***i* b"))
        assertEquals("iold", shown("*i***old**"))
    }

    @Test
    fun `code in an indented fence is not styled`() {
        val fence = "- a\n\n  ````\n  ```\n  **k\n  - **k**\n  ````\nend"
        assertEquals(fence.replaceFirst('-', '•'), shown(fence))
    }

    @Test
    fun `a selection carries the markdown of what it shows`() {
        val draft = "# Trip\n- a **bold *x*** [docs](http://x)"
        fun select(shown: String): String {
            val formatting = ComposerFormatting(draft)
            val visible = draft.indices.filterNot(formatting::isHidden)
            val at = formatting.selection(0, draft.length).shown.indexOf(shown)
            val part = formatting.selection(visible[at], visible[at + shown.length - 1] + 1)
            assertEquals(shown, part.shown)
            return part.markdown
        }
        assertEquals(draft, select("Trip\n• a bold x docs"))
        assertEquals("**ol**", select("ol"))
        assertEquals("***x*** [do](http://x)", select("x do"))
        assertEquals("rip", select("rip"))
    }

    @Test
    fun `a long draft full of symbols is read quickly`() {
        val log = "[INFO] a * b ` ~~ ** \n".repeat(20_000)
        assertEquals(emptyList(), ComposerFormatting(log).spans)
    }

    @Test
    fun `a pasted block goes on its own lines and inline text stays in the line`() {
        assertEquals(ComposerEdit("Hi\n\n# T\n\nyou", 9), pasteComposerMarkdown("Hiyou", 2, 2, "# T"))
        assertEquals("- a", pasteComposerMarkdown("old", 0, 3, "- a").text)
        assertEquals("x\n- a", pasteComposerMarkdown("x\n", 2, 2, "- a").text)
        assertEquals("a **b** c", pasteComposerMarkdown("a  c", 2, 2, "**b**").text)
    }

    @Test
    fun `formatted text pasted over or beside formatted text joins it or stands apart`() {
        assertEquals("**new**", pasteComposerMarkdown("**old**", 2, 5, "**new**").text)
        assertEquals("**oldnew**", pasteComposerMarkdown("**old**", 5, 5, "**new**").text)
        assertEquals("**newold**", pasteComposerMarkdown("**old**", 2, 2, "**new**").text)
        assertEquals("**oxld**", pasteComposerMarkdown("**old**", 3, 3, "**x**").text)
        assertEquals("**o**[x](http://a)**ld**", pasteComposerMarkdown("**old**", 3, 3, "[x](http://a)").text)
        assertEquals(ComposerEdit("**o**\n\n- x\n\n**ld**", 12), pasteComposerMarkdown("**old**", 3, 3, "- x"))
        assertEquals("# New", pasteComposerMarkdown("# Old", 2, 5, "# New").text)
        assertEquals("**new**", keepComposerFormatting("**old**", 2, 5, "**new**")?.text)
        assertEquals("*i***old**", pasteComposerMarkdown("**bold**", 2, 3, "*i*").text)
        for (caret in listOf(0 to 0, 0 to 2, 2 to 2)) {
            assertEquals("- x\n\n# Title", pasteComposerMarkdown("# Title", caret.first, caret.second, "- x").text)
        }
    }

    @Test
    fun `formatted words that come to touch are joined`() {
        assertEquals("**ab**", keepComposerFormatting("**a** **b**", 5, 6, "", backspace = false)?.text)
        assertEquals("**ab**", keepComposerFormatting("**a** **b**", 5, 6, "")?.text)
        assertEquals("**a**~~b~~", keepComposerFormatting("**a** ~~b~~", 5, 6, "")?.text)
    }

    @Test
    fun `typing at the start of a heading stays in it and an apostrophe stays in its word`() {
        assertEquals("# xTitle", insert("# Title", 0, "x"))
        assertEquals("\n# Title", insert("# Title", 0, "\n"))
        assertEquals("\n# Title", insert("# Title", 2, "\n"))
        assertEquals("# xTitle", insert("# Title", 2, "x"))
        assertEquals("**don't**", insert("**don**", 5, "'t"))
    }

    @Test
    fun `a selection of a marker alone shows nothing`() {
        val formatting = ComposerFormatting("a **b**")
        assertEquals(listOf(false, false, true), listOf(2 to 2, 2 to 4, 2 to 5).map { (start, end) -> formatting.showsAny(start, end) })
    }

    @Test
    fun `deleting forwards takes the letter`() {
        assertEquals("**bol**", keepComposerFormatting("**bold**", 5, 8, "", backspace = false)?.text)
    }

    @Test
    fun `a caret maps between the draft and what is shown`() {
        val formatting = ComposerFormatting("a **bold** b")
        assertEquals(listOf(2, 5, 8, 11), listOf(2, 3, 6, 7).map(formatting::toDraft))
        assertEquals(listOf(2, 2, 6, 6, 8), listOf(2, 4, 8, 10, 12).map(formatting::toVisible))
        assertEquals(listOf(2, 7), listOf(0, 5).map(ComposerFormatting("# Title")::toDraft))
        assertEquals(0, ComposerFormatting("").toDraft(0))
    }

    @Test
    fun `deleting inside or before formatted text leaves its markers`() {
        assertEquals("a **bod**", type("a **bold**", "l", ""))
        assertEquals("a**bold**", keepComposerFormatting("a **bold**", 1, 4, "")?.text)
        assertEquals("a ", type("a **bold**", "bold", ""))
    }
}
