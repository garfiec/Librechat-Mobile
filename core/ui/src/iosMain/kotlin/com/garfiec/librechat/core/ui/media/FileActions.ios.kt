package com.garfiec.librechat.core.ui.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.garfiec.librechat.core.ui.platform.currentTopmostViewController
import com.garfiec.librechat.core.ui.platform.presentSheet
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSURL
import platform.QuickLook.QLPreviewController
import platform.QuickLook.QLPreviewControllerDataSourceProtocol
import platform.QuickLook.QLPreviewItemProtocol
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIDocumentInteractionController
import platform.UIKit.UIDocumentPickerViewController
import platform.darwin.NSObject

/**
 * The open "Open in…" controller. UIKit holds it only weakly while its menu is up, so without a
 * strong reference here the menu is dismissed as soon as it appears. Replaced by the next one.
 */
private var openInController: UIDocumentInteractionController? = null

/** The open Quick Look preview's data source, which the controller holds only weakly. */
private var quickLookSource: QuickLookSource? = null

@Composable
actual fun rememberOpenFileIn(): (bytes: ByteArray, filename: String, mime: String?) -> Unit {
    val scope = rememberCoroutineScope()
    return remember(scope) {
        { bytes, filename, mime -> scope.launch { openIn(bytes, filename, mime) } }
    }
}

@Composable
actual fun rememberViewFile(): (bytes: ByteArray, filename: String, mime: String?) -> Unit {
    val scope = rememberCoroutineScope()
    return remember(scope) {
        { bytes, filename, mime -> scope.launch { quickLook(bytes, filename, mime) } }
    }
}

@Composable
actual fun rememberSaveFile(): (bytes: ByteArray, filename: String, mime: String?) -> Unit {
    val scope = rememberCoroutineScope()
    return remember(scope) {
        { bytes, filename, mime -> scope.launch { exportToFiles(bytes, filename, mime) } }
    }
}

/** Previews the file in Quick Look; a type it can't preview gets the "Open in…" menu. */
private suspend fun quickLook(bytes: ByteArray, filename: String, mime: String?) {
    val path = writeTempFile(bytes, filename, mime) ?: return
    val shown = withContext(Dispatchers.Main) {
        val from = currentTopmostViewController() ?: return@withContext true
        val item = QuickLookItem(NSURL.fileURLWithPath(path), filename)
        if (!QLPreviewController.canPreviewItem(item)) return@withContext false
        val source = QuickLookSource(item)
        quickLookSource = source
        val controller = QLPreviewController()
        controller.dataSource = source
        from.presentViewController(controller, animated = true, completion = null)
        true
    }
    if (!shown) openInPath(path)
}

private class QuickLookItem(private val url: NSURL, private val title: String) : NSObject(), QLPreviewItemProtocol {
    override fun previewItemURL(): NSURL? = url

    override fun previewItemTitle(): String? = title
}

private class QuickLookSource(private val item: QLPreviewItemProtocol) : NSObject(), QLPreviewControllerDataSourceProtocol {
    override fun numberOfPreviewItemsInPreviewController(controller: QLPreviewController): Long = 1

    override fun previewController(controller: QLPreviewController, previewItemAtIndex: Long): QLPreviewItemProtocol = item
}

/** Presents the "Open in…" menu; with no app able to open the type, the share sheet instead. */
private suspend fun openIn(bytes: ByteArray, filename: String, mime: String?) {
    val path = writeTempFile(bytes, filename, mime) ?: return
    openInPath(path)
}

@OptIn(ExperimentalForeignApi::class)
private suspend fun openInPath(path: String) {
    withContext(Dispatchers.Main) {
        val from = currentTopmostViewController() ?: return@withContext
        val view = from.view ?: return@withContext
        val url = NSURL.fileURLWithPath(path)
        val controller = UIDocumentInteractionController.interactionControllerWithURL(url)
        openInController = controller
        val rect = view.bounds.useContents { CGRectMake(size.width / 2.0, size.height / 2.0, 0.0, 0.0) }
        if (!controller.presentOpenInMenuFromRect(rect, inView = view, animated = true)) {
            openInController = null
            presentSheet(UIActivityViewController(activityItems = listOf(url), applicationActivities = null), from)
        }
    }
}

/** Exports a copy into Files, wherever the user picks. */
private suspend fun exportToFiles(bytes: ByteArray, filename: String, mime: String?) {
    // Before the write too: a file of the same name would replace the one the open picker exports.
    if (withContext(Dispatchers.Main) { currentTopmostViewController() } is UIDocumentPickerViewController) return
    val path = writeTempFile(bytes, filename, mime) ?: return
    withContext(Dispatchers.Main) {
        val from = currentTopmostViewController() ?: return@withContext
        if (from is UIDocumentPickerViewController) return@withContext
        val picker = UIDocumentPickerViewController(
            forExportingURLs = listOf(NSURL.fileURLWithPath(path)),
            asCopy = true,
        )
        presentSheet(picker, from)
    }
}
