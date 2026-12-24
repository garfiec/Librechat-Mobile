package com.garfiec.librechat.feature.auth.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import com.garfiec.librechat.core.common.identity.cleanServerUrl
import com.garfiec.librechat.core.model.auth.AuthCookies
import com.garfiec.librechat.core.network.client.ClientCertificateStore
import com.garfiec.librechat.core.network.client.ServerTrustStore
import com.garfiec.librechat.core.network.client.accepts
import com.garfiec.librechat.core.network.client.credentialFor
import com.garfiec.librechat.core.network.client.isAccessGatewayRefusal
import com.garfiec.librechat.core.ui.web.safariApplicationName
import com.garfiec.librechat.feature.auth.oauth.SsoNavigationDecision
import com.garfiec.librechat.feature.auth.oauth.SsoNavigationGate
import com.garfiec.librechat.feature.auth.oauth.cookieAppliesTo
import com.garfiec.librechat.feature.auth.oauth.cookiePathAppliesTo
import com.garfiec.librechat.feature.auth.oauth.extractAuthCookies
import com.garfiec.librechat.feature.auth.oauth.ssoFailureCode
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.cValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.compose.koinInject
import platform.Foundation.NSError
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSHTTPURLResponse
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
import platform.WebKit.WKNavigationResponse
import platform.WebKit.WKNavigationResponsePolicy
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.darwin.dispatch_get_main_queue

/**
 * WKHTTPCookieStore reads cross-process and can lag a Set-Cookie the navigation has already
 * committed. Because the redirect is cancelled rather than raced, there is time to look twice.
 */
private const val COOKIE_READ_ATTEMPTS = 2
private const val COOKIE_RETRY_DELAY_MS = 150L
private const val COOKIE_READ_TIMEOUT_MS = 2_000L

/**
 * `NSURLErrorCancelled`. WebKit reports it whenever a provisional navigation is superseded — a
 * redirect starting the next one, or this delegate's own `stopLoading()` — which is routine in an
 * OAuth chain rather than a failure. Reporting it would abort sign-ins that are going fine.
 *
 * The policy cancel in `decidePolicyForNavigationAction` is a different error (`WebKitErrorDomain`
 * 102) and needs no code of its own: that path latches `finished` before WebKit reports anything.
 */
private const val NSURL_ERROR_CANCELLED = -999L
private const val DEFAULT_HTTPS_PORT = 443

private class SsoCallbacks(
    val onTokenCapture: (AuthCookies) -> Unit,
    val onOAuthError: (String?) -> Unit,
    val onCaptureFail: () -> Unit,
    val onGatewayBlock: () -> Unit,
)

/**
 * Held by [remember] for the composition's lifetime. `navigationDelegate` is a weak Obj-C property
 * and Kotlin/Native will not retain the object for us, so an anonymous delegate assigned inside
 * `factory` can be collected mid-flow and the sign-in simply stops responding.
 *
 * It reads the callbacks off a [State] rather than capturing them, because these methods run on
 * WebKit's callback and not in composition — captured lambdas would be frozen at first composition.
 */
@OptIn(ExperimentalForeignApi::class)
private class SsoNavigationDelegate(
    serverUrl: String,
    provider: String,
    private val scope: CoroutineScope,
    private val callbacks: State<SsoCallbacks>,
    private val trustStore: ServerTrustStore,
    private val clientCertStore: ClientCertificateStore,
) : NSObject(), WKNavigationDelegateProtocol {

    private val gate = SsoNavigationGate(serverUrl, provider)
    private val provider = provider
    private val serverHost: String = NSURL.URLWithString(serverUrl)?.host.orEmpty()
    private val cookiePath = NSURL.URLWithString("${cleanServerUrl(serverUrl)}/api/auth/refresh")?.path ?: "/"
    private val secureServer = serverUrl.startsWith("https://", ignoreCase = true)
    private var finished = false

    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationAction: WKNavigationAction,
        decisionHandler: (WKNavigationActionPolicy) -> Unit,
    ) {
        val action = decidePolicyForNavigationAction
        val url = action.request.URL?.absoluteString
        if (url == null || action.targetFrame?.mainFrame != true) {
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
            return
        }
        if (gate.decide(url) != SsoNavigationDecision.STOP) {
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
            return
        }
        // Cancelling here means the post-callback page is never fetched, so the web app's
        // silentRefresh() cannot rotate the token out from under us.
        decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
        finish(webView, ssoFailureCode(url))
    }

    // A certificate the user trusted in the app for a host, and any client certificate configured
    // for it, apply to its pages here too; every other challenge is handled by default.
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

    // Only the server host's Access refusal ends the flow here; an identity provider's 4xx can be a
    // step of its own login.
    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationResponse: WKNavigationResponse,
        decisionHandler: (WKNavigationResponsePolicy) -> Unit,
    ) {
        decisionHandler(WKNavigationResponsePolicy.WKNavigationResponsePolicyAllow)
        val response = decidePolicyForNavigationResponse.response as? NSHTTPURLResponse ?: return
        if (!decidePolicyForNavigationResponse.forMainFrame) return
        if (!response.URL?.host.equals(serverHost, ignoreCase = true)) return
        if (isAccessGatewayRefusal(response.statusCode.toInt()) { response.valueForHTTPHeaderField(it) }) {
            finish(webView, null, gatewayBlocked = true)
        }
    }

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) {
        captureIfTokenPresent(webView)
    }

    @ObjCSignatureOverride
    override fun webView(
        webView: WKWebView,
        didReceiveServerRedirectForProvisionalNavigation: WKNavigation?,
    ) {
        captureIfTokenPresent(webView)
    }

    // A main-frame load that never arrives ends the round-trip too, and nothing else would report
    // it: no navigation follows, so neither the gate nor the cookie probe fires again, and the
    // screen keeps a dead WebKit error page with no spinner and no error pane. finish() still
    // reads the jar first, so a failure landing after the callback set the cookie is a capture.
    @ObjCSignatureOverride
    override fun webView(
        webView: WKWebView,
        didFailProvisionalNavigation: WKNavigation?,
        withError: NSError,
    ) {
        failLoad(webView, withError)
    }

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, didFailNavigation: WKNavigation?, withError: NSError) {
        failLoad(webView, withError)
    }

    private fun failLoad(webView: WKWebView, error: NSError) {
        if (error.code == NSURL_ERROR_CANCELLED) return
        finish(webView, null)
    }

    /**
     * Second, independent trigger: a proxy that rewrites the origin defeats the gate's prefix.
     *
     * This and [finish] both read `finished` around a suspension point, but every one of them
     * runs on the main dispatcher, so they interleave sequentially rather than racing.
     */
    private fun captureIfTokenPresent(webView: WKWebView) {
        if (finished) return
        scope.launch {
            val token = readAuthCookies(webView, attempts = COOKIE_READ_ATTEMPTS) ?: return@launch
            if (finished) return@launch
            finished = true
            webView.stopLoading()
            callbacks.value.onTokenCapture(token)
        }
    }

    private fun finish(webView: WKWebView, errorCode: String?, gatewayBlocked: Boolean = false) {
        if (finished) return
        finished = true
        webView.stopLoading()
        scope.launch {
            val token = readAuthCookies(webView, attempts = COOKIE_READ_ATTEMPTS)
            when {
                token != null -> callbacks.value.onTokenCapture(token)
                gatewayBlocked -> callbacks.value.onGatewayBlock()
                errorCode != null -> callbacks.value.onOAuthError(errorCode)
                else -> callbacks.value.onCaptureFail()
            }
        }
    }

    private suspend fun readAuthCookies(webView: WKWebView, attempts: Int): AuthCookies? =
        withContext(Dispatchers.Main) {
            repeat(attempts) { attempt ->
                if (attempt > 0) delay(COOKIE_RETRY_DELAY_MS)
                val cookies = CompletableDeferred<List<*>?>()
                webView.configuration.websiteDataStore.httpCookieStore
                    .getAllCookies { cookies.complete(it) }
                val fetched = withTimeoutOrNull(COOKIE_READ_TIMEOUT_MS) { cookies.await() }
                val captured = authCookiesFrom(fetched)
                if (captured != null && (provider != "openid" || captured.openId != null || attempt == attempts - 1)) {
                    return@withContext captured
                }
            }
            null
        }

    private fun authCookiesFrom(cookies: List<*>?): AuthCookies? {
        val selected = cookies.orEmpty().filterIsInstance<NSHTTPCookie>()
            .filter {
                cookieAppliesTo(it.domain, serverHost) && cookiePathAppliesTo(it.path, cookiePath) &&
                    (!it.secure || secureServer) && (it.expiresDate?.timeIntervalSinceNow?.let { age -> age > 0 } != false)
            }
            .sortedByDescending { it.path.length }
            .distinctBy { it.name }
        return extractAuthCookies(selected.joinToString("; ") { "${it.name}=${it.value}" })
    }
}

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun SsoWebView(
    serverUrl: String,
    provider: String,
    keepProviderSession: Boolean,
    signedIn: Boolean,
    onTokenCapture: (AuthCookies) -> Unit,
    onOAuthError: (String?) -> Unit,
    onCaptureFail: () -> Unit,
    onGatewayBlock: () -> Unit,
    modifier: Modifier,
) {
    val callbacks = rememberUpdatedState(
        SsoCallbacks(onTokenCapture, onOAuthError, onCaptureFail, onGatewayBlock),
    )
    val scope = rememberCoroutineScope()
    val trustStore = koinInject<ServerTrustStore>()
    val clientCertStore = koinInject<ClientCertificateStore>()
    val delegate = remember(serverUrl, provider) {
        SsoNavigationDelegate(serverUrl, provider, scope, callbacks, trustStore, clientCertStore)
    }

    UIKitView(
        modifier = modifier,
        factory = {
            // A non-persistent store is created fresh here and dies with the view, so there is no
            // stale cookie to clear and no provider session to re-select. Android has to ask for
            // the same guarantee with removeAllCookies; here it is structural. The one store reused
            // is a gate page's, which [keepProviderSession] took for this server (GatePageSession).
            val handedOver = if (keepProviderSession) GatePageSession.takeWebStore() as? WKWebsiteDataStore else null
            val config = WKWebViewConfiguration().apply {
                websiteDataStore = handedOver ?: WKWebsiteDataStore.nonPersistentDataStore()
                defaultWebpagePreferences.allowsContentJavaScript = true
                // Appended to WebKit's own prefix rather than replacing the agent, so the device,
                // idiom and OS it reports stay the real ones. See [safariApplicationName].
                applicationNameForUserAgent =
                    safariApplicationName(UIDevice.currentDevice.systemVersion)
            }
            val webView = WKWebView(frame = cValue { }, configuration = config)
            webView.navigationDelegate = delegate
            val startUrl = "${cleanServerUrl(serverUrl)}/oauth/$provider"
            val url = NSURL.URLWithString(startUrl)
            if (url != null) {
                webView.loadRequest(NSURLRequest(uRL = url))
            } else {
                // Nothing loads, so no delegate callback can ever fire. Report the dead end here
                // or the screen sits blank forever.
                scope.launch { callbacks.value.onCaptureFail() }
            }
            webView
        },
        onRelease = { webView ->
            webView.navigationDelegate = null
            webView.stopLoading()
        },
    )
}
