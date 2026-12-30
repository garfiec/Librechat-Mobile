package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.garfiec.librechat.core.ui.theme.chatColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun codeTextStyle(): TextStyle = MaterialTheme.typography.bodyMedium.copy(
    fontFamily = FontFamily.Monospace,
    fontSize = 13.sp,
    lineHeight = 20.sp,
)

/**
 * A whole file with its line numbers, scrolled both ways. Only the rows on screen are laid out. The
 * colours of [language] come once they are worked out.
 */
@Composable
fun CodeView(rows: CodeRows, language: String?, modifier: Modifier = Modifier) {
    val syntax = chatColors().syntax
    var coloured by remember(rows, language) { mutableStateOf<List<AnnotatedString>?>(null) }
    LaunchedEffect(rows, language, syntax) {
        if (language != null) coloured = withContext(Dispatchers.Default) { highlightRows(rows, language, SyntaxPalette(syntax)) }
    }
    val style = codeTextStyle().copy(textDirection = TextDirection.Ltr)
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val character = remember(measurer, style, density) {
        with(density) { (measurer.measure(MEASURED, style).size.width.toFloat() / MEASURED.length).toDp() }
    }
    val numbers = character * rows.lineCount.toString().length
    // Code reads from the left in every language.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier.background(chatColors().codeBody)) {
            val width = (numbers + NUMBER_GAP + character * rows.columns + SIDE * 2).coerceAtLeast(maxWidth)
            Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
                // As wide as the widest row, so that the width stays the same while rows come and go.
                LazyColumn(Modifier.width(width).fillMaxHeight(), contentPadding = PaddingValues(horizontal = SIDE, vertical = 12.dp)) {
                    items(rows.size) { row ->
                        Row(Modifier.semantics(mergeDescendants = true) {}) {
                            Text(
                                text = rows.number(row)?.toString().orEmpty(),
                                style = style.copy(textAlign = TextAlign.End),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                softWrap = false,
                                maxLines = 1,
                                modifier = Modifier.alignByBaseline().padding(end = NUMBER_GAP).width(numbers),
                            )
                            Text(
                                text = coloured?.get(row) ?: remember(rows, row) { AnnotatedString(rows[row]) },
                                style = style,
                                color = syntax.text,
                                softWrap = false,
                                maxLines = 1,
                                modifier = Modifier.alignByBaseline(),
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val MEASURED = "0000000000"
private val SIDE = 12.dp
private val NUMBER_GAP = 16.dp
