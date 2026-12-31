package com.garfiec.librechat.feature.chat.components

import com.garfiec.librechat.core.model.content.stripCitations

private val IMAGE_REGEX = Regex("""!\[([^\]]*)]\([^)]*\)""")
private val LIST_NUMBER_REGEX = Regex("""\d{1,9}[.)](?=\s*$)""")

/**
 * The words [markdown] displays, for a screen reader: no emphasis markers, no table bars, no link or
 * image addresses. Read by the parser the renderer uses ([markdownRuns], [tableCellPlainText]), never cut
 * by patterns: a `*` or `_` inside a word or a name is text and stays. A table row is one line.
 */
internal fun spokenMarkdown(markdown: String): String =
    parseMarkdownSegments(stripCitations(markdown)).joinToString("\n", transform = ::spokenSegment).trim()

private fun spokenSegment(segment: MarkdownSegment): String = when (segment) {
    is MarkdownSegment.TextBlock -> spokenRuns(segment.text)
    is MarkdownSegment.InlineLatexText -> segment.segments.joinToString(" ") { inline ->
        when (inline) {
            is InlineSegment.Text -> spokenRuns(inline.text)
            is InlineSegment.Latex -> inline.latex
        }
    }
    is MarkdownSegment.LatexBlock -> segment.latex
    is MarkdownSegment.CodeBlock -> segment.code
    is MarkdownSegment.Table -> (listOf(segment.headers) + segment.rows).joinToString("\n") { row ->
        row.map(::tableCellPlainText).filter(String::isNotBlank).joinToString(", ")
    }
}

/** An image is its alt text. An ordered item's number is drawn beside its text, so no run holds it. */
private fun spokenRuns(markdown: String): String {
    val text = markdown.replace(IMAGE_REGEX, "$1")
    return markdownRuns(text).joinToString("\n") { run ->
        val lineStart = text.lastIndexOf('\n', run.nodeStart - 1) + 1
        listOfNotNull(LIST_NUMBER_REGEX.find(text.substring(lineStart, run.nodeStart))?.value, run.text).joinToString(" ")
    }
}
