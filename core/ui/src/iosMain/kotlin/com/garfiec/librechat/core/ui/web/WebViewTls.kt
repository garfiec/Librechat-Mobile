package com.garfiec.librechat.core.ui.web

import androidx.compose.runtime.staticCompositionLocalOf
import platform.Foundation.NSURLAuthenticationChallenge
import platform.Foundation.NSURLCredential
import platform.Foundation.NSURLSessionAuthChallengeDisposition

/**
 * How a web view here applies the app's own TLS settings to a server's pages: certificates the user
 * trusted in the app, and client certificates. The app shell provides it, since this module can't
 * reach `:core:network`; without it a web view keeps the platform's behaviour.
 */
fun interface WebViewTls {
    fun answer(
        challenge: NSURLAuthenticationChallenge,
        completionHandler: (NSURLSessionAuthChallengeDisposition, NSURLCredential?) -> Unit,
    )
}

val LocalWebViewTls = staticCompositionLocalOf<WebViewTls?> { null }
