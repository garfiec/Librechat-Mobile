package com.garfiec.librechat.feature.chat.components.artifact

import com.garfiec.librechat.core.model.MessageTexts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Expected values are what upstream's own `findAllArtifacts` and `replaceArtifactContent` give at the pin. */
class StoredArtifactsTest {
    private val page = artifact("page", "```html\n<p>one</p>\n```")
    private val chart = artifact("chart", "```mermaid\nA-->B\n```")

    @Test
    fun artifactsAreCountedAcrossTheMessagesTextParts() {
        val parts = listOf("Hi\n$page\nand\n$chart", null, artifact("last", "plain"))
        val texts = MessageTexts(parts, text = artifact("unused", "x"))
        val found = StoredArtifact.of(texts)
        assertEquals(listOf("<p>one</p>", "A-->B", "plain\n"), found.map { it.text })
        assertEquals(directive("last"), found[2].opening)
    }

    @Test
    fun theMessagesTextCountsOnlyWhenNoPartHasAnArtifact() {
        assertEquals(listOf("A-->B"), StoredArtifact.of(MessageTexts(listOf("Hello", null), text = chart)).map { it.text })
    }

    @Test
    fun aMarkerInProseAndOneInACodeBlockCountToo() {
        val prose = MessageTexts(listOf("Write :::artifact to start one.\n:::\n$page"), text = null)
        assertEquals(listOf(null, "<p>one</p>"), StoredArtifact.of(prose).map { it.text }.map { it?.ifEmpty { null } })
        val fenced = MessageTexts(listOf("```\n$page\n```\n$chart"), text = null)
        assertEquals(2, StoredArtifact.of(fenced).size)
    }

    @Test
    fun aLongerFenceHoldsAShorterOne() {
        val text = "Run it:\n```sh\nls\n```\ndone"
        val texts = MessageTexts(listOf(artifact("doc", "````md\n$text\n````")), text = null)
        assertEquals(text, StoredArtifact.of(texts).single().text)
        assertTrue(StoredArtifact.canStore(texts, 0, "$text\n```\nmore\n```"))
        assertFalse(StoredArtifact.canStore(texts, 0, "$text\n````\nmore"))
    }

    @Test
    fun textBehindTheFenceMakesTheWholeBodyTheText() {
        val body = "```js\n1\n```\nand\n```js\n2\n```"
        assertEquals("$body\n", StoredArtifact.of(MessageTexts(listOf(artifact("doc", body)), null)).single().text)
    }

    @Test
    fun aLineThatEndsTheArtifactTooEarlyCannotBeStored() {
        val fenced = MessageTexts(listOf(page + "\n" + chart), text = null)
        assertFalse(StoredArtifact.canStore(fenced, 0, "a\n```\nb"))
        // Inside a closed code block a `:::` is only text.
        assertTrue(StoredArtifact.canStore(fenced, 0, "a\n:::\nb"))
        assertFalse(StoredArtifact.canStore(MessageTexts(listOf(artifact("doc", "plain")), null), 0, "a\n:::\nb"))
        assertFalse(StoredArtifact.canStore(fenced, 2, "a"))
    }

    @Test
    fun onlyEmptyLinesAtTheEndMayGetLost() {
        val texts = MessageTexts(listOf(page), text = null)
        assertTrue(StoredArtifact.canStore(texts, 0, "a\n\nb\n\n\n"))
        assertTrue(StoredArtifact.canStore(texts, 0, "\n\na"))
    }

    @Test
    fun backslashesInFrontOfADollarSurviveTheServer() {
        assertEquals("""a $ \\\$ \\\\$""", """a $ \$ \\$""".asRequestText())
        assertTrue(isEditableArtifact("echo \\\$HOME \\\\\\\$x \$5"))
        assertFalse(isEditableArtifact("""$$\\ce{H2O}$$"""))
        assertFalse(REWRITTEN_FORMULA.isStoredAsTyped())
        assertFalse(isEditableArtifact("a\r\nb"))
    }

    @Test
    fun aShownArtifactIsFoundByItsPlace() {
        val message = MessageArtifacts("c", "m", MessageTexts(listOf("Hi\n$page", chart), text = null))
        assertEquals(ArtifactPlace("c", "m", 1, listOf(directive("page"), directive("chart"))), message.placeOf(shown(chart)))
    }

    @Test
    fun anArtifactThatCouldBeAnotherHasNoPlace() {
        val twice = MessageArtifacts("c", "m", MessageTexts(listOf("$page\n$page"), text = null))
        assertNull(twice.placeOf(shown(page)))
        val message = MessageArtifacts("c", "m", MessageTexts(listOf(page), text = null))
        assertNull(message.placeOf(shown(chart)))
        assertNull(message.placeOf(shown(page).copy(isComplete = false)))
        assertNull(message.placeOf(shown(page).copy(source = ArtifactFileSource("f", null, "a.html", null))))
    }

    @Test
    fun anArtifactWithoutAnIdentifierIsFoundToo() {
        val anonymous = ":::artifact{type=\"text/html\" title=\"T\"}\n<b>x</b>\n:::"
        val message = "Some words before it.\n$anonymous"
        val shown = (detectArtifacts(message).last() as ArtifactSegment.ArtifactReference).artifact
        assertEquals(0, MessageArtifacts("c", "m", MessageTexts(listOf(message), null)).placeOf(shown)?.index)
    }

    @Test
    fun aRemarkBehindTheCodeThatTheAppLeavesOutMakesItNotEditable() {
        val remark = artifact("page", "```html\n<p>one</p>\n```\nA remark.")
        assertEquals("<p>one</p>", shown(remark).content)
        assertNull(MessageArtifacts("c", "m", MessageTexts(listOf(remark), null)).placeOf(shown(remark)))
    }

    private fun shown(source: String) = (detectArtifacts(source).single() as ArtifactSegment.ArtifactReference).artifact

    private fun directive(name: String) = ":::artifact{identifier=\"$name\" type=\"text/html\" title=\"T\"}"

    private fun artifact(name: String, body: String) = "${directive(name)}\n$body\n:::"
}
