package com.garfiec.librechat.feature.chat.components

import androidx.compose.material3.darkColorScheme
import com.garfiec.librechat.core.ui.theme.SyntaxColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CodeRowsTest {
    private fun CodeRows.texts() = List(size) { this[it] }
    private fun CodeRows.numbers() = List(size) { number(it) }

    @Test
    fun every_line_is_a_row_and_a_final_line_break_adds_none() {
        assertEquals(listOf("a", "", "b"), codeRows("a\n\nb\n").texts())
        assertEquals(listOf<Int?>(1, 2, 3), codeRows("a\r\n\r\nb").numbers())
        assertEquals(listOf("a", "", "b"), codeRows("a\r\n\r\nb").texts())
        assertEquals(listOf(""), codeRows("").texts())
        assertEquals(listOf("", ""), codeRows("\n\n").texts())
    }

    @Test
    fun a_long_line_goes_on_in_rows_without_a_number() {
        val rows = codeRows("x".repeat(MAX_ROW_CHARS * 2 + 1) + "\nend")

        assertEquals(listOf(1, null, null, 2), rows.numbers())
        assertEquals(listOf(MAX_ROW_CHARS, MAX_ROW_CHARS, 1, 3), rows.texts().map { it.length })
        assertEquals(2, rows.lineCount)
    }

    @Test
    fun a_long_line_is_never_cut_inside_a_character() {
        val source = "x" + "😀".repeat(MAX_ROW_CHARS)
        val rows = codeRows(source)

        assertEquals(source, rows.texts().joinToString(""))
        assertTrue(rows.texts().none { it.last().isHighSurrogate() })
    }

    @Test
    fun the_width_counts_tabs_and_wide_characters() {
        assertEquals(6, codeRows("ab\n\tab\n").columns)
        assertEquals(4, codeRows("你好").columns)
    }

    @Test
    fun a_mebibyte_on_one_line_and_on_empty_lines_is_cut_into_all_its_rows() {
        assertEquals(MEBIBYTE / MAX_ROW_CHARS + 1, codeRows("x".repeat(MEBIBYTE)).size)
        assertEquals(MEBIBYTE, codeRows("\n".repeat(MEBIBYTE)).size)
    }

    @Test
    fun colours_go_on_over_rows() {
        val rows = codeRows("a = 1 /* one\ntwo */ b")
        val palette = SyntaxPalette(SyntaxColors.switchboard(darkColorScheme(), dark = true))

        val highlighted = highlightRows(rows, "javascript", palette)

        assertEquals(rows.texts(), highlighted.map { it.text })
        val comment = palette.styleOf(TokenKind.COMMENT)
        val comments = highlighted.map { row -> row.spanStyles.filter { it.item == comment }.map { row.text.substring(it.start, it.end) } }
        assertEquals(listOf(listOf("/* one"), listOf("two */")), comments)
    }

    @Test
    fun a_file_over_the_webs_limit_or_of_no_known_kind_stays_plain() {
        assertEquals("html", codeLanguage("pages/Index.HTML", 131_072))
        assertNull(codeLanguage("pages/Index.HTML", 131_073))
        assertNull(codeLanguage("notes.txt", 10))
    }

    private companion object {
        const val MEBIBYTE = 1_048_576
    }
}
