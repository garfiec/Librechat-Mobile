package com.garfiec.librechat.feature.chat.components

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import com.garfiec.librechat.feature.chat.util.htmlToMarkdown
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSAttributedString
import platform.Foundation.NSData
import platform.Foundation.NSMakeRange
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.length
import platform.UIKit.NSDocumentTypeDocumentAttribute
import platform.UIKit.NSHTMLTextDocumentType
import platform.UIKit.NSRTFTextDocumentType
import platform.UIKit.UIPasteboard
import platform.UIKit.create
import platform.UIKit.dataFromRange
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/**
 * The system clipboard for the composer, telling [paste] each time the text field asks for the clip.
 *
 * The field asks both to paste and to decide whether its menu offers Paste. A paste inserts the text
 * before this turn of the main queue ends, and only then is the formatted content read: reading it
 * for the menu would make iOS ask to allow a paste nobody made.
 */
internal class FormattedClipboard(
    private val system: Clipboard,
    private val paste: FormattedPaste,
) : Clipboard by system {
    override suspend fun getClipEntry(): ClipEntry? {
        paste.offer(::clipboardMarkdown)
        dispatch_async(dispatch_get_main_queue()) { paste.clear() }
        return system.getClipEntry()
    }

    /** The field copies the draft's own characters, which can hold half of a pair of markers. */
    @OptIn(ExperimentalComposeUiApi::class)
    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        val markdown = if (clipEntry == null) null else paste.lastSelection()?.markdown
        system.setClipEntry(if (markdown.isNullOrEmpty()) clipEntry else ClipEntry.withPlainText(markdown))
    }
}

private fun clipboardMarkdown(): String? {
    val pasteboard = UIPasteboard.generalPasteboard
    val html = when {
        pasteboard.containsPasteboardTypes(listOf(HTML_TYPE)) -> pasteboard.dataForPasteboardType(HTML_TYPE)?.utf8()
        pasteboard.containsPasteboardTypes(listOf(RTF_TYPE)) -> pasteboard.dataForPasteboardType(RTF_TYPE)?.rtfToHtml()
        else -> null
    }
    return html?.takeIf { it.length <= MAX_HTML_LENGTH }?.let(::htmlToMarkdown)
}

@OptIn(BetaInteropApi::class)
private fun NSData.utf8(): String? = NSString.create(this, NSUTF8StringEncoding)?.toString()

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun NSData.rtfToHtml(): String? {
    val rtf = mapOf<Any?, Any?>(NSDocumentTypeDocumentAttribute to NSRTFTextDocumentType)
    val text = NSAttributedString.create(data = this, options = rtf, documentAttributes = null, error = null) ?: return null
    val html = mapOf<Any?, Any?>(NSDocumentTypeDocumentAttribute to NSHTMLTextDocumentType)
    return text.dataFromRange(NSMakeRange(0u, text.length), documentAttributes = html, error = null)?.utf8()
}

private const val HTML_TYPE = "public.html"
private const val RTF_TYPE = "public.rtf"

// Converted on the main thread, where the paste happens.
private const val MAX_HTML_LENGTH = 300_000
