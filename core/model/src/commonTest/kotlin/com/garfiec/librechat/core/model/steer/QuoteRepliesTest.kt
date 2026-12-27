package com.garfiec.librechat.core.model.steer

import kotlin.test.Test
import kotlin.test.assertEquals

/** The vectors of upstream's `replies.spec.ts`. */
class QuoteRepliesTest {

    private fun reply(text: String) = mergeReplies("", listOf(QuoteReply("q", text))).removePrefix("> q\n\n")

    @Test
    fun putsEachReplyUnderItsPassageAndTheMessageLast() {
        assertEquals(
            "> First line\n> second line\n>\n> last line\n\nIs that so?\n\n> gamma\n\nDrop it.\n\nThen write it.",
            mergeReplies(
                "Then write it.",
                listOf(
                    QuoteReply("First line\r\nsecond line\n\nlast line", " Is that so?\n"),
                    QuoteReply("gamma", "Drop it."),
                ),
            ),
        )
    }

    @Test
    fun aBlankMessageAddsNothingAndNoRepliesChangeNothing() {
        assertEquals("> a\n\nb", mergeReplies("  ", listOf(QuoteReply("a", "b"))))
        assertEquals("  as typed ", mergeReplies("  as typed ", emptyList()))
    }

    @Test
    fun anOpenFenceIsClosed() {
        assertEquals("```js\nconst a = 1;\n```", reply("```js\nconst a = 1;"))
        assertEquals("~~~~\ncode\n~~~\n~~~~", reply("~~~~\ncode\n~~~"))
        assertEquals("$$\nx = 1\n$$", reply("$$\nx = 1"))
    }

    @Test
    fun anOpenIndentedFenceOrHtmlBlockIsEscaped() {
        assertEquals("text\n\n  \\`\\`\\`\ncode", reply("text\n\n  ```\ncode"))
        assertEquals("\\<!-- later", reply("<!-- later"))
        assertEquals("\\<pre>\ntext", reply("<pre>\ntext"))
        assertEquals("\\<?php\necho 1;", reply("<?php\necho 1;"))
        assertEquals("\\<!DOCTYPE", reply("<!DOCTYPE"))
        // Trimmed first, so the fence has no indent and is closed around the comment.
        assertEquals("```\n<!-- both\n```", reply("  ```\n<!-- both"))
    }

    @Test
    fun blocksThatEndByThemselvesAreLeftAlone() {
        val text = "```\n<!-- code -->\n$$\n```\n\n<!-- note -->\n\n$$\nx\n$$"
        assertEquals(text, reply(text))
        assertEquals("- one\n- two", reply("- one\n- two"))
    }
}
