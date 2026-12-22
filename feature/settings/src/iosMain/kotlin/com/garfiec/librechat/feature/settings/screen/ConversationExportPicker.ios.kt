package com.garfiec.librechat.feature.settings.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.toByteArray
import com.garfiec.librechat.core.ui.platform.currentTopmostViewController
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.Foundation.dataWithContentsOfURL
import platform.Foundation.lastPathComponent
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UniformTypeIdentifiers.UTType
import platform.UniformTypeIdentifiers.UTTypeData
import platform.UniformTypeIdentifiers.UTTypeJSON
import platform.UniformTypeIdentifiers.UTTypeZIP
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/** The picker holds its delegate weakly, so each presented delegate is held here until it reports. */
private val activeExportPickerDelegates = mutableSetOf<NSObject>()

@Composable
internal actual fun rememberConversationExportPicker(onPick: (PickedExport) -> Unit): () -> Unit {
    val callback = rememberUpdatedState(onPick)
    return remember {
        {
            dispatch_async(dispatch_get_main_queue()) {
                val viewController = currentTopmostViewController() ?: run {
                    Logger.w { "ConversationExportPicker: no root view controller" }
                    return@dispatch_async
                }
                val controller = UIDocumentPickerViewController(
                    forOpeningContentTypes = listOf(UTTypeJSON, UTTypeZIP, UTTypeData),
                )
                val delegate = ExportPickerDelegate { picked -> callback.value(picked) }
                controller.delegate = delegate
                activeExportPickerDelegates.add(delegate)
                viewController.presentViewController(controller, animated = true, completion = null)
            }
        }
    }
}

private class ExportPickerDelegate(
    private val onResult: (PickedExport) -> Unit,
) : NSObject(), UIDocumentPickerDelegateProtocol {

    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        try {
            // Read inside the callback, while the security-scoped resource is open.
            (didPickDocumentsAtURLs.firstOrNull() as? NSURL)?.preload()?.let(onResult)
        } finally {
            activeExportPickerDelegates.remove(this)
        }
    }

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
        activeExportPickerDelegates.remove(this)
    }
}

private fun NSURL.preload(): PickedExport {
    val accessing = startAccessingSecurityScopedResource()
    val bytes = try {
        NSData.dataWithContentsOfURL(this)?.toByteArray()
    } finally {
        if (accessing) stopAccessingSecurityScopedResource()
    }
    val name = lastPathComponent ?: "export"
    val mime = UTType.typeWithFilenameExtension(name.substringAfterLast('.', ""))?.preferredMIMEType ?: EXPORT_FALLBACK_MIME_TYPE
    return PickedExport(name = name, mimeType = mime, bytes = bytes)
}
