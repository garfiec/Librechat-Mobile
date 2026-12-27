package com.garfiec.librechat.feature.chat.library

import android.annotation.SuppressLint
import android.graphics.Color
import android.net.http.SslError
import android.view.View
import android.view.ViewGroup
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal actual fun LibraryArtifactFrame(
    page: LibraryArtifactPage,
    onMessage: (raw: String, reply: (String) -> Unit) -> Unit,
    modifier: Modifier,
) {
    val forward by rememberUpdatedState(onMessage)
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setLayerType(View.LAYER_TYPE_NONE, null)
                setBackgroundColor(Color.TRANSPARENT)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.setSupportMultipleWindows(false)
                settings.javaScriptCanOpenWindowsAutomatically = false
                webChromeClient = WebChromeClient()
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
                    WebViewCompat.addDocumentStartJavaScript(this, LibraryArtifactPage.NO_PEER_CONNECTIONS, setOf("*"))
                }
                var reply: (String) -> Unit = {}
                val bridge = RelayBridge.install(this, LibraryArtifactPage.BRIDGE_NAME, page.origin) { raw -> forward(raw, reply) }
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
