package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.model.media.ConversationFiles
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.attachment_fallback
import com.garfiec.librechat.feature.chat.resources.cd_file_link_actions
import com.mikepenz.markdown.annotator.annotatorSettings
import com.mikepenz.markdown.annotator.buildMarkdownAnnotatedString
import com.mikepenz.markdown.compose.components.MarkdownComponentModel
import com.mikepenz.markdown.compose.components.MarkdownComponents
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownText
import com.mikepenz.markdown.m3.elements.MarkdownCheckBox
import com.mikepenz.markdown.model.MarkdownAnnotator
import com.mikepenz.markdown.model.markdownAnnotator
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.findChildOfType
import org.intellij.markdown.ast.getTextInNode
import org.jetbrains.compose.resources.stringResource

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

/**
 * [ChatMarkdownComponents] whose paragraphs give a link to a run's file a long-press that opens its
 * Open in… / Save / Share sheet ([LocalOpenFileActions]). Built only for markdown that mentions a
 * sandbox path.
 */
internal val SandboxLinkMarkdownComponents: MarkdownComponents = markdownComponents(
    paragraph = { model -> SandboxLinkParagraph(model, model.typography.paragraph) },
    checkbox = { MarkdownCheckBox(it.content, it.node, it.typography.text) },
    image = MarkdownBlockImageComponent,
    inlineImage = MarkdownInlineImageComponent,
)

/**
 * A paragraph drawn as the library draws it. One that links a run's file isn't selectable, since a
 * selection would start under the same long-press; the message's Copy still copies it.
 */
@Composable
private fun SandboxLinkParagraph(model: MarkdownComponentModel, style: TextStyle) {
    val settings = annotatorSettings()
    val media = LocalMarkdownMedia.current
    val text = remember(model.content, model.node, style, settings) {
        buildAnnotatedString {
            pushStyle(style.toSpanStyle())
            buildMarkdownAnnotatedString(model.content, model.node, settings)
            pop()
        }
    }
    val files = remember(text, media) { linkedSandboxFiles(text, media) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val draw: @Composable (Modifier) -> Unit = { modifier ->
        MarkdownText(
            content = text,
            node = model.node,
            modifier = modifier,
            style = style,
            onTextLayout = { result, _ -> layout = result },
            sourceContent = model.content,
        )
    }
    if (files.isEmpty()) {
        draw(Modifier)
        return
    }
    val openActions by rememberUpdatedState(LocalOpenFileActions.current)
    val haptics = LocalHapticFeedback.current
    val fallbackName = stringResource(Res.string.attachment_fallback)
    val actionLabels = files.values.distinct().map { attachment ->
        attachment to stringResource(Res.string.cd_file_link_actions, fileDisplayName(attachment, fallbackName))
    }
    DisableSelection {
        draw(
            Modifier
                .pointerInput(text, files) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val attachment = layout?.let { linkAt(it, text, down.position.x, down.position.y) }
                            ?.let(files::get) ?: return@awaitEachGesture
                        if (!heldPastLongPress(down)) return@awaitEachGesture
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        openActions(attachment)
                        consumeUntilUp()
                    }
                }
                .semantics {
                    customActions = actionLabels.map { (attachment, label) ->
                        CustomAccessibilityAction(label) {
                            openActions(attachment)
                            true
                        }
                    }
                },
        )
    }
}

/** Each link in [text] that names a file the run produced, by its URL. */
private fun linkedSandboxFiles(text: AnnotatedString, media: MarkdownMedia): Map<String, Attachment> =
    text.getLinkAnnotations(0, text.length)
        .mapNotNull { range ->
            val url = (range.item as? LinkAnnotation.Url)?.url ?: return@mapNotNull null
            media.sandboxLink(url)?.attachment?.let { url to it }
        }
        .toMap()

/** The URL of the link drawn under ([x], [y]), or null over plain text or past a line's end. */
private fun linkAt(layout: TextLayoutResult, text: AnnotatedString, x: Float, y: Float): String? {
    val line = layout.getLineForVerticalPosition(y)
    if (x < layout.getLineLeft(line) || x > layout.getLineRight(line)) return null
    val offset = layout.getOffsetForPosition(androidx.compose.ui.geometry.Offset(x, y))
    val at = offset.coerceAtMost(text.length - 1).coerceAtLeast(0)
    return text.getLinkAnnotations(at, at + 1).firstNotNullOfOrNull { (it.item as? LinkAnnotation.Url)?.url }
}
