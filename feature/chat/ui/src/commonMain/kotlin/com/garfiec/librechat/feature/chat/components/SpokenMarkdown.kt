package com.garfiec.librechat.feature.chat.components

import com.garfiec.librechat.core.model.content.stripCitations
import org.intellij.markdown.IElementType
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.getTextInNode
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.flavours.gfm.GFMTokenTypes

// An image, unless a backtick right before it makes it code. The address may hold one pair of parentheses
// and be a data URI of any length: no group repeats per character, which would overflow the stack.
private val IMAGE_REGEX = Regex("""(?<!`)!\[([^\]]*)]\([^()]*(?:\([^()]*\)[^()]*)?\)""")

/**
 * The words [markdown] displays, without markers or addresses. TalkBack reads this instead of the
 * reply, so no text the reply displays may be missing.
 */
internal fun spokenMarkdown(markdown: String): String =
    parseMarkdownSegments(stripCitations(markdown)).joinToString("\n", transform = ::spokenSegment).trim()

private fun spokenSegment(segment: MarkdownSegment): String = when (segment) {
    is MarkdownSegment.TextBlock -> spokenText(segment.text)
    is MarkdownSegment.InlineLatexText -> segment.segments.joinToString(" ") { inline ->
        when (inline) {
            is InlineSegment.Text -> spokenText(inline.text)
            is InlineSegment.Latex -> inline.latex
        }
    }
    is MarkdownSegment.LatexBlock -> segment.latex
    is MarkdownSegment.CodeBlock -> segment.code
    is MarkdownSegment.Table -> (listOf(segment.headers) + segment.rows).joinToString("\n", transform = ::spokenRow)
}

private fun spokenRow(cells: List<String>): String =
    cells.map(::tableCellPlainText).filter(String::isNotBlank).joinToString(", ")

private fun spokenText(markdown: String): String {
    val text = markdown.replace(IMAGE_REGEX, "$1")
    return buildString {
        walkMarkdownRuns(text, onUndrawn = { appendUndrawn(it, text) }) { appendLine(it.text) }
    }.trim()
}

/** List marks, and the code and tables [parseMarkdownSegments] leaves in the text (a `c++` fence, a quoted table). */
private fun StringBuilder.appendUndrawn(node: ASTNode, markdown: String) {
    when (node.type) {
        MarkdownTokenTypes.LIST_NUMBER, GFMTokenTypes.CHECK_BOX -> append(node.getTextInNode(markdown).trim()).append(' ')
        MarkdownElementTypes.CODE_FENCE -> node.texts(MarkdownTokenTypes.CODE_FENCE_CONTENT, markdown).forEach(::appendLine)
        MarkdownElementTypes.CODE_BLOCK -> node.texts(MarkdownTokenTypes.CODE_LINE, markdown).forEach(::appendLine)
        GFMElementTypes.TABLE -> node.children
            .filter { it.type == GFMElementTypes.HEADER || it.type == GFMElementTypes.ROW }
            .forEach { appendLine(spokenRow(it.texts(GFMTokenTypes.CELL, markdown))) }
        else -> Unit
    }
}

private fun ASTNode.texts(type: IElementType, markdown: String): List<String> =
    children.filter { it.type == type }.map { it.getTextInNode(markdown).trim().toString() }
