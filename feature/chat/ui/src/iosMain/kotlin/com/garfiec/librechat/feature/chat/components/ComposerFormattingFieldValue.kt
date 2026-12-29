package com.garfiec.librechat.feature.chat.components

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import com.garfiec.librechat.feature.chat.util.COMPOSER_BULLET
import com.garfiec.librechat.feature.chat.util.ComposerEdit
import com.garfiec.librechat.feature.chat.util.ComposerFormatting
import com.garfiec.librechat.feature.chat.util.ComposerStyle
import com.garfiec.librechat.feature.chat.util.isInCodeBlock
import com.garfiec.librechat.feature.chat.util.keepComposerFormatting
import com.garfiec.librechat.feature.chat.util.pasteComposerMarkdown

/** Draws a draft's markdown as formatted text: styles added, markers hidden, list dashes as bullets. */
internal fun withFormattingShown(text: AnnotatedString, styles: Map<ComposerStyle, SpanStyle>): TransformedText {
    val formatting = ComposerFormatting(text.text)
    if (formatting.spans.isEmpty() && formatting.bullets.isEmpty()) return TransformedText(text, OffsetMapping.Identity)
    val styled = AnnotatedString.Builder(text).apply {
        formatting.spans.forEach { span -> styles[span.style]?.let { addStyle(it, span.contentStart, span.contentEnd) } }
    }.toAnnotatedString()
    val replaced = formatting.hidden.map { Triple(it.first, it.second, "") } +
        formatting.bullets.map { Triple(it, it + 1, COMPOSER_BULLET.toString()) }
    val shown = buildAnnotatedString {
        var at = 0
        replaced.sortedBy { it.first }.forEach { (from, until, with) ->
            append(styled.subSequence(at, from))
            append(with)
            at = until
        }
        append(styled.subSequence(at, styled.length))
    }
    val offsets = object : OffsetMapping {
        override fun originalToTransformed(offset: Int): Int = formatting.toVisible(offset)
        override fun transformedToOriginal(offset: Int): Int = formatting.toDraft(offset)
    }
    return TransformedText(shown, offsets)
}

/** [new], with a formatted clip's markdown in place of its plain text and [old]'s formatting kept. */
internal fun keepFormatting(old: TextFieldValue, new: TextFieldValue, paste: FormattedPaste): TextFieldValue {
    if (new.text == old.text) return new
    val markdown = paste.take()?.takeUnless { isInCodeBlock(old.text, old.selection.min) }
    val edit = if (markdown == null) {
        val isCaret = !ComposerFormatting(old.text).showsAny(old.selection.min, old.selection.max)
        val backspace = isCaret && new.selection.max < old.selection.max
        keepComposerFormatting(old.text, new.text, new.selection.max, backspace)
    } else {
        pasteComposerMarkdown(old.text, old.selection.min, old.selection.max, markdown)
    }
    // An edit that needs nothing keeps the keyboard's own composition.
    if (edit == null || edit.text == new.text) return new
    return TextFieldValue(edit.text, TextRange(edit.caret), new.compositionMovedTo(edit))
}

/** The text a Japanese or Chinese keyboard is still composing, where [edit] put it; null when it isn't there. */
private fun TextFieldValue.compositionMovedTo(edit: ComposerEdit): TextRange? {
    val composing = composition?.takeIf { it.max == selection.max } ?: return null
    val start = edit.caret - composing.length
    val same = start >= 0 && edit.text.regionMatches(start, text, composing.min, composing.length)
    return if (same) TextRange(start, edit.caret) else null
}
