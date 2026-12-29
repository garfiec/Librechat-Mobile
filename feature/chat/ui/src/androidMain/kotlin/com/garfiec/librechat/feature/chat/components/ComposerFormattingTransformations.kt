package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.delete
import androidx.compose.ui.text.SpanStyle
import com.garfiec.librechat.feature.chat.util.COMPOSER_BULLET
import com.garfiec.librechat.feature.chat.util.ComposerEdit
import com.garfiec.librechat.feature.chat.util.ComposerFormatting
import com.garfiec.librechat.feature.chat.util.ComposerStyle
import com.garfiec.librechat.feature.chat.util.isInCodeBlock
import com.garfiec.librechat.feature.chat.util.keepComposerFormatting
import com.garfiec.librechat.feature.chat.util.pasteComposerMarkdown

/** Draws a draft's markdown as formatted text: styles added, markers hidden, list dashes as bullets. */
internal fun TextFieldBuffer.showFormatting(styles: Map<ComposerStyle, SpanStyle>) {
    val formatting = ComposerFormatting(asCharSequence().toString())
    formatting.spans.forEach { span ->
        styles[span.style]?.let { addStyle(it, span.contentStart, span.contentEnd) }
    }
    formatting.bullets.forEach { replace(it, it + 1, COMPOSER_BULLET.toString()) }
    formatting.hidden.asReversed().forEach { (from, until) -> delete(from, until) }
}

/** Puts a formatted clip's markdown in place of its plain text, and applies [keepComposerFormatting]. */
@OptIn(ExperimentalFoundationApi::class)
internal class KeepFormattingTransformation(private val paste: FormattedPaste) : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        if (changes.changeCount == 0) return
        val before = originalText.toString()
        val after = asCharSequence().toString()
        val markdown = paste.take()?.takeUnless { isInCodeBlock(before, originalSelection.min) }
        val edit = if (markdown != null) {
            pasteComposerMarkdown(before, originalSelection.min, originalSelection.max, markdown)
        } else {
            val start = (0 until changes.changeCount).minOf { changes.getOriginalRange(it).min }
            val end = (0 until changes.changeCount).maxOf { changes.getOriginalRange(it).max }
            val inserted = after.substring(start, after.length - (before.length - end))
            val selected = originalSelection
            // A keyboard deletes a selection together with "nothing before the caret", and Compose looks
            // that nothing up among the markers of the old text: it takes letters after the selection too.
            if (inserted.isEmpty() && !selected.collapsed && start <= selected.min && end >= selected.max) {
                keepComposerFormatting(before, selected.min, selected.max, "", selected = true)
                    ?: ComposerEdit(before.removeRange(selected.min, selected.max), selected.min)
            } else {
                keepComposerFormatting(before, start, end, inserted, selected = !selected.collapsed) ?: return
            }
        }
        if (edit.text != after) {
            val same = edit.text.commonPrefixWith(after).length
            val sameAfter = edit.text.substring(same).commonSuffixWith(after.substring(same)).length
            replace(same, after.length - sameAfter, edit.text.substring(same, edit.text.length - sameAfter))
        }
        placeCursorBeforeCharAt(edit.caret)
    }
}
