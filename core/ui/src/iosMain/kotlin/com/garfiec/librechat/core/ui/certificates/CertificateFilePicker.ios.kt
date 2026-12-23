package com.garfiec.librechat.core.ui.certificates

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.garfiec.librechat.core.common.toByteArray
import com.garfiec.librechat.core.ui.platform.currentTopmostViewController
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.Foundation.dataWithContentsOfURL
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UniformTypeIdentifiers.UTTypeData
import platform.darwin.NSObject

/** The picker holds its delegate weakly; this keeps each one alive until it reports. */
private val activeDelegates = mutableSetOf<NSObject>()

@Composable
actual fun rememberCertificateFilePicker(onPick: (ByteArray?) -> Unit): (() -> Unit)? {
    val currentOnPicked by rememberUpdatedState(onPick)
    return remember<() -> Unit> {
        launch@{
            val presenter = currentTopmostViewController() ?: return@launch
            val controller = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeData))
            controller.allowsMultipleSelection = false
            val delegate = CertificatePickerDelegate { bytes -> currentOnPicked(bytes) }
            controller.delegate = delegate
            activeDelegates += delegate
            presenter.presentViewController(controller, animated = true, completion = null)
        }
    }
}

private class CertificatePickerDelegate(
    private val onResult: (ByteArray?) -> Unit,
) : NSObject(), UIDocumentPickerDelegateProtocol {

    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        activeDelegates -= this
        val url = didPickDocumentsAtURLs.firstOrNull() as? NSURL ?: return
        // Read while the security-scoped access is open.
        val accessing = url.startAccessingSecurityScopedResource()
        try {
            onResult(NSData.dataWithContentsOfURL(url)?.toByteArray())
        } finally {
            if (accessing) url.stopAccessingSecurityScopedResource()
        }
    }

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
        activeDelegates -= this
    }
}
