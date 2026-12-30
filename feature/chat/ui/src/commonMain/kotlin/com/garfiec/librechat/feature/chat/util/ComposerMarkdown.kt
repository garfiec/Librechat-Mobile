package com.garfiec.librechat.feature.chat.util

private class Delimiter(val marker: String, val style: ComposerStyle)

// Longest first, so `**` is never read as two `*`.
private val DELIMITERS = listOf(
    Delimiter("***", ComposerStyle.BOLD_ITALIC),
    Delimiter("**", ComposerStyle.BOLD),
    Delimiter("~~", ComposerStyle.STRIKE),
    Delimiter("*", ComposerStyle.ITALIC),
    Delimiter("`", ComposerStyle.CODE),
)

private val HEADING = Regex("""#{1,6} +(?=\S)""")
private val BULLET = Regex("""\s*- (?=\S)""")
private const val FENCE_LENGTH = 3

/** Whether [offset] is inside a code block, where markdown is only characters. */
fun isInCodeBlock(text: String, offset: Int): Boolean {
    var prose = false
    forEachProseLine(text.substring(0, offset) + "x") { _, end -> prose = end == offset + 1 }
    return !prose
}

private inline fun forEachProseLine(text: String, action: (start: Int, end: Int) -> Unit) {
    var fence = 0
    var start = 0
    while (start <= text.length) {
        val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
        var ticks = start
        while (ticks < end && text[ticks] in " >") ticks++
        val indent = ticks
        while (ticks < end && text[ticks] == '`') ticks++
        val length = ticks - indent
        when {
            fence == 0 && length >= FENCE_LENGTH -> fence = length
            fence == 0 -> action(start, end)
            length >= fence -> fence = 0
        }
        start = end + 1
    }
}

/** The offsets of the list dashes in [text], outside code. */
internal fun parseBullets(text: String): List<Int> {
    if ("- " !in text) return emptyList()
    return buildList {
        forEachProseLine(text) { start, end ->
            val match = BULLET.matchAt(text, start)
            if (match != null && match.range.last < end) add(match.range.last - 1)
        }
    }
}

/** The formatting in [text], outside code, an outer span before the ones inside it. */
internal fun parseSpans(text: String): List<ComposerSpan> {
    if (text.none { it in "*~`[#" }) return emptyList()
    return buildList {
        forEachProseLine(text) { start, end ->
            val heading = HEADING.matchAt(text, start)
            val content = if (heading != null && heading.range.last < end) heading.range.last + 1 else start
            if (content > start) add(ComposerSpan(ComposerStyle.HEADING, start, content, end, end))
            parseInline(text, content, end, this)
        }
    }
}

private fun parseInline(text: String, from: Int, until: Int, into: MutableList<ComposerSpan>) {
    var at = from
    while (at < until) {
        val span = if (text[at] == '[') link(text, at, until) else delimited(text, at, until)
        if (span == null) {
            // A run of one symbol that opens nothing is not looked at again from its middle.
            val symbol = text[at]
            at++
            if (symbol in "*~`") while (at < until && text[at] == symbol) at++
        } else {
            into += span
            if (span.style != ComposerStyle.CODE) parseInline(text, span.contentStart, span.contentEnd, into)
            at = span.end
        }
    }
}

private fun delimited(text: String, at: Int, until: Int): ComposerSpan? =
    DELIMITERS.filter { text.startsWith(it.marker, at) }.firstNotNullOfOrNull { closed(text, at, until, it) }

private fun closed(text: String, at: Int, until: Int, delimiter: Delimiter): ComposerSpan? {
    val size = delimiter.marker.length
    val symbol = delimiter.marker[0]
    val content = at + size
    val run = text.endOfRun(at, until)
    val opensBoth = delimiter.opensBoth(run - at)
    if (run - at != size && !opensBoth) return null
    if (run >= until || text[run].isWhitespace()) return null
    val afterLetter = delimiter.style == ComposerStyle.ITALIC && text.isLetterAt(at - 1)
    var innerOpen = opensBoth
    var from = text.nextIn(symbol, run, until)
    while (from < until) {
        val end = text.endOfRun(from, until)
        val length = end - from
        val beforeLetter = text.isLetterAt(end)
        val closes = !text[from - 1].isWhitespace()
        val fits = length == size || innerOpen && length == BOTH
        // `2*3*4` is arithmetic.
        val arithmetic = afterLetter && beforeLetter
        if (closes && fits && !arithmetic) return ComposerSpan(delimiter.style, at, content, end - size, end)
        if (closes && !innerOpen && text.opensNext(from, size, length, until)) {
            return ComposerSpan(delimiter.style, at, content, from, from + size)
        }
        // `***a* b**` again: its first closing marker says the opening is two.
        if (size == BOTH && closes && !innerOpen && !beforeLetter) return null
        if (delimiter.isInner(length) && (closes || !text.isSpaceAt(end))) innerOpen = !innerOpen
        from = text.nextIn(symbol, end, until)
    }
    return null
}

/**
 * Whether the run of [length] at [from] closes with its first [size] symbols and opens other formatting
 * with the rest, as in `**a***b*`. Markdown never splits a run where the two add up to a multiple of 3.
 */
private fun String.opensNext(from: Int, size: Int, length: Int, until: Int): Boolean =
    length > size && (length + size) % BOTH != 0 && delimited(this, from + size, until) != null

/** `***a* b**` opens bold and, inside it, italic. Any other run longer than the marker is no opening. */
private fun Delimiter.opensBoth(length: Int): Boolean = marker[0] == '*' && length == BOTH && marker.length < BOTH

/** Whether a run of [length] inside this formatting is the marker of the other one that `***` holds. */
private fun Delimiter.isInner(length: Int): Boolean =
    marker[0] == '*' && (length == BOTH - marker.length || marker.length == BOTH)

private fun String.isLetterAt(index: Int): Boolean = index in indices && this[index].isLetterOrDigit()

private fun String.isSpaceAt(index: Int): Boolean = index !in indices || this[index].isWhitespace()

private fun String.endOfRun(from: Int, until: Int): Int {
    var end = from
    while (end < until && this[end] == this[from]) end++
    return end
}

private fun String.nextIn(symbol: Char, from: Int, until: Int): Int {
    var at = from
    while (at < until && this[at] != symbol) at++
    return at
}

private const val BOTH = 3

private fun link(text: String, at: Int, until: Int): ComposerSpan? {
    var middle = at + 1
    while (middle < until && text[middle] != '[' && text[middle] != ']') middle++
    if (middle == at + 1 || !text.startsWith("](", middle)) return null
    val address = middle + 2
    if (!text.startsWith("http", address) && !text.startsWith("mailto:", address)) return null
    var close = address
    while (close < until && text[close] != ')' && !text[close].isWhitespace()) close++
    if (close >= until || text[close] != ')') return null
    return ComposerSpan(ComposerStyle.LINK, at, at + 1, middle, close + 1)
}
