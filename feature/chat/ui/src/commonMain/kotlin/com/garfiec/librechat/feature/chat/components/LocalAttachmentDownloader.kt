package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.staticCompositionLocalOf
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.model.Attachment

/**
 * Composition-scoped, authenticated file downloader for tool-call attachments. Provided once at
 * the chat screen root (backed by `ChatViewModel.downloadFileBytes`), so a file chip deep in the
 * message list can fetch a generated file's bytes on tap without threading a lambda through
 * MessageList → MessageBubble → ContentPartRenderer → ToolCallDispatcher.
 *
 * Takes the whole [Attachment] because a code-output fallback has no file id, only the sandbox
 * route in its filepath (`FileRepository.downloadAttachment` picks the route).
 *
 * Returns the file's bytes, or why there are none ([AttachmentDownload.Failed] when no host is in
 * scope: previews, tests). Mirrors the [LocalChatMediaViewer] precedent.
 */
val LocalAttachmentDownloader = staticCompositionLocalOf<suspend (Attachment) -> AttachmentDownload> {
    { AttachmentDownload.Failed }
}

/** What [LocalAttachmentDownloader] hands back. */
sealed interface AttachmentDownload {
    class Bytes(val data: ByteArray) : AttachmentDownload

    data object Failed : AttachmentDownload

    /**
     * An archived Assistants file the server keeps behind the user's own key for [provider]
     * ("OpenAI", "Azure OpenAI"), which isn't set.
     */
    data class NeedsArchiveKey(val provider: String) : AttachmentDownload
}

val AttachmentDownload.bytes: ByteArray? get() = (this as? AttachmentDownload.Bytes)?.data

/**
 * Shows a short message about a file, such as why an expired one can't be opened. Provided by
 * [ChatRootContent] and wired to the chat screen's snackbar host.
 */
val LocalFileNotice = staticCompositionLocalOf<(message: String) -> Unit> {
    { message -> Logger.w { "LocalFileNotice not provided; dropping \"$message\"" } }
}
