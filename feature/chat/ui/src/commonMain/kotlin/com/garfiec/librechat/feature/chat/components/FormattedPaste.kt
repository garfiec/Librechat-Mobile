package com.garfiec.librechat.feature.chat.components

import androidx.compose.ui.text.TextRange
import com.garfiec.librechat.feature.chat.util.ComposerFormatting
import com.garfiec.librechat.feature.chat.util.ComposerSelection

/**
 * Carries a formatted clip's markdown from where a paste is received to the text field, which only
 * ever inserts the clip's plain text. The insert follows within the same main-thread turn, so
 * whoever calls [offer] calls [clear] on the next one: text typed later must not be taken for it.
 */
class FormattedPaste {
    private var read: (() -> String?)? = null
    private var selection: Pair<String, TextRange>? = null
    private var copied: Pair<String, TextRange>? = null

    /** [read] runs only if a paste does follow: iOS may ask the user before a clip's content is read. */
    fun offer(read: () -> String?) {
        this.read = read
    }

    fun take(): String? = read?.also { read = null }?.invoke()

    fun clear() {
        read = null
    }

    /** Keeps the field's last selection: a copy or cut collapses it before the clipboard changes. */
    fun selected(draft: String, range: TextRange) {
        if (range.collapsed) return
        if (ComposerFormatting(draft).showsAny(range.min, range.max)) selection = draft to range
    }

    fun lastSelection(): ComposerSelection? = selection?.part()

    /** The clipboard changed, maybe by a copy of the last selection; [copiedMarkdown] tells. */
    fun clipboardChanged() {
        copied = selection
    }

    /** The markdown of the composer's own text that was copied as [shown]; null for any other clip. */
    fun copiedMarkdown(shown: String): String? =
        copied?.part()?.takeIf { it.shown == shown && it.markdown != shown }?.markdown

    private fun Pair<String, TextRange>.part() = ComposerFormatting(first).selection(second.min, second.max)
}
