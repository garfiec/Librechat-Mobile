package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.AnnotatedString

/** A file's text cut into rows that are laid out one at a time: its lines, and pieces of the very long ones. */
@Immutable
class CodeRows internal constructor(
    internal val text: String,
    private val starts: IntArray,
    private val ends: IntArray,
    private val numbers: IntArray,
    /** What the widest row takes, in characters of a monospaced font. */
    internal val columns: Int,
) {
    val size: Int get() = starts.size

    internal val lineCount: Int get() = numbers.last()

    internal fun start(row: Int): Int = starts[row]

    internal fun end(row: Int): Int = ends[row]

    /** The number of the line [row] starts, or null when it goes on with a long one. */
    internal fun number(row: Int): Int? = numbers[row].takeIf { row == 0 || it != numbers[row - 1] }

    internal operator fun get(row: Int): String = text.substring(starts[row], ends[row])
}

/** The rows of [source], with tabs as spaces. */
fun codeRows(source: String): CodeRows {
    val text = source.replace("\r\n", "\n").replace("\t", TAB)
    // A cut that spares a surrogate pair makes a row one shorter.
    val most = text.count { it == '\n' } + 1 + text.length / (MAX_ROW_CHARS - 1)
    val starts = IntArray(most)
    val ends = IntArray(most)
    val numbers = IntArray(most)
    var size = 0
    var line = 0
    var columns = 0
    var start = 0
    do {
        line++
        val lineEnd = text.indexOf('\n', start).let { if (it < 0) text.length else it }
        do {
            val end = rowEnd(text, start, lineEnd)
            starts[size] = start
            ends[size] = end
            numbers[size] = line
            size++
            columns = maxOf(columns, columnsOf(text, start, end))
            start = end
        } while (start < lineEnd)
        start = lineEnd + 1
    } while (start < text.length)
    return CodeRows(text, starts.copyOf(size), ends.copyOf(size), numbers.copyOf(size), columns)
}

private fun rowEnd(text: String, start: Int, lineEnd: Int): Int {
    val end = start + MAX_ROW_CHARS
    return when {
        end >= lineEnd -> lineEnd
        text[end - 1].isHighSurrogate() && text[end].isLowSurrogate() -> end - 1
        else -> end
    }
}

private fun columnsOf(text: String, start: Int, end: Int): Int {
    var columns = 0
    for (i in start until end) columns += if (text[i] <= LAST_ASCII) 1 else 2
    return columns
}

/** The language to colour the file at [path] in, or null to leave it plain, as the web does with one of a [length] over its limit. */
fun codeLanguage(path: String, length: Int): String? =
    langFromPath(path).takeIf { length <= MAX_COLOURED_CHARS && it != PLAINTEXT }

/** [rows] coloured as [language]. Reads the whole text at once, as a comment or a string may span rows. */
internal fun highlightRows(rows: CodeRows, language: String, palette: SyntaxPalette): List<AnnotatedString> {
    val spans = highlightSyntax(rows.text, language, palette).spanStyles
    var first = 0
    return List(rows.size) { row ->
        val start = rows.start(row)
        val end = rows.end(row)
        while (first < spans.size && spans[first].end <= start) first++
        val own = buildList {
            var next = first
            while (next < spans.size && spans[next].start < end) {
                val span = spans[next++]
                add(AnnotatedString.Range(span.item, maxOf(span.start, start) - start, minOf(span.end, end) - start))
            }
        }
        AnnotatedString(rows[row], own)
    }
}

internal const val MAX_ROW_CHARS = 500
private const val TAB = "    "
private const val LAST_ASCII = '\u007E'

/** Upstream `COLORED_LENGTH` (`client/src/components/Exhibit/Code.tsx`). */
private const val MAX_COLOURED_CHARS = 131_072
