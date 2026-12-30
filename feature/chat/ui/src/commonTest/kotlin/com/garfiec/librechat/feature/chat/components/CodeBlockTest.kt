package com.garfiec.librechat.feature.chat.components

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.text.AnnotatedString
import com.garfiec.librechat.core.ui.theme.SyntaxColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

class CodeBlockTest {

    private fun highlight(code: String, language: String?, palette: SyntaxPalette = DARK) =
        highlightSyntax(code, language, palette)

    private fun AnnotatedString.spansOf(kind: TokenKind, palette: SyntaxPalette = DARK): List<String> =
        spanStyles.filter { it.item == palette.styleOf(kind) }.map { text.substring(it.start, it.end) }

    private fun AnnotatedString.stringSpans(): List<String> = spansOf(TokenKind.STRING)

    // --- long strings must finish (see DOUBLE_QUOTED) ---

    @Test
    fun a_very_long_string_literal_highlights_in_every_language() {
        val body = "a".repeat(LONG)
        for (language in LANGUAGES) {
            val doubled = "x = \"$body\""
            assertEquals(doubled, highlight(doubled, language).text, language)
            val single = "x = '$body'"
            assertEquals(single, highlight(single, language).text, language)
        }
    }

    @Test
    fun an_unterminated_string_still_streaming_highlights() {
        val code = "x = \"" + "a".repeat(LONG)
        for (language in LANGUAGES) {
            assertEquals(code, highlight(code, language).text, language)
        }
    }

    @Test
    fun a_long_escaped_json_value_is_one_string() {
        val value = "\"" + "\\n".repeat(LONG / 2) + "\""
        val highlighted = highlight("{\"content\": $value}", "json")
        assertEquals(listOf(value), highlighted.stringSpans())
    }

    @Test
    fun a_very_long_rust_number_is_one_number() {
        val number = "1" + "_000".repeat(LONG)
        assertEquals(listOf(number), highlight("let x = $number;", "rust").spansOf(TokenKind.NUMBER))
    }

    @Test
    fun a_file_of_blank_lines_highlights_promptly_in_every_language() {
        val blank = "\n".repeat(130_000)
        for (language in LANGUAGES) {
            val took = measureTime { assertEquals(blank, highlight(blank, language).text, language) }
            assertTrue(took < 5.seconds, "$language took $took")
        }
    }

    // --- ordinary code ---

    @Test
    fun rust_numbers_keep_their_separators_and_suffix() {
        val rust = "let a = 1_000_000u64 + 2.5f32 + 7; let b_1 = 3x;"
        assertEquals(listOf("1_000_000u64", "2.5f32", "7"), highlight(rust, "rust").spansOf(TokenKind.NUMBER))
    }

    @Test
    fun yaml_and_toml_keys_are_coloured_with_their_indent() {
        assertEquals(
            listOf("name", "  on-call", "\tx.y"),
            highlight("name: a\n\n  on-call : b\n\tx.y: 1\nword\n", "yaml").spansOf(TokenKind.CONSTANT),
        )
        assertEquals(
            listOf("name", "  a.b"),
            highlight("name = \"a\"\n\n  a.b= 1\n", "toml").spansOf(TokenKind.CONSTANT),
        )
    }

    @Test
    fun strings_with_escapes_end_at_their_closing_quote() {
        val kotlin = "val s = \"say \\\"hi\\\"\" + 'c' // \"not a string\"\nval t = \"a\\\\\" + \"b\""
        assertEquals(
            listOf("\"say \\\"hi\\\"\"", "'c'", "\"a\\\\\"", "\"b\""),
            highlight(kotlin, "kotlin").stringSpans(),
        )

        val python = "x = 'it\\'s' + \"q\""
        assertEquals(listOf("'it\\'s'", "\"q\""), highlight(python, "python").stringSpans())

        val json = "{\"k\": \"v\\\"w\", \"n\": 1}"
        assertEquals(listOf("\"v\\\"w\""), highlight(json, "json").stringSpans())
    }

    @Test
    fun css_property_names_are_whole_runs() {
        val css = ".a { color: red; --my-var : 1px; margin-top:0 }"
        assertEquals(listOf("color", "--my-var", "margin-top"), highlight(css, "css").spansOf(TokenKind.CONSTANT))
    }

    // --- theme ---

    @Test
    fun each_palette_colours_the_same_tokens_in_its_own_colours() {
        val code = "// hi\n@JvmStatic fun greet(n: Int = 3): String = \"a\"\n"
        val light = highlight(code, "kotlin", LIGHT)
        val dark = highlight(code, "kotlin", DARK)

        assertEquals(dark.spanStyles.map { it.start..it.end }, light.spanStyles.map { it.start..it.end })
        for (kind in TokenKind.entries.filter { it != TokenKind.CONSTANT }) {
            assertEquals(dark.spansOf(kind, DARK), light.spansOf(kind, LIGHT), "$kind")
            assertTrue(light.spansOf(kind, LIGHT).isNotEmpty(), "$kind")
        }
        assertNotEquals(dark.spanStyles.map { it.item }, light.spanStyles.map { it.item })
    }

    private companion object {
        // Far past the K/N recursion limit of any thread stack the tests or the app run on.
        const val LONG = 100_000

        val LIGHT = SyntaxPalette(SyntaxColors.switchboard(lightColorScheme(), dark = false))
        val DARK = SyntaxPalette(SyntaxColors.switchboard(darkColorScheme(), dark = true))

        val LANGUAGES = listOf(
            "kotlin", "java", "python", "javascript", "typescript", "json", "bash", "xml", "css", "sql",
            "go", "rust", "c", "swift", "ruby", "yaml", "toml", "dockerfile", "plaintext",
        )
    }
}
