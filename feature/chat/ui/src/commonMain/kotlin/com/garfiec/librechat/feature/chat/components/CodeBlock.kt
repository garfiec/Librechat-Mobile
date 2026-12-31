@file:Suppress("TooManyFunctions") // debt: 24 functions

package com.garfiec.librechat.feature.chat.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.WrapText
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveIconToggleButton
import com.garfiec.librechat.core.ui.platform.rememberClipboardWriter
import com.garfiec.librechat.core.ui.theme.SyntaxColors
import com.garfiec.librechat.core.ui.theme.chatColors
import com.garfiec.librechat.core.ui.theme.isSurfaceDark
import com.garfiec.librechat.core.ui.theme.themeShapes
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

@Composable
fun CodeBlock(
    code: String,
    language: String?,
    modifier: Modifier = Modifier,
    // In-conversation search: overlays yellow/orange match spans on the syntax
    // highlighting; when this block owns the focused occurrence, reports its
    // rect (in the code Text's coordinates) for precise scroll positioning.
    searchQuery: String? = null,
    searchFocusedOccurrence: Int = -1,
    onFocusedMatchPosition: ((LayoutCoordinates, Rect) -> Unit)? = null,
    // While streaming, [code] grows every flush and the highlight re-runs from scratch, so it is
    // computed off the main thread with the previous result retained.
    streaming: Boolean = false,
    /**
     * Wrap long lines to the block's width instead of scrolling sideways. Tool input and output
     * wrap, as web's `whitespace-pre-wrap break-words` does: a single long line (a file listing,
     * a JSON result) is otherwise read through a sideways scroll inside a vertically scrolling
     * chat, which on a phone reads as text running off the screen.
     */
    wrap: Boolean = false,
    /** A reply's fence the chat can run ([rememberCodeRunTarget]); null draws no Run button. */
    run: CodeRunTarget? = null,
) {
    val runHost = LocalCodeRunHost.current.takeIf { run != null }
    val clipboard = rememberClipboardWriter()
    var showCopied by remember { mutableStateOf(false) }
    var wrapped by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(showCopied) {
        if (showCopied) {
            delay(3000L)
            showCopied = false
        }
    }

    val languageLabel = language?.lowercase()
    val blockCd = if (languageLabel != null) {
        stringResource(Res.string.cd_code_block_language, languageLabel)
    } else {
        stringResource(Res.string.cd_code_block)
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(themeShapes().codeBlock)
            .background(chatColors().codeBody)
            .semantics {
                contentDescription = blockCd
            },
    ) {
        // Language header with copy button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(chatColors().codeHeader)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DisableSelection {
                Text(
                    text = languageLabel ?: stringResource(Res.string.label_code),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            if (run != null && runHost != null) RunCodeButton(run, runHost)
            if (!wrap) {
                AdaptiveIconToggleButton(checked = wrapped, onCheckedChange = { wrapped = it }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.WrapText,
                        contentDescription = stringResource(Res.string.cd_wrap_lines),
                        tint = if (wrapped) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // Inside a tool card whose content is still a preview, Copy would copy shortened text:
            // it waits (disabled, keeping its label) until the full part lands.
            val copyEnabled = !toolContentIsPreview()
            AdaptiveIconButton(
                onClick = {
                    clipboard.copy(code, "Code")
                    showCopied = true
                },
                enabled = copyEnabled,
                modifier = if (copyEnabled) Modifier else Modifier.alpha(DISABLED_ALPHA),
            ) {
                AnimatedContent(
                    targetState = showCopied,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "copy_button",
                ) { copied ->
                    Icon(
                        imageVector = if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                        contentDescription = stringResource(if (copied) Res.string.cd_copied else Res.string.cd_copy_code),
                        tint = if (copied) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }

        // Code content with syntax highlighting
        // Code reads from the left in every language.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (wrap || wrapped) Modifier else Modifier.horizontalScroll(rememberScrollState()))
                    .padding(12.dp),
            ) {
                val isDarkTheme = isSurfaceDark()
                val syntax = chatColors().syntax
                val highlightedCode = rememberHighlightedCode(
                    input = HighlightInput(code, language, searchQuery, searchFocusedOccurrence, isDarkTheme, syntax),
                    streaming = streaming,
                )
                val focusedRange = remember(code, searchQuery, searchFocusedOccurrence) {
                    if (searchQuery.isNullOrBlank()) {
                        null
                    } else {
                        findOccurrenceRange(code, searchQuery, searchFocusedOccurrence)
                    }
                }
                var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
                Text(
                    text = highlightedCode,
                    style = codeTextStyle().copy(textDirection = TextDirection.Ltr),
                    color = syntax.text,
                    onTextLayout = { layoutResult = it },
                    modifier = Modifier.reportFocusedMatchPosition(layoutResult, focusedRange, onFocusedMatchPosition),
                )
            }
        }
        if (run != null && runHost != null) CodeRunOutput(run, runHost)
    }
}

private data class HighlightInput(
    val code: String,
    val language: String?,
    val searchQuery: String?,
    val searchFocusedOccurrence: Int,
    val isDarkTheme: Boolean,
    val syntax: SyntaxColors,
)

private fun highlight(input: HighlightInput): AnnotatedString {
    val syntax = highlightSyntax(input.code, input.language?.lowercase(), SyntaxPalette(input.syntax))
    return if (input.searchQuery.isNullOrBlank()) {
        syntax
    } else {
        addSearchSpans(syntax, input.searchQuery, input.searchFocusedOccurrence, input.isDarkTheme)
    }
}

/**
 * Highlights [input]. While [streaming], the compute runs off the main thread with the previous
 * result retained (and the first input highlighted synchronously) so the code never blanks.
 */
@Composable
private fun rememberHighlightedCode(
    input: HighlightInput,
    streaming: Boolean,
): AnnotatedString {
    if (!streaming) {
        return remember(input) { highlight(input) }
    }

    val latestInput by rememberUpdatedState(input)
    val initialInput = remember { input }
    var highlighted by remember { mutableStateOf(highlight(initialInput)) }

    LaunchedEffect(Unit) {
        collectDerived(
            inputs = snapshotFlow { latestInput },
            alreadyDerived = initialInput,
            derive = ::highlight,
        ) { highlighted = it }
    }

    return highlighted
}

// --- Syntax highlighting engine ---

/**
 * Simple regex-based syntax highlighting. Colors keywords, strings, comments,
 * and numbers for common languages. Uses a priority-ordered token list so that
 * earlier matches (e.g. comments) take precedence over later ones (e.g. keywords).
 */
internal fun highlightSyntax(code: String, language: String?, palette: SyntaxPalette): AnnotatedString {
    val tokenRules = getTokenRules(language) ?: return AnnotatedString(code)
    return buildAnnotatedString {
        // Collect all matches, sort by position, resolve overlaps
        val tokens = mutableListOf<SyntaxToken>()
        for (rule in tokenRules) {
            rule.regex.findAll(code).forEach { match ->
                val range = if (rule.captureGroup > 0 && match.groups[rule.captureGroup] != null) {
                    match.groups[rule.captureGroup]!!.range
                } else {
                    match.range
                }
                tokens.add(
                    SyntaxToken(
                        start = range.first,
                        end = range.last + 1,
                        kind = rule.kind,
                        priority = rule.priority,
                    ),
                )
            }
        }

        // Sort by start position; for overlaps, prefer higher priority (lower number)
        tokens.sortWith(compareBy({ it.start }, { it.priority }))

        // Remove overlapping tokens (first one wins)
        val resolved = mutableListOf<SyntaxToken>()
        var lastEnd = 0
        for (token in tokens) {
            if (token.start >= lastEnd) {
                resolved.add(token)
                lastEnd = token.end
            }
        }

        // Build annotated string
        var pos = 0
        for (token in resolved) {
            if (token.start > pos) {
                append(code.substring(pos, token.start))
            }
            withStyle(palette.styleOf(token.kind)) {
                append(code.substring(token.start, token.end))
            }
            pos = token.end
        }
        if (pos < code.length) {
            append(code.substring(pos))
        }
    }
}

private data class SyntaxToken(
    val start: Int,
    val end: Int,
    val kind: TokenKind,
    val priority: Int,
)

private data class TokenRule(
    val regex: Regex,
    val kind: TokenKind,
    val priority: Int,
    val captureGroup: Int = 0,
)

private const val DISABLED_ALPHA = 0.38f

internal enum class TokenKind { COMMENT, STRING, KEYWORD, NUMBER, TYPE, FUNCTION, ANNOTATION, CONSTANT }

/** The highlighter's span style for each [TokenKind], in [colors]. */
internal class SyntaxPalette(colors: SyntaxColors) {
    private val styles: Map<TokenKind, SpanStyle> = TokenKind.entries.associateWith { kind ->
        SpanStyle(
            color = when (kind) {
                TokenKind.COMMENT -> colors.comment
                TokenKind.STRING -> colors.string
                TokenKind.KEYWORD -> colors.keyword
                TokenKind.NUMBER -> colors.number
                TokenKind.TYPE -> colors.type
                TokenKind.FUNCTION -> colors.function
                TokenKind.ANNOTATION -> colors.annotation
                TokenKind.CONSTANT -> colors.constant
            },
            fontStyle = if (kind == TokenKind.COMMENT) FontStyle.Italic else null,
        )
    }

    fun styleOf(kind: TokenKind): SpanStyle = styles.getValue(kind)
}

// Cache token rules per language to avoid recreating Regex objects on every code block render.
private val tokenRulesCache = mutableMapOf<String, List<TokenRule>>()

@Suppress("CyclomaticComplexMethod") // debt: complexity 36
private fun getTokenRules(language: String?): List<TokenRule>? {
    if (language == null || language == "markdown" || language == "md") return null
    val key = when (language) {
        "kt" -> "kotlin"
        "py" -> "python"
        "js" -> "javascript"
        "ts" -> "typescript"
        "sh", "shell", "zsh" -> "bash"
        "html" -> "xml"
        "golang" -> "go"
        "rs" -> "rust"
        "cpp", "c++", "h", "hpp" -> "c"
        "rb" -> "ruby"
        "yml" -> "yaml"
        "docker" -> "dockerfile"
        else -> language
    }
    return tokenRulesCache.getOrPut(key) {
        when (key) {
            "kotlin" -> kotlinRules()
            "java" -> javaRules()
            "python" -> pythonRules()
            "javascript" -> jsRules()
            "typescript" -> tsRules()
            "json" -> jsonRules()
            "bash" -> bashRules()
            "xml" -> xmlRules()
            "css" -> cssRules()
            "sql" -> sqlRules()
            "go" -> goRules()
            "rust" -> rustRules()
            "c" -> cRules()
            "swift" -> swiftRules()
            "ruby" -> rubyRules()
            "yaml" -> yamlRules()
            "toml" -> tomlRules()
            "dockerfile" -> dockerRules()
            else -> genericRules()
        }
    }
}

// --- Language rule sets ---

// Quoted strings with escapes. A repeated group, here and in every rule, must stay possessive (`*+`):
// Kotlin/Native's regex engine recurses once per repetition of a greedy group, so a long string
// overflows the thread stack on iOS.
private const val DOUBLE_QUOTED = "\"(?:[^\"\\\\]|\\\\.)*+\""
private const val SINGLE_QUOTED = "'(?:[^'\\\\]|\\\\.)*+'"

// Not `\s`, which crosses line breaks: every line of a run of blank ones would scan the rest of the run.
private const val INDENTED_KEY = "^[ \\t]*[\\w.-]+"

private fun kotlinRules(): List<TokenRule> {
    val keywords = "val|var|fun|class|object|interface|enum|sealed|data|annotation|companion|" +
        "if|else|when|for|while|do|return|break|continue|throw|try|catch|finally|" +
        "import|package|is|as|in|out|by|init|constructor|super|this|null|true|false|" +
        "private|protected|internal|public|open|abstract|override|final|suspend|inline|" +
        "crossinline|noinline|reified|typealias|lateinit|const|vararg|operator|infix|tailrec"
    return listOf(
        TokenRule(Regex("//.*"), TokenKind.COMMENT, 0),
        TokenRule(Regex("/\\*[\\s\\S]*?\\*/"), TokenKind.COMMENT, 0),
        TokenRule(Regex("\"\"\"[\\s\\S]*?\"\"\""), TokenKind.STRING, 1),
        TokenRule(Regex(DOUBLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex("'(?:[^'\\\\]|\\\\.)'"), TokenKind.STRING, 1),
        TokenRule(Regex("@\\w+"), TokenKind.ANNOTATION, 2),
        TokenRule(Regex("\\b($keywords)\\b"), TokenKind.KEYWORD, 3),
        TokenRule(Regex("\\b[A-Z][A-Za-z0-9_]*\\b"), TokenKind.TYPE, 4),
        TokenRule(Regex("\\b\\d+\\.?\\d*[fFLl]?\\b"), TokenKind.NUMBER, 5),
        TokenRule(Regex("\\b(\\w+)\\s*\\("), TokenKind.FUNCTION, 6, captureGroup = 1),
    )
}

private fun javaRules(): List<TokenRule> {
    val keywords = "public|private|protected|static|final|abstract|synchronized|volatile|" +
        "transient|native|strictfp|class|interface|enum|extends|implements|" +
        "if|else|for|while|do|switch|case|default|break|continue|return|throw|" +
        "try|catch|finally|new|instanceof|import|package|this|super|void|" +
        "boolean|byte|char|short|int|long|float|double|null|true|false"
    return listOf(
        TokenRule(Regex("//.*"), TokenKind.COMMENT, 0),
        TokenRule(Regex("/\\*[\\s\\S]*?\\*/"), TokenKind.COMMENT, 0),
        TokenRule(Regex(DOUBLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex("'(?:[^'\\\\]|\\\\.)'"), TokenKind.STRING, 1),
        TokenRule(Regex("@\\w+"), TokenKind.ANNOTATION, 2),
        TokenRule(Regex("\\b($keywords)\\b"), TokenKind.KEYWORD, 3),
        TokenRule(Regex("\\b[A-Z][A-Za-z0-9_]*\\b"), TokenKind.TYPE, 4),
        TokenRule(Regex("\\b\\d+\\.?\\d*[fFdDlL]?\\b"), TokenKind.NUMBER, 5),
        TokenRule(Regex("\\b(\\w+)\\s*\\("), TokenKind.FUNCTION, 6, captureGroup = 1),
    )
}

private fun pythonRules(): List<TokenRule> {
    val keywords = "def|class|if|elif|else|for|while|return|yield|break|continue|pass|" +
        "import|from|as|try|except|finally|raise|with|lambda|and|or|not|is|in|" +
        "True|False|None|del|global|nonlocal|assert|async|await"
    return listOf(
        TokenRule(Regex("#.*"), TokenKind.COMMENT, 0),
        TokenRule(Regex("\"\"\"[\\s\\S]*?\"\"\""), TokenKind.STRING, 1),
        TokenRule(Regex("'''[\\s\\S]*?'''"), TokenKind.STRING, 1),
        TokenRule(Regex(DOUBLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex(SINGLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex("@\\w+"), TokenKind.ANNOTATION, 2),
        TokenRule(Regex("\\b($keywords)\\b"), TokenKind.KEYWORD, 3),
        TokenRule(Regex("\\b[A-Z][A-Za-z0-9_]*\\b"), TokenKind.TYPE, 4),
        TokenRule(Regex("\\b\\d+\\.?\\d*[jJ]?\\b"), TokenKind.NUMBER, 5),
        TokenRule(Regex("\\b(\\w+)\\s*\\("), TokenKind.FUNCTION, 6, captureGroup = 1),
    )
}

private fun jsRules(): List<TokenRule> {
    val keywords = "var|let|const|function|return|if|else|for|while|do|switch|case|default|" +
        "break|continue|throw|try|catch|finally|new|delete|typeof|instanceof|in|of|" +
        "class|extends|super|import|export|from|as|default|async|await|yield|" +
        "this|null|undefined|true|false|void|static|get|set"
    return listOf(
        TokenRule(Regex("//.*"), TokenKind.COMMENT, 0),
        TokenRule(Regex("/\\*[\\s\\S]*?\\*/"), TokenKind.COMMENT, 0),
        TokenRule(Regex("`[\\s\\S]*?`"), TokenKind.STRING, 1),
        TokenRule(Regex(DOUBLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex(SINGLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex("\\b($keywords)\\b"), TokenKind.KEYWORD, 3),
        TokenRule(Regex("\\b[A-Z][A-Za-z0-9_]*\\b"), TokenKind.TYPE, 4),
        TokenRule(Regex("\\b\\d+\\.?\\d*\\b"), TokenKind.NUMBER, 5),
        TokenRule(Regex("\\b(\\w+)\\s*\\("), TokenKind.FUNCTION, 6, captureGroup = 1),
    )
}

private fun tsRules(): List<TokenRule> {
    val keywords = "var|let|const|function|return|if|else|for|while|do|switch|case|default|" +
        "break|continue|throw|try|catch|finally|new|delete|typeof|instanceof|in|of|" +
        "class|extends|super|import|export|from|as|default|async|await|yield|" +
        "this|null|undefined|true|false|void|static|get|set|" +
        "type|interface|enum|implements|namespace|declare|abstract|readonly|keyof|" +
        "infer|never|unknown|any|string|number|boolean|symbol|bigint"
    return listOf(
        TokenRule(Regex("//.*"), TokenKind.COMMENT, 0),
        TokenRule(Regex("/\\*[\\s\\S]*?\\*/"), TokenKind.COMMENT, 0),
        TokenRule(Regex("`[\\s\\S]*?`"), TokenKind.STRING, 1),
        TokenRule(Regex(DOUBLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex(SINGLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex("@\\w+"), TokenKind.ANNOTATION, 2),
        TokenRule(Regex("\\b($keywords)\\b"), TokenKind.KEYWORD, 3),
        TokenRule(Regex("\\b[A-Z][A-Za-z0-9_]*\\b"), TokenKind.TYPE, 4),
        TokenRule(Regex("\\b\\d+\\.?\\d*\\b"), TokenKind.NUMBER, 5),
        TokenRule(Regex("\\b(\\w+)\\s*\\("), TokenKind.FUNCTION, 6, captureGroup = 1),
    )
}

private fun jsonRules(): List<TokenRule> {
    return listOf(
        TokenRule(Regex("$DOUBLE_QUOTED\\s*:"), TokenKind.CONSTANT, 1), // keys
        // String values: only the string is the token, since the key's token already ends past the colon.
        TokenRule(Regex(":\\s*($DOUBLE_QUOTED)"), TokenKind.STRING, 2, captureGroup = 1),
        TokenRule(Regex("\\b(true|false|null)\\b"), TokenKind.KEYWORD, 3),
        TokenRule(Regex("-?\\b\\d+\\.?\\d*([eE][+-]?\\d+)?\\b"), TokenKind.NUMBER, 4),
    )
}

private fun bashRules(): List<TokenRule> {
    val keywords = "if|then|else|elif|fi|for|while|do|done|case|esac|function|return|" +
        "in|select|until|local|export|source|alias|unalias|set|unset|declare|" +
        "readonly|shift|exit|echo|printf|read|cd|pwd|ls|cp|mv|rm|mkdir|chmod|" +
        "chown|grep|sed|awk|find|sort|cat|head|tail|wc|cut|tr|xargs"
    return listOf(
        TokenRule(Regex("#.*"), TokenKind.COMMENT, 0),
        TokenRule(Regex(DOUBLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex("'[^']*'"), TokenKind.STRING, 1),
        TokenRule(Regex("\\$\\{?\\w+\\}?"), TokenKind.CONSTANT, 2),
        TokenRule(Regex("\\b($keywords)\\b"), TokenKind.KEYWORD, 3),
        TokenRule(Regex("\\b\\d+\\b"), TokenKind.NUMBER, 5),
    )
}

private fun xmlRules(): List<TokenRule> {
    return listOf(
        TokenRule(Regex("<!--[\\s\\S]*?-->"), TokenKind.COMMENT, 0),
        TokenRule(Regex("\"[^\"]*\""), TokenKind.STRING, 1),
        TokenRule(Regex("'[^']*'"), TokenKind.STRING, 1),
        TokenRule(Regex("</?\\w[\\w.-]*"), TokenKind.KEYWORD, 2),
        TokenRule(Regex("/?>"), TokenKind.KEYWORD, 2),
        TokenRule(Regex("\\b\\w+(?==)"), TokenKind.TYPE, 3),
    )
}

private fun cssRules(): List<TokenRule> {
    return listOf(
        TokenRule(Regex("/\\*[\\s\\S]*?\\*/"), TokenKind.COMMENT, 0),
        TokenRule(Regex(DOUBLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex(SINGLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex("#[0-9a-fA-F]{3,8}\\b"), TokenKind.NUMBER, 2),
        TokenRule(Regex("\\b\\d+\\.?\\d*(px|em|rem|vh|vw|%|s|ms)?\\b"), TokenKind.NUMBER, 2),
        TokenRule(Regex("[.#][\\w-]+"), TokenKind.TYPE, 3),
        TokenRule(Regex("@\\w+"), TokenKind.ANNOTATION, 3),
        // Start only at the head of a run: unanchored, every position in a long run rescans it.
        TokenRule(Regex("(?<![\\w-])[\\w-]+(?=\\s*:)"), TokenKind.CONSTANT, 4),
    )
}

private fun sqlRules(): List<TokenRule> {
    val keywords = "SELECT|FROM|WHERE|INSERT|INTO|VALUES|UPDATE|SET|DELETE|CREATE|DROP|" +
        "ALTER|TABLE|INDEX|VIEW|JOIN|INNER|LEFT|RIGHT|OUTER|ON|AND|OR|NOT|IN|" +
        "BETWEEN|LIKE|IS|NULL|AS|ORDER|BY|GROUP|HAVING|LIMIT|OFFSET|UNION|ALL|" +
        "DISTINCT|EXISTS|CASE|WHEN|THEN|ELSE|END|BEGIN|COMMIT|ROLLBACK|PRIMARY|" +
        "KEY|FOREIGN|REFERENCES|CONSTRAINT|DEFAULT|CHECK|UNIQUE|AUTO_INCREMENT"
    return listOf(
        TokenRule(Regex("--.*"), TokenKind.COMMENT, 0),
        TokenRule(Regex("/\\*[\\s\\S]*?\\*/"), TokenKind.COMMENT, 0),
        TokenRule(Regex(SINGLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex("\\b($keywords)\\b", RegexOption.IGNORE_CASE), TokenKind.KEYWORD, 3),
        TokenRule(Regex("\\b\\d+\\.?\\d*\\b"), TokenKind.NUMBER, 5),
    )
}

private fun goRules(): List<TokenRule> {
    val keywords = "break|case|chan|const|continue|default|defer|else|fallthrough|for|func|" +
        "go|goto|if|import|interface|map|package|range|return|select|struct|switch|" +
        "type|var|true|false|nil|iota"
    return listOf(
        TokenRule(Regex("//.*"), TokenKind.COMMENT, 0),
        TokenRule(Regex("/\\*[\\s\\S]*?\\*/"), TokenKind.COMMENT, 0),
        TokenRule(Regex("`[\\s\\S]*?`"), TokenKind.STRING, 1),
        TokenRule(Regex(DOUBLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex(SINGLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex("\\b($keywords)\\b"), TokenKind.KEYWORD, 3),
        TokenRule(Regex("\\b[A-Z][A-Za-z0-9_]*\\b"), TokenKind.TYPE, 4),
        TokenRule(Regex("\\b\\d+\\.?\\d*\\b"), TokenKind.NUMBER, 5),
        TokenRule(Regex("\\b(\\w+)\\s*\\("), TokenKind.FUNCTION, 6, captureGroup = 1),
    )
}

private fun rustRules(): List<TokenRule> {
    val keywords = "as|async|await|break|const|continue|crate|dyn|else|enum|extern|false|" +
        "fn|for|if|impl|in|let|loop|match|mod|move|mut|pub|ref|return|self|Self|" +
        "static|struct|super|trait|true|type|unsafe|use|where|while|yield"
    return listOf(
        TokenRule(Regex("//.*"), TokenKind.COMMENT, 0),
        TokenRule(Regex("/\\*[\\s\\S]*?\\*/"), TokenKind.COMMENT, 0),
        TokenRule(Regex(DOUBLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex("'(?:[^'\\\\]|\\\\.)'"), TokenKind.STRING, 1),
        TokenRule(Regex("#\\[.*?]"), TokenKind.ANNOTATION, 2),
        TokenRule(Regex("\\b($keywords)\\b"), TokenKind.KEYWORD, 3),
        TokenRule(Regex("\\b[A-Z][A-Za-z0-9_]*\\b"), TokenKind.TYPE, 4),
        TokenRule(Regex("\\b\\d+\\.?\\d*(_\\d+)*+([fui]\\d+)?\\b"), TokenKind.NUMBER, 5),
        TokenRule(Regex("\\b(\\w+)\\s*[!(]"), TokenKind.FUNCTION, 6, captureGroup = 1),
    )
}

private fun cRules(): List<TokenRule> {
    val keywords = "auto|break|case|char|const|continue|default|do|double|else|enum|extern|" +
        "float|for|goto|if|int|long|register|return|short|signed|sizeof|static|" +
        "struct|switch|typedef|union|unsigned|void|volatile|while|" +
        "class|namespace|template|typename|virtual|override|public|private|protected|" +
        "try|catch|throw|new|delete|nullptr|true|false|this|using|include|define|" +
        "ifdef|ifndef|endif|pragma"
    return listOf(
        TokenRule(Regex("//.*"), TokenKind.COMMENT, 0),
        TokenRule(Regex("/\\*[\\s\\S]*?\\*/"), TokenKind.COMMENT, 0),
        TokenRule(Regex("#\\s*\\w+"), TokenKind.ANNOTATION, 1),
        TokenRule(Regex(DOUBLE_QUOTED), TokenKind.STRING, 2),
        TokenRule(Regex(SINGLE_QUOTED), TokenKind.STRING, 2),
        TokenRule(Regex("\\b($keywords)\\b"), TokenKind.KEYWORD, 3),
        TokenRule(Regex("\\b[A-Z][A-Za-z0-9_]*\\b"), TokenKind.TYPE, 4),
        TokenRule(Regex("\\b\\d+\\.?\\d*[fFlLuU]*\\b"), TokenKind.NUMBER, 5),
        TokenRule(Regex("\\b(\\w+)\\s*\\("), TokenKind.FUNCTION, 6, captureGroup = 1),
    )
}

private fun swiftRules(): List<TokenRule> {
    val keywords = "class|struct|enum|protocol|extension|func|var|let|if|else|guard|switch|" +
        "case|default|for|while|repeat|return|break|continue|throw|throws|rethrows|" +
        "try|catch|do|import|as|is|in|self|Self|super|init|deinit|nil|true|false|" +
        "public|private|internal|fileprivate|open|static|override|mutating|lazy|weak|" +
        "unowned|optional|required|convenience|final|where|typealias|associatedtype|" +
        "async|await|actor"
    return listOf(
        TokenRule(Regex("//.*"), TokenKind.COMMENT, 0),
        TokenRule(Regex("/\\*[\\s\\S]*?\\*/"), TokenKind.COMMENT, 0),
        TokenRule(Regex(DOUBLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex("@\\w+"), TokenKind.ANNOTATION, 2),
        TokenRule(Regex("\\b($keywords)\\b"), TokenKind.KEYWORD, 3),
        TokenRule(Regex("\\b[A-Z][A-Za-z0-9_]*\\b"), TokenKind.TYPE, 4),
        TokenRule(Regex("\\b\\d+\\.?\\d*\\b"), TokenKind.NUMBER, 5),
        TokenRule(Regex("\\b(\\w+)\\s*\\("), TokenKind.FUNCTION, 6, captureGroup = 1),
    )
}

private fun rubyRules(): List<TokenRule> {
    val keywords = "def|class|module|if|elsif|else|unless|case|when|while|until|for|do|" +
        "begin|end|rescue|ensure|raise|return|yield|break|next|redo|retry|" +
        "require|include|extend|attr_accessor|attr_reader|attr_writer|" +
        "self|super|nil|true|false|and|or|not|in|then|puts|print"
    return listOf(
        TokenRule(Regex("#.*"), TokenKind.COMMENT, 0),
        TokenRule(Regex(DOUBLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex(SINGLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex(":\\w+"), TokenKind.CONSTANT, 2), // symbols
        TokenRule(Regex("\\b($keywords)\\b"), TokenKind.KEYWORD, 3),
        TokenRule(Regex("\\b[A-Z][A-Za-z0-9_]*\\b"), TokenKind.TYPE, 4),
        TokenRule(Regex("\\b\\d+\\.?\\d*\\b"), TokenKind.NUMBER, 5),
    )
}

private fun yamlRules(): List<TokenRule> {
    return listOf(
        TokenRule(Regex("#.*"), TokenKind.COMMENT, 0),
        TokenRule(Regex(DOUBLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex(SINGLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex("\\b(true|false|yes|no|null|on|off)\\b", RegexOption.IGNORE_CASE), TokenKind.KEYWORD, 3),
        TokenRule(Regex("$INDENTED_KEY(?=[ \\t]*:)", RegexOption.MULTILINE), TokenKind.CONSTANT, 4),
        TokenRule(Regex("\\b\\d+\\.?\\d*\\b"), TokenKind.NUMBER, 5),
    )
}

private fun tomlRules(): List<TokenRule> {
    return listOf(
        TokenRule(Regex("#.*"), TokenKind.COMMENT, 0),
        TokenRule(Regex("\"\"\"[\\s\\S]*?\"\"\""), TokenKind.STRING, 1),
        TokenRule(Regex(DOUBLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex("'[^']*'"), TokenKind.STRING, 1),
        TokenRule(Regex("\\b(true|false)\\b"), TokenKind.KEYWORD, 3),
        TokenRule(Regex("\\[+[\\w.-]+]+"), TokenKind.TYPE, 4),
        TokenRule(Regex("$INDENTED_KEY(?=[ \\t]*=)", RegexOption.MULTILINE), TokenKind.CONSTANT, 4),
        TokenRule(Regex("\\b\\d+\\.?\\d*\\b"), TokenKind.NUMBER, 5),
    )
}

private fun dockerRules(): List<TokenRule> {
    val keywords = "FROM|RUN|CMD|LABEL|MAINTAINER|EXPOSE|ENV|ADD|COPY|ENTRYPOINT|VOLUME|" +
        "USER|WORKDIR|ARG|ONBUILD|STOPSIGNAL|HEALTHCHECK|SHELL|AS"
    return listOf(
        TokenRule(Regex("#.*"), TokenKind.COMMENT, 0),
        TokenRule(Regex(DOUBLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex("'[^']*'"), TokenKind.STRING, 1),
        TokenRule(Regex("\\b($keywords)\\b", RegexOption.IGNORE_CASE), TokenKind.KEYWORD, 3),
        TokenRule(Regex("\\$\\{?\\w+\\}?"), TokenKind.CONSTANT, 4),
    )
}

private fun genericRules(): List<TokenRule> {
    // Minimal highlighting for unknown languages: strings, comments, numbers
    return listOf(
        TokenRule(Regex("//.*"), TokenKind.COMMENT, 0),
        TokenRule(Regex("#.*"), TokenKind.COMMENT, 0),
        TokenRule(Regex("/\\*[\\s\\S]*?\\*/"), TokenKind.COMMENT, 0),
        TokenRule(Regex(DOUBLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex(SINGLE_QUOTED), TokenKind.STRING, 1),
        TokenRule(Regex("\\b\\d+\\.?\\d*\\b"), TokenKind.NUMBER, 5),
    )
}
