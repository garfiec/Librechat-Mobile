package com.garfiec.librechat.feature.chat.components.artifact

import com.garfiec.librechat.core.model.MessageTexts
import com.garfiec.librechat.feature.chat.components.MAX_EDITED_BYTES

/**
 * An artifact of a message where the server's edit route finds it: by its place among all it counts. That
 * is not [detectArtifacts]' count, as the server also counts a marker in prose or inside a code block.
 * Ported from `packages/api/src/artifacts/update.ts`; its quirks are part of the contract.
 */
class StoredArtifact private constructor(
    /** The content part it is in, or null when it is in the message's text. */
    private val partIndex: Int?,
    private val source: String,
    private val start: Int,
    private val end: Int,
) {
    /** The line that opens it, which an edit never changes. */
    val opening: String get() = source.substring(start, source.lineEndAt(start)).trimEnd()

    /** The text an edit replaces, or null when it has no place for one. */
    val text: String? = range()?.let { (from, to) -> source.substring(from, to) }

    /** As the app's own reading has it, when that agrees that this is one artifact. */
    internal val shown: Artifact?
        get() = (detectArtifacts(source.substring(start, end)).singleOrNull() as? ArtifactSegment.ArtifactReference)?.artifact

    private fun range(): Pair<Int, Int>? {
        val lineEnd = source.lineEndAt(start)
        if (lineEnd >= end) return null
        val contentStart = lineEnd + 1
        val contentEnd = closeOf(source, start) ?: end
        val fenceStart = (contentStart until contentEnd).firstOrNull { !source[it].isJsSpace() } ?: return contentStart to contentEnd
        val fenceEnd = source.lineEndAt(fenceStart)
        val fence = fenceOf(source.substring(fenceStart, fenceEnd)) ?: return contentStart to contentEnd
        val from = minOf(fenceEnd + 1, source.length)
        var line = from
        while (line < contentEnd) {
            val lineStop = source.lineEndAt(line)
            if (fence.isClosedBy(source.substring(line, lineStop))) {
                val hasMore = (lineStop until contentEnd).any { !source[it].isJsSpace() }
                if (hasMore) return contentStart to contentEnd
                return from to if (source[line - 1] == '\n') maxOf(line - 1, from) else line
            }
            line = lineStop + 1
        }
        return from to maxOf(contentEnd, from)
    }

    /** The message's texts with [text] in the place of this artifact's, as the server would store them. */
    private fun replaced(texts: MessageTexts, text: String): MessageTexts? {
        val (from, to) = range() ?: return null
        val rest = source.substring(from + source.substring(from, to).removeSuffix("\n").length)
        val separator = if (rest.startsWith('\n') || text.endsWith('\n')) "" else "\n"
        val stored = collapseBeforeClosingFence(source.substring(0, from) + text + separator + rest)
        return if (partIndex == null) {
            texts.copy(text = stored)
        } else {
            texts.copy(parts = texts.parts.mapIndexed { index, part -> if (index == partIndex) stored else part })
        }
    }

    companion object {
        /** All artifacts of a message, in the server's order. */
        fun of(texts: MessageTexts): List<StoredArtifact> =
            texts.parts.flatMapIndexed { index, part -> part?.let { find(it, index) }.orEmpty() }
                .ifEmpty { find(texts.text.orEmpty(), partIndex = null) }

        private fun find(source: String, partIndex: Int?): List<StoredArtifact> = buildList {
            var start = source.indexOf(MARKER)
            while (start >= 0) {
                val end = closeOf(source, start)?.let { it + CLOSE.length } ?: source.length
                add(StoredArtifact(partIndex, source, start, end))
                start = source.indexOf(MARKER, end)
            }
        }

        /**
         * Whether the server can store [text] as the artifact at [index] and find all of it there again, with
         * the message's other artifacts as they are. A line in it can end the artifact's code block, or the
         * artifact itself, too early. Only the line breaks at its very end may get lost. [text] has to be
         * [isStoredAsTyped] too.
         */
        fun canStore(texts: MessageTexts, index: Int, text: String): Boolean {
            val before = of(texts)
            val after = before.getOrNull(index)?.replaced(texts, text)?.let(::of) ?: return false
            return after.size == before.size && after.indices.all { at ->
                val now = after[at]
                now.opening == before[at].opening &&
                    if (at == index) now.text?.trimEnd('\n') == text.trimEnd('\n') else now.text == before[at].text
            }
        }
    }
}

/**
 * Where a shown artifact is stored. [openings] are the first lines of all the message's artifacts, by which
 * the editor finds out whether [index] still means the same one.
 */
data class ArtifactPlace(
    val conversationId: String,
    val messageId: String,
    val index: Int,
    val openings: List<String>,
    /** The chat is a temporary one, of which nothing is stored on the device. */
    val isTemporary: Boolean = false,
)

/** Finds the places of the artifacts drawn from one message. */
class MessageArtifacts(
    private val conversationId: String,
    private val messageId: String,
    private val texts: MessageTexts,
    private val isTemporary: Boolean = false,
) {
    private val stored by lazy { StoredArtifact.of(texts) }

    /** Null when [artifact] can't be edited, or when the message has none or several that look like it. */
    internal fun placeOf(artifact: Artifact): ArtifactPlace? {
        if (!artifact.isComplete) return null
        val index = stored.indices.singleOrNull { stored[it].shown?.isSameAs(artifact) == true } ?: return null
        val text = stored[index].text ?: return null
        // What the app shows as its content has to be what an edit replaces.
        if (text.trim() != artifact.content.trim() || !isEditableArtifact(text)) return null
        return ArtifactPlace(conversationId, messageId, index, stored.map { it.opening }, isTemporary)
    }

    private fun Artifact.isSameAs(other: Artifact) =
        copy(identifier = if (hasIdentifier) identifier else other.identifier) == other
}

/** Whether [text] survives the way to the server and back, and fits the editor. */
fun isEditableArtifact(text: String): Boolean =
    '\r' !in text && text.length <= MAX_EDITED_BYTES && text.isStoredAsTyped()

/**
 * The text as the edit route has to get it: it takes up to two backslashes away in front of each `$`, which
 * the web client's own drawing adds (`packages/api/src/utils/latex.ts`).
 */
fun String.asRequestText(): String = ESCAPED_DOLLAR.replace(this) { "\\\\" + it.value }

/** Whether the edit route leaves this text as it is. It rewrites formulas of the form [REWRITTEN_FORMULA]. */
fun String.isStoredAsTyped(): Boolean = storedForm(asRequestText()) == this

const val REWRITTEN_FORMULA = "$$\\\\ce{…}$$"

/** What the edit route makes of [text] before it stores it. */
private fun storedForm(text: String): String = text
    .replace(LOST_BACKSLASHES) { "$" }
    .replace(LOST_CHEMISTRY) { "$\\${it.groupValues[1]}{${it.groupValues[2]}}$" }

private val ESCAPED_DOLLAR = Regex("""\\+\$""")
private val LOST_BACKSLASHES = Regex("""\\\\?\$""")
private val LOST_CHEMISTRY = Regex("""\$\$\\\\(ce|pu)\{([^}]*)\}\$\$""")

private const val MARKER = ":::artifact"
private const val CLOSE = ":::"
private const val SHORTEST_FENCE = 3

private class Fence(val marker: Char, val length: Int) {
    fun isClosedBy(line: String): Boolean = line.trim { it.isJsSpace() }.let { it.length >= length && it.all { char -> char == marker } }
}

private fun fenceOf(line: String): Fence? {
    val fence = line.trimStart { it.isJsSpace() }
    val marker = fence.firstOrNull()?.takeIf { it == '`' || it == '~' } ?: return null
    return Fence(marker, fence.takeWhile { it == marker }.length).takeIf { it.length >= SHORTEST_FENCE }
}

/** Where the `:::` that closes the artifact at [start] is; one inside a code block only when that never ends. */
private fun closeOf(source: String, start: Int): Int? {
    var fence: Fence? = null
    var inFence: Int? = null
    var line = source.lineEndAt(start) + 1
    while (line < source.length) {
        val lineEnd = source.lineEndAt(line)
        val text = source.substring(line, lineEnd)
        val open = fence
        val first = text.indexOfFirst { !it.isJsSpace() }
        if (first >= 0 && text.startsWith(CLOSE, first) && !text.startsWith(MARKER, first)) {
            if (open == null) return line + first
            inFence = inFence ?: (line + first)
        }
        if (open == null) {
            fence = fenceOf(text)
        } else if (open.isClosedBy(text)) {
            fence = null
            inFence = null
        }
        line = lineEnd + 1
    }
    return inFence.takeIf { fence != null }
}

private fun collapseBeforeClosingFence(text: String): String = EMPTY_LINES.replace(text) { lines ->
    if (isClosingFenceAt(text, lines.range.last + 1)) "\n" else lines.value
}

private val EMPTY_LINES = Regex("\n{2,}")

private fun isClosingFenceAt(text: String, start: Int): Boolean {
    val marker = text.getOrNull(start)?.takeIf { it == '`' || it == '~' } ?: return false
    var at = start
    while (at < text.length && text[at] == marker) at++
    if (at - start < SHORTEST_FENCE) return false
    val next = (at until text.length).firstOrNull { !text[it].isJsSpace() } ?: return false
    return text.indexOf('\n', at) in at until next && text.startsWith(CLOSE, next)
}

private fun String.lineEndAt(start: Int): Int = indexOf('\n', start).let { if (it < 0) length else it }

/** JavaScript's white space, which Kotlin's differs from. */
private fun Char.isJsSpace(): Boolean = this in JS_SPACES || this in '\u2000'..'\u200a'

private const val JS_SPACES = " \t\n\u000b\u000c\r\u00a0\u1680\u2028\u2029\u202f\u205f\u3000\ufeff"
