package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.ui.media.FileAction
import com.garfiec.librechat.core.ui.media.rememberOpenFileIn
import com.garfiec.librechat.core.ui.media.rememberSaveFile
import com.garfiec.librechat.core.ui.media.rememberShareFile
import com.garfiec.librechat.core.ui.media.rememberViewFile
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.archived_file_key_required
import com.garfiec.librechat.feature.chat.resources.attachment_fallback
import com.garfiec.librechat.feature.chat.resources.file_download_failed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/**
 * Opens the file-actions sheet (Open in…, Save, Share) for a file no viewer opens. Provided by
 * [ChatRootContent], which hosts the sheet so it outlives the chip that asked for it.
 */
val LocalOpenFileActions = staticCompositionLocalOf<(Attachment) -> Unit> {
    { Logger.w { "LocalOpenFileActions not provided; dropping a file" } }
}

/**
 * Actions that outlive the artifact sheet, provided by the screen that hosts it: the save picker's
 * result can land after the sheet closed or the Activity was recreated, and a download in flight
 * shouldn't end with it. Null where the viewer is itself a screen.
 */
val LocalArtifactFileActions = staticCompositionLocalOf<AttachmentFileActions?> { null }

/**
 * Runs a [FileAction] on a generated file's **original** bytes: downloads them through
 * [LocalAttachmentDownloader], then opens, saves or shares them. Never the bytes an image loader
 * decoded, which iOS re-encodes as PNG. One action per file at a time, tracked by [busyAction]. A
 * download that fails says so through [LocalFileNotice].
 */
@Stable
class AttachmentFileActions(
    private val download: () -> suspend (Attachment) -> AttachmentDownload,
    private val openIn: () -> (ByteArray, String, String?) -> Unit,
    private val save: () -> (ByteArray, String, String?) -> Unit,
    private val share: () -> (ByteArray, String, String?) -> Unit,
    private val view: () -> (ByteArray, String, String?) -> Unit,
    private val notice: () -> (message: String) -> Unit,
    private val scope: CoroutineScope,
    private val fallbackName: String,
    private val downloadFailed: suspend (name: String, failure: AttachmentDownload) -> String = ::downloadFailedNotice,
) {
    private val inFlight = mutableStateMapOf<String, FileAction>()

    fun busyAction(attachment: Attachment): FileAction? = downloadKey(attachment)?.let(::busyAction)

    fun busyAction(key: String): FileAction? = inFlight[key]

    /** [onFinished] runs once the action is handed off or its download failed, so a sheet that
     *  asked for it can close and leave the failure notice in view. */
    fun run(attachment: Attachment, action: FileAction, onFinished: () -> Unit = {}) {
        val key = downloadKey(attachment) ?: return
        run(NamedFile(key, fileDisplayName(attachment, fallbackName), attachment.type), action, onFinished) { download()(attachment) }
    }

    /** The same for a [file] that is no attachment, whose bytes [load] gets. */
    fun run(file: NamedFile, action: FileAction, onFinished: () -> Unit = {}, load: suspend () -> AttachmentDownload) {
        val (key, name, mime) = file
        if (key in inFlight) return
        inFlight[key] = action
        scope.launch {
            try {
                val result = load()
                val bytes = result.bytes
                if (bytes == null) {
                    onFinished()
                    notice()(downloadFailed(name, result))
                    return@launch
                }
                when (action) {
                    FileAction.OPEN_IN -> openIn()(bytes, name, mime)
                    FileAction.SAVE -> save()(bytes, name, mime)
                    FileAction.SHARE -> share()(bytes, name, mime)
                    FileAction.VIEW -> view()(bytes, name, mime)
                }
                onFinished()
            } finally {
                inFlight -= key
            }
        }
    }
}

/** [name] and [mime] are what another app or a save gets; [key] tells the file from others in flight. */
data class NamedFile(val key: String, val name: String, val mime: String?)

internal suspend fun downloadFailedNotice(name: String, failure: AttachmentDownload): String =
    if (failure is AttachmentDownload.NeedsArchiveKey) {
        getString(Res.string.archived_file_key_required, failure.provider)
    } else {
        getString(Res.string.file_download_failed, name)
    }

fun fileDisplayName(attachment: Attachment, fallbackName: String): String =
    attachmentName(attachment)?.let(::displayFilename) ?: fallbackName

@Composable
fun rememberAttachmentFileActions(): AttachmentFileActions {
    val download by rememberUpdatedState(LocalAttachmentDownloader.current)
    val openIn by rememberUpdatedState(rememberOpenFileIn())
    val save by rememberUpdatedState(rememberSaveFile())
    val share by rememberUpdatedState(rememberShareFile())
    val view by rememberUpdatedState(rememberViewFile())
    val notice by rememberUpdatedState(LocalFileNotice.current)
    val scope = rememberCoroutineScope()
    val fallbackName = stringResource(Res.string.attachment_fallback)
    return remember(scope, fallbackName) {
        AttachmentFileActions(
            download = { download },
            openIn = { openIn },
            save = { save },
            share = { share },
            view = { view },
            notice = { notice },
            scope = scope,
            fallbackName = fallbackName,
        )
    }
}
