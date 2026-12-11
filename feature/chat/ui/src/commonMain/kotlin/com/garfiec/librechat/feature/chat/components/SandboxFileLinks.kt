package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.UriHandler
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.model.media.ConversationFiles
import com.mikepenz.markdown.model.MarkdownAnnotator
import com.mikepenz.markdown.model.markdownAnnotator
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.findChildOfType
import org.intellij.markdown.ast.getTextInNode

/** The files the displayed branch's turns produced, for links to an earlier turn's file. */
val LocalConversationFiles = compositionLocalOf { ConversationFiles.EMPTY }

/**
 * Hands a generated file to the system viewer (Android `ACTION_VIEW`, iOS Quick Look). Null outside
 * the chat screen, where a sandbox link opens the file-actions sheet instead.
 */
val LocalOpenFileInViewer = staticCompositionLocalOf<((Attachment) -> Unit)?> { null }

/**
 * Opens a link to a sandbox file (`/mnt/data/…`, `sandbox:/mnt/data/…`) as the file the run produced;
 * every other link goes to [outer]. A sandbox link naming nothing opens nothing: it renders as plain
 * text ([sandboxLinkAnnotator]).
 */
internal class SandboxLinkUriHandler(
    private val outer: UriHandler,
    private val media: MarkdownMedia,
    private val open: (Attachment) -> Unit,
) : UriHandler {
    override fun openUri(uri: String) {
        val link = media.sandboxLink(uri) ?: return outer.openUri(uri)
        link.attachment?.let(open)
    }
}

/**
 * [base] plus web's rule for a sandbox link that names no file: its text, not a link that goes
 * nowhere. Built only for markdown that mentions a sandbox path.
 */
internal fun sandboxLinkAnnotator(base: MarkdownAnnotator, media: MarkdownMedia): MarkdownAnnotator =
    markdownAnnotator { content, child ->
        val destination = if (child.type == MarkdownElementTypes.INLINE_LINK) {
            child.findChildOfType(MarkdownElementTypes.LINK_DESTINATION)?.getTextInNode(content)?.toString()
        } else {
            null
        }
        val link = destination?.let(media::sandboxLink)
        if (link != null && link.attachment == null) {
            val label = child.findChildOfType(MarkdownElementTypes.LINK_TEXT)?.getTextInNode(content)?.toString()
            append(label.orEmpty().removePrefix("[").removeSuffix("]"))
            true
        } else {
            base.annotate?.invoke(this, content, child) ?: false
        }
    }
