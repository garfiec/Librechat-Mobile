package com.garfiec.librechat.feature.chat.components.artifact

import com.garfiec.librechat.core.ui.platform.currentTopmostViewController
import platform.UIKit.UIAlertAction
import platform.UIKit.UIAlertActionStyleCancel
import platform.UIKit.UIAlertActionStyleDefault
import platform.UIKit.UIAlertController
import platform.UIKit.UIAlertControllerStyleAlert
import platform.UIKit.UITextField
import platform.WebKit.WKFrameInfo
import platform.WebKit.WKUIDelegateProtocol
import platform.WebKit.WKWebView
import platform.darwin.NSObject

/**
 * Shows a page's `alert`, `confirm` and `prompt`, which WebKit answers silently without a delegate.
 * WebKit throws if a completion handler is dropped, so every path must call it. `UIDelegate` is weak:
 * the caller must hold this for the web view's lifetime.
 */
internal class ArtifactScriptDialogs(
    private val okLabel: String,
    private val cancelLabel: String,
    private val stopLabel: String,
) : NSObject(), WKUIDelegateProtocol {

    val limit = ScriptDialogLimit()

    override fun webView(
        webView: WKWebView,
        runJavaScriptAlertPanelWithMessage: String,
        initiatedByFrame: WKFrameInfo,
        completionHandler: () -> Unit,
    ) = show(runJavaScriptAlertPanelWithMessage, cancellable = false) { completionHandler() }

    override fun webView(
        webView: WKWebView,
        runJavaScriptConfirmPanelWithMessage: String,
        initiatedByFrame: WKFrameInfo,
        completionHandler: (Boolean) -> Unit,
    ) = show(runJavaScriptConfirmPanelWithMessage) { accepted -> completionHandler(accepted != null) }

    override fun webView(
        webView: WKWebView,
        runJavaScriptTextInputPanelWithPrompt: String,
        defaultText: String?,
        initiatedByFrame: WKFrameInfo,
        completionHandler: (String?) -> Unit,
    ) = show(runJavaScriptTextInputPanelWithPrompt, field = defaultText.orEmpty(), onAnswer = completionHandler)

    /** [onAnswer] gets the text of the [field] ("" without one), or null when cancelled. */
    private fun show(message: String, cancellable: Boolean = true, field: String? = null, onAnswer: (String?) -> Unit) {
        val presenter = currentTopmostViewController()?.takeUnless { it.isBeingDismissed() }
        if (presenter == null || limit.stopped) {
            onAnswer(null)
            return
        }
        val close = { answer: String? ->
            limit.onClosed()
            onAnswer(answer)
        }
        val alert = UIAlertController.alertControllerWithTitle(
            title = null,
            message = message,
            preferredStyle = UIAlertControllerStyleAlert,
        )
        if (field != null) alert.addTextFieldWithConfigurationHandler { it?.text = field }
        if (cancellable) {
            alert.addAction(UIAlertAction.actionWithTitle(cancelLabel, UIAlertActionStyleCancel) { close(null) })
        }
        alert.addAction(
            UIAlertAction.actionWithTitle(okLabel, UIAlertActionStyleDefault) {
                close((alert.textFields?.firstOrNull() as? UITextField)?.text.orEmpty())
            },
        )
        if (limit.onShow()) {
            alert.addAction(
                UIAlertAction.actionWithTitle(stopLabel, UIAlertActionStyleDefault) {
                    limit.stopped = true
                    close(null)
                },
            )
        }
        presenter.presentViewController(alert, animated = true, completion = null)
    }
}
