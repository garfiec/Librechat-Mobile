package com.garfiec.librechat.feature.chat.components.artifact

import android.app.AlertDialog
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import com.garfiec.librechat.core.ui.platform.findActivity

/**
 * Shows a page's `alert`, `confirm` and `prompt` without a title: WebView's own dialogs name the page's
 * address, which says nothing to the user. The page waits for the result, so every path must give one.
 */
internal open class ArtifactScriptDialogs : WebChromeClient() {

    override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult): Boolean =
        show(view, message, result, cancellable = false) { result.confirm() }

    override fun onJsConfirm(view: WebView, url: String?, message: String?, result: JsResult): Boolean =
        show(view, message, result) { result.confirm() }

    override fun onJsPrompt(
        view: WebView,
        url: String?,
        message: String?,
        defaultValue: String?,
        result: JsPromptResult,
    ): Boolean {
        val field = EditText(view.context).apply { setText(defaultValue) }
        return show(view, message, result, field = field) { result.confirm(field.text.toString()) }
    }

    private fun show(
        view: WebView,
        message: String?,
        result: JsResult,
        cancellable: Boolean = true,
        field: EditText? = null,
        onAccept: () -> Unit,
    ): Boolean {
        val activity = view.context.findActivity()
        if (activity == null || activity.isFinishing) {
            result.cancel()
            return true
        }
        AlertDialog.Builder(activity)
            .setMessage(message)
            .setView(field?.let { inset(it) })
            .setPositiveButton(android.R.string.ok) { _, _ -> onAccept() }
            .apply { if (cancellable) setNegativeButton(android.R.string.cancel) { _, _ -> result.cancel() } }
            .setOnCancelListener { result.cancel() }
            .show()
        return true
    }

    private fun inset(field: EditText) = FrameLayout(field.context).apply {
        val side = (FIELD_INSET_DP * resources.displayMetrics.density).toInt()
        setPadding(side, 0, side, 0)
        addView(field)
    }

    private companion object {
        const val FIELD_INSET_DP = 20
    }
}
