package com.garfiec.librechat.feature.auth.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import com.garfiec.librechat.core.network.client.ClientCertificateStore
import com.garfiec.librechat.core.network.client.ServerTrustStore
import com.garfiec.librechat.core.network.client.accepts
import com.garfiec.librechat.core.network.client.credentialFor
import com.garfiec.librechat.core.ui.web.safariApplicationName
import com.garfiec.librechat.feature.auth.oauth.cookieAppliesTo
import com.garfiec.librechat.feature.auth.oauth.cookiePathAppliesTo
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.cValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.compose.koinInject
import platform.Foundation.NSError
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSURL
import platform.Foundation.NSURLAuthenticationChallenge
import platform.Foundation.NSURLAuthenticationMethodClientCertificate
import platform.Foundation.NSURLAuthenticationMethodServerTrust
import platform.Foundation.NSURLCredential
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLSessionAuthChallengeDisposition
import platform.Foundation.NSURLSessionAuthChallengePerformDefaultHandling
import platform.Foundation.NSURLSessionAuthChallengeUseCredential
import platform.Foundation.credentialForTrust
import platform.Foundation.serverTrust
import platform.Foundation.timeIntervalSinceNow
import platform.Security.SecTrustEvaluateWithError
import platform.UIKit.UIDevice
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.darwin.dispatch_get_main_queue

private const val NSURL_ERROR_CANCELLED = -999L
private const val COOKIE_READ_TIMEOUT_MS = 2_000L
private const val DEFAULT_HTTPS_PORT = 443

private class GatePageCallbacks(val onSignedIn: (String) -> Unit, val onFailed: () -> Unit)

/**
 * Held by [remember]: `navigationDelegate` is a weak property and Kotlin/Native won't retain it.
 * Reads the callbacks off a [State] because WebKit calls in outside composition.
 */
@OptIn(ExperimentalForeignApi::class)
private class GatePageDelegate(
    private val serverUrl: String,
    private val keepProviderSession: Boolean,
    private val scope: CoroutineScope,
    private val callbacks: State<GatePageCallbacks>,
    private val trustStore: ServerTrustStore,
    private val clientCertStore: ClientCertificateStore,
) : NSObject(), WKNavigationDelegateProtocol {
    private val server = NSURL.URLWithString(serverUrl)
    private val serverPath = server?.path?.takeIf { it.isNotEmpty() } ?: "/"
    private val secureServer = serverUrl.startsWith("https://", ignoreCase = true)
    private var finished = false
    private val completion = GatePageCompletion(serverUrl)

    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationAction: WKNavigationAction,
        decisionHandler: (WKNavigationActionPolicy) -> Unit,
    ) {
        val url = decidePolicyForNavigationAction.request.URL
        val mainFrame = decidePolicyForNavigationAction.targetFrame?.mainFrame == true
        val ends = url != null && mainFrame && completion.endsSignIn(url.absoluteString.orEmpty())
        if (!ends) {
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
            return
        }
        // Back at the server: the gate has set its session. Nothing past this point is ours to load.
        decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
        finish(webView)
    }

    override fun webView(
        webView: WKWebView,
        didReceiveAuthenticationChallenge: NSURLAuthenticationChallenge,
        completionHandler: (NSURLSessionAuthChallengeDisposition, NSURLCredential?) -> Unit,
    ) {
        val space = didReceiveAuthenticationChallenge.protectionSpace
        val host = space.host
        val port = space.port.toInt().takeIf { it > 0 } ?: DEFAULT_HTTPS_PORT
        if (space.authenticationMethod == NSURLAuthenticationMethodClientCertificate) {
            if (didReceiveAuthenticationChallenge.previousFailureCount > 0L) {
                completionHandler(NSURLSessionAuthChallengePerformDefaultHandling, null)
                return
            }
            dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)) {
                val credential = clientCertStore.credentialFor(host, port)
                dispatch_async(dispatch_get_main_queue()) {
                    if (credential != null) {
                        completionHandler(NSURLSessionAuthChallengeUseCredential, credential)
                    } else {
                        completionHandler(NSURLSessionAuthChallengePerformDefaultHandling, null)
                    }
                }
            }
            return
        }
        val trust = space.serverTrust
        val acceptedByApp = space.authenticationMethod == NSURLAuthenticationMethodServerTrust && trust != null &&
            !SecTrustEvaluateWithError(trust, null) && trustStore.accepts(host, port, trust)
        if (acceptedByApp) {
            completionHandler(NSURLSessionAuthChallengeUseCredential, NSURLCredential.credentialForTrust(trust))
        } else {
            completionHandler(NSURLSessionAuthChallengePerformDefaultHandling, null)
        }
    }

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, didFailProvisionalNavigation: WKNavigation?, withError: NSError) {
        fail(withError)
    }

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, didFailNavigation: WKNavigation?, withError: NSError) {
        fail(withError)
    }

    private fun fail(error: NSError) {
        if (finished || error.code == NSURL_ERROR_CANCELLED) return
        finished = true
        callbacks.value.onFailed()
    }

    private fun finish(webView: WKWebView) {
        if (finished) return
        finished = true
        webView.stopLoading()
        scope.launch {
            val fetched = CompletableDeferred<List<*>?>()
            webView.configuration.websiteDataStore.httpCookieStore.getAllCookies { fetched.complete(it) }
            val all = withTimeoutOrNull(COOKIE_READ_TIMEOUT_MS) { fetched.await() }
            val host = server?.host.orEmpty()
            val header = all.orEmpty().filterIsInstance<NSHTTPCookie>()
                .filter {
                    cookieAppliesTo(it.domain, host) && cookiePathAppliesTo(it.path, serverPath) &&
                        (!it.secure || secureServer) &&
                        (it.expiresDate?.timeIntervalSinceNow?.let { left -> left > 0 } != false)
                }
                .distinctBy { it.name }
                .joinToString("; ") { "${it.name}=${it.value}" }
            val captured = gateCookies(header)
            // The store holds only this sign-in: the SSO web view on this server takes it.
            if (captured != null && keepProviderSession) {
                GatePageSession.keep(serverUrl, webView.configuration.websiteDataStore)
            }
            if (captured != null) callbacks.value.onSignedIn(captured) else callbacks.value.onFailed()
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun GatePageWebView(
    portalUrl: String,
    serverUrl: String,
    keepProviderSession: Boolean,
    onSignInComplete: (String) -> Unit,
    onFail: () -> Unit,
    modifier: Modifier,
) {
    val callbacks = rememberUpdatedState(GatePageCallbacks(onSignInComplete, onFail))
    val scope = rememberCoroutineScope()
    val trustStore = koinInject<ServerTrustStore>()
    val clientCertStore = koinInject<ClientCertificateStore>()
    val delegate = remember(serverUrl, keepProviderSession) {
        GatePageDelegate(serverUrl, keepProviderSession, scope, callbacks, trustStore, clientCertStore)
    }

    UIKitView(
        modifier = modifier,
        factory = {
            // Non-persistent: starts empty and dies with the view (unless handed to GatePageSession),
            // so no earlier session is reused.
            val config = WKWebViewConfiguration().apply {
                websiteDataStore = WKWebsiteDataStore.nonPersistentDataStore()
                defaultWebpagePreferences.allowsContentJavaScript = true
                applicationNameForUserAgent = safariApplicationName(UIDevice.currentDevice.systemVersion)
            }
            val webView = WKWebView(frame = cValue { }, configuration = config)
            webView.navigationDelegate = delegate
            val url = NSURL.URLWithString(portalUrl)
            if (url != null) webView.loadRequest(NSURLRequest(uRL = url)) else scope.launch { callbacks.value.onFailed() }
            webView
        },
        onRelease = { webView ->
            webView.navigationDelegate = null
            webView.stopLoading()
        },
    )
}
