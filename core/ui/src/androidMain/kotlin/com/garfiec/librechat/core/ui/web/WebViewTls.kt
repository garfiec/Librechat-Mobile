package com.garfiec.librechat.core.ui.web

import android.net.http.SslError
import android.webkit.ClientCertRequest
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * How a WebView here applies the app's own TLS settings to a server's pages: certificates the user
 * trusted in the app, and client certificates. The app shell provides it, since this module can't
 * reach `:core:network`; without it a WebView keeps the platform's behaviour.
 */
interface WebViewTls {
    fun accepts(error: SslError): Boolean
    fun answer(request: ClientCertRequest)
}

val LocalWebViewTls = staticCompositionLocalOf<WebViewTls?> { null }
