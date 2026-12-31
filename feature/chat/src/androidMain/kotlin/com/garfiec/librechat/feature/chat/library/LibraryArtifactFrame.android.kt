package com.garfiec.librechat.feature.chat.library

import android.annotation.SuppressLint
import android.graphics.Color
import android.net.http.SslError
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import co.touchlab.kermit.Logger
import com.garfiec.librechat.feature.chat.components.mcpapp.RelayBridge
import com.garfiec.librechat.feature.chat.components.web.safelyDestroyWebView
import com.garfiec.librechat.feature.chat.components.web.skipDrawWhenClippedOut

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal actual fun LibraryArtifactFrame(
    page: LibraryArtifactPage,
    onMessage: LibraryFrameListener,
    modifier: Modifier,
) {
    val listener by rememberUpdatedState(onMessage)
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setLayerType(View.LAYER_TYPE_NONE, null)
                skipDrawWhenClippedOut()
                setBackgroundColor(Color.TRANSPARENT)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.setSupportMultipleWindows(false)
                settings.javaScriptCanOpenWindowsAutomatically = false
                webChromeClient = object : WebChromeClient() {
                    // Handled, so that what the artifact writes to its console stays out of the device's log.
                    override fun onConsoleMessage(message: ConsoleMessage): Boolean = true
                }
                webViewClient = object : WebViewClient() {
                    // The host page loads once; links reach the app as `ui/open-link`.
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        request.isForMainFrame

                    override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                        handler?.cancel()
                        Logger.w { "SSL error in library artifact WebView: ${error?.primaryError}" }
                    }
                }
                if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    // "*": the artifact's own frame has no origin that a rule could name.
                    WebViewCompat.addDocumentStartJavaScript(this, LibraryArtifactPage.AT_DOCUMENT_START, setOf("*"))
                }
                var reply: (String) -> Unit = {}
                val bridge = RelayBridge.install(this, LibraryArtifactPage.BRIDGE_NAME, page.origin) { raw ->
                    listener.onMessage(raw, reply, ::whenPainted)
                }
                reply = bridge::send
                tag = bridge
                loadDataWithBaseURL("${page.origin}/", page.html(bridge.prelude), "text/html", "UTF-8", null)
            }
        },
        onRelease = { webView ->
            (webView.tag as? RelayBridge)?.release()
            safelyDestroyWebView(webView)
        },
    )
}

/** The callback says that the next draw shows the page as it is now, so that draw is waited for too. */
private fun WebView.whenPainted(block: () -> Unit) {
    postVisualStateCallback(
        0,
        object : WebView.VisualStateCallback() {
            override fun onComplete(requestId: Long) {
                postOnAnimation { postOnAnimation(block) }
            }
        },
    )
}
