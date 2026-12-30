package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.VerbatimKeyboardOptions
import com.garfiec.librechat.core.ui.components.asTypedTransformation
import com.garfiec.librechat.core.ui.theme.chatColors
import com.garfiec.librechat.feature.chat.library.LibraryEditorMark
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/**
 * Edits [field] as plain text, with line numbers, and long lines scrolled sideways. The line of [mark]
 * is shown as wrong, and brought on screen when it is set. The whole text is laid out on every change:
 * see [MAX_EDITED_BYTES].
 */
@Composable
internal fun CodeEditor(
    field: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    mark: LibraryEditorMark? = null,
    readOnly: Boolean = false,
) {
    val scroll = rememberScrollState()
    val markedLine = mark?.line
    var read by remember(field) { mutableStateOf<() -> TextLayoutResult?>({ null }) }
    val lines by remember(field) { derivedStateOf { read()?.let(::EditorLines) } }
    val style = codeTextStyle().copy(color = MaterialTheme.colorScheme.onSurface, textDirection = TextDirection.Ltr)
    val character = rememberCharacterWidth(style)
    val digits by remember(field) { derivedStateOf { (lines?.count ?: 1).toString().length } }
    val numbers = character * digits + NUMBER_GAP
    val numberStyle = style.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val markedStyle = style.copy(color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
    val markedColor = MaterialTheme.colorScheme.errorContainer
    val measurer = rememberTextMeasurer(cacheSize = CACHED_NUMBERS)
    val currentLines by rememberUpdatedState(lines)
    LaunchedEffect(field, mark) {
        if (markedLine == null) return@LaunchedEffect
        val shown = snapshotFlow { currentLines }.filterNotNull().first()
        scroll.animateScrollTo((shown.top(markedLine) - scroll.viewportSize / 3).toInt().coerceAtLeast(0))
    }
    // Code reads from the left in every language.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(
            modifier.background(chatColors().codeBody).clipToBounds().drawBehind {
                val shown = lines ?: return@drawBehind
                val mark = markedLine?.takeIf { it <= shown.count } ?: return@drawBehind
                val top = shown.top(mark)
                drawRect(markedColor, Offset(0f, top - scroll.value), Size(size.width, shown.bottom(mark) - top))
            },
        ) {
            val textWidth = maxWidth - numbers - SIDE
            Row(Modifier.fillMaxSize()) {
                Box(
                    Modifier.width(SIDE + numbers).fillMaxHeight().drawBehind {
                        lines?.forEachVisible(scroll) { number, baseline ->
                            val isMarked = number == markedLine
                            val text = measurer.measure(number.toString(), if (isMarked) markedStyle else numberStyle)
                            drawNumber(text, baseline)
                        }
                    },
                )
                Box(Modifier.width(textWidth).fillMaxHeight().horizontalScroll(rememberScrollState())) {
                    VerbatimKeyboard {
                        BasicTextField(
                            state = field,
                            // A line past the most a layout can measure goes on below instead of sideways.
                            modifier = Modifier.widthIn(min = textWidth, max = character * MAX_COLUMNS)
                                .fillMaxHeight()
                                .semantics { contentDescription = label },
                            readOnly = readOnly,
                            inputTransformation = VerbatimKeyboardOptions.asTypedTransformation(),
                            textStyle = style,
                            keyboardOptions = VerbatimKeyboardOptions,
                            onTextLayout = { read = it },
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            scrollState = scroll,
                        )
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawNumber(text: TextLayoutResult, baseline: Float) =
    drawText(text, topLeft = Offset(size.width - NUMBER_GAP.toPx() - text.size.width, baseline - text.firstBaseline))

@Composable
private fun rememberCharacterWidth(style: TextStyle) = rememberTextMeasurer().let { measurer ->
    val density = LocalDensity.current
    remember(measurer, style, density) { with(density) { (measurer.measure("0".repeat(10), style).size.width / 10f).toDp() } }
}

/** Where the file's lines are in [layout], in which a very long one takes several rows. */
private class EditorLines(private val layout: TextLayoutResult) {
    private val starts: IntArray = layout.layoutInput.text.text.let { text ->
        val found = IntArray(text.count { it == '\n' } + 1)
        var line = 0
        text.forEachIndexed { index, char -> if (char == '\n') found[++line] = index + 1 }
        found
    }
    val count: Int get() = starts.size

    fun top(line: Int): Float = layout.getLineTop(layout.getLineForOffset(starts[(line - 1).coerceIn(starts.indices)]))
    fun bottom(line: Int): Float = if (line < count) top(line + 1) else layout.size.height.toFloat()

    inline fun forEachVisible(scroll: ScrollState, draw: (number: Int, baseline: Float) -> Unit) {
        val first = layout.getLineForVerticalPosition(scroll.value.toFloat())
        var line = starts.asList().binarySearch(layout.getLineStart(first)).let { if (it < 0) -it - 2 else it }
        while (line < starts.size) {
            val row = layout.getLineForOffset(starts[line])
            if (layout.getLineTop(row) - scroll.value > scroll.viewportSize) return
            draw(line + 1, layout.getLineBaseline(row) - scroll.value)
            line++
        }
    }
}

/**
 * The largest file [CodeEditor] takes. Each keystroke lays the whole text out again, which grows with
 * its size: on a desktop processor 15 ms (Android) and 40 to 55 ms (Skia, iOS) at this size, 300 ms
 * and more at 1 MiB, where typing stalls.
 */
const val MAX_EDITED_BYTES = 128 * 1024

private val SIDE = 16.dp
private val NUMBER_GAP = 16.dp
private const val MAX_COLUMNS = 4000
private const val CACHED_NUMBERS = 128
