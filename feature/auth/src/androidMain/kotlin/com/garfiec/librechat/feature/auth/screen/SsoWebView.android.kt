package com.garfiec.librechat.feature.auth.screen

import android.annotation.SuppressLint
import android.net.Uri
import android.net.http.SslError
import android.view.ViewGroup
import android.webkit.ClientCertRequest
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.garfiec.librechat.core.common.di.KoinQualifiers
import com.garfiec.librechat.core.common.identity.cleanServerUrl
import com.garfiec.librechat.core.data.repository.SignInPages
import com.garfiec.librechat.core.data.repository.WebStores
import com.garfiec.librechat.core.model.auth.AuthCookies
import com.garfiec.librechat.core.network.client.AppKeyManager
import com.garfiec.librechat.core.network.client.CookieHelper
import com.garfiec.librechat.core.network.client.ServerTrustStore
import com.garfiec.librechat.core.network.client.acceptsWebViewError
import com.garfiec.librechat.core.network.client.handleWebViewClientCertRequest
import com.garfiec.librechat.core.network.client.isAccessGatewayRefusal
import com.garfiec.librechat.core.ui.platform.findActivity
import com.garfiec.librechat.core.ui.web.SSO_ANDROID_USER_AGENT
import com.garfiec.librechat.feature.auth.oauth.SsoNavigationDecision
import com.garfiec.librechat.feature.auth.oauth.SsoNavigationGate
import com.garfiec.librechat.feature.auth.oauth.extractAuthCookies
import com.garfiec.librechat.feature.auth.oauth.extractRefreshTokenFromCookies
import com.garfiec.librechat.feature.auth.oauth.ssoFailureCode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * `HttpOnly` is load-bearing, not decoration: the server sets every auth cookie with it, and
 * Chromium refuses to overwrite an HttpOnly cookie from a value that lacks the attribute. Without it
 * this expiry never lands and a previous identity's cookie survives into the next sign-in.
 */
private fun expiredCookie(serverUrl: String, name: String): String {
    val secure = if (serverUrl.startsWith("https://", ignoreCase = true)) "; Secure" else ""
    return "$name=; Path=/; Expires=Thu, 01 Jan 1970 00:00:00 GMT; HttpOnly$secure"
}

@SuppressLint("SetJavaScriptEnabled")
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
    val scope = rememberCoroutineScope()
    val trustStore = koinInject<ServerTrustStore>()
    val keyManager = koinInject<AppKeyManager>()
    val ioDispatcher = koinInject<CoroutineDispatcher>(KoinQualifiers.IO)
    val webStores = koinInject<WebStores>()
    val currentOnTokenCapture by rememberUpdatedState(onTokenCapture)
    val currentOnOAuthError by rememberUpdatedState(onOAuthError)
    val currentOnCaptureFail by rememberUpdatedState(onCaptureFail)
    val currentOnGatewayBlock by rememberUpdatedState(onGatewayBlock)
    val gate = remember(serverUrl, provider) { SsoNavigationGate(serverUrl, provider) }
    val serverHost = remember(serverUrl) { Uri.parse(serverUrl).host.orEmpty() }
    // A round-trip that ends without a completed sign-in may have left a provider session for an
    // identity the server refused or the user abandoned; a later keepProviderSession re-auth would
    // silently reuse it, so every such ending wipes the jar.
    val currentSignedIn by rememberUpdatedState(signedIn)

    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                // Without explicit MATCH_PARENT, Chromium resolves CSS `100vh` to 0 here, and any
                // provider page that centres itself in a viewport-height box (Pocket ID) collapses
                // to the top of the screen, clipped.
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                settings.userAgentString = SSO_ANDROID_USER_AGENT
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true

                val signInPages = SignInPages(webStores, this)

                // Its own latch, not the ViewModel's. stopLoading() from inside a WebViewClient
                // callback can still let a later onPageFinished fire for the stopped URL and
                // re-enter here while the first dispatch is on the stack.
                var finished = false

                fun finish(view: WebView, errorCode: String?, gatewayBlocked: Boolean = false) {
                    if (finished) return
                    finished = true
                    view.stopLoading()
                    scope.launch {
                        val cookies = CookieManager.getInstance()
                        var captured: AuthCookies? = null
                        repeat(2) { attempt ->
                            if (captured == null || (provider == "openid" && captured?.openId == null)) {
                                if (attempt > 0) delay(150L)
                                captured = extractAuthCookies(cookies.getCookie(serverUrl))
                            }
                        }
                        // The complete bundle is copied before clearing the WebView's auth cookies.
                        view.loadUrl("about:blank")
                        when {
                            captured != null -> {
                                CookieHelper.authCookieNames.forEach { name ->
                                    cookies.setCookie(serverUrl, expiredCookie(serverUrl, name))
                                }
                                currentOnTokenCapture(checkNotNull(captured))
                            }
                            gatewayBlocked -> {
                                cookies.removeAllCookies(null)
                                currentOnGatewayBlock()
                            }
                            errorCode != null -> {
                                cookies.removeAllCookies(null)
                                currentOnOAuthError(errorCode)
                            }
                            else -> {
                                cookies.removeAllCookies(null)
                                currentOnCaptureFail()
                            }
                        }
                    }
                }

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest,
                    ): Boolean {
                        if (!request.isForMainFrame) return false
                        val url = request.url.toString()
                        if (gate.decide(url) != SsoNavigationDecision.STOP) return false
                        finish(view, ssoFailureCode(url))
                        return true
                    }

                    // Arms the gate for anything shouldOverrideUrlLoading misses, but it does NOT
                    // rescue the POST providers: Chromium delivers this once per COMMITTED
                    // navigation with the FINAL url, and Apple's and SAML's form_post callbacks
                    // answer with a 302, so the callback url itself never commits and is never
                    // seen here either. What ends those round-trips is captureIfTokenPresent at
                    // the commit of the redirect target — the post-callback page IS fetched, and
                    // only finish()'s stopLoading beats its scripts to the refresh endpoint.
                    // Arming from shouldInterceptRequest (which does see POST main-frame requests,
                    // off the UI thread, so callbackSeen would need to be @Volatile) would close
                    // it properly; that wants an Apple device to verify.
                    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                        super.doUpdateVisitedHistory(view, url, isReload)
                        signInPages.opened(url)
                        if (finished || url.startsWith("about:")) return
                        if (gate.decide(url) == SsoNavigationDecision.STOP) {
                            finish(view, ssoFailureCode(url))
                            return
                        }
                        captureIfTokenPresent(view, url)
                    }

                    override fun onPageFinished(view: WebView, url: String) {
                        super.onPageFinished(view, url)
                        captureIfTokenPresent(view, url)
                    }

                    // A main-frame load that never arrives ends the round-trip just as surely as
                    // one that does, and nothing else would report it: no navigation follows, so
                    // neither the gate nor the cookie probe ever fires again. Without these the
                    // screen keeps a dead Chromium error page with no spinner and no error pane —
                    // offline, DNS/TLS failure, a provider redirect to a scheme WebView cannot
                    // open (intent://, market://), or a 404 because the server has no such
                    // provider configured. finish() still reads the jar first, so a failure that
                    // lands after the callback already set the cookie is a capture, not a loss.
                    override fun onReceivedError(
                        view: WebView,
                        request: WebResourceRequest,
                        error: WebResourceError,
                    ) {
                        super.onReceivedError(view, request, error)
                        if (request.isForMainFrame) {
                            signInPages.failed(request.url.toString())
                            finish(view, null)
                        }
                    }

                    // A certificate the user trusted in the app for a host applies to its pages
                    // here too; any other certificate error cancels the load.
                    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                        if (trustStore.acceptsWebViewError(error)) {
                            handler.proceed()
                        } else {
                            signInPages.failed(error.url)
                            handler.cancel()
                        }
                    }

                    override fun onReceivedClientCertRequest(view: WebView, request: ClientCertRequest) {
                        keyManager.handleWebViewClientCertRequest(request, scope, ioDispatcher)
                    }

                    // Restricted to the server's own host, unlike onReceivedError. A status code
                    // is flow-meaningful at an identity provider — a 401 carrying a login page is
                    // an ordinary step — so only OUR end returning one (no such provider
                    // configured, reverse proxy not routing /oauth) is a dead end worth reporting.
                    override fun onReceivedHttpError(
                        view: WebView,
                        request: WebResourceRequest,
                        errorResponse: WebResourceResponse,
                    ) {
                        super.onReceivedHttpError(view, request, errorResponse)
                        if (!request.isForMainFrame) return
                        if (!request.url.host.equals(serverHost, ignoreCase = true)) return
                        val headers = errorResponse.responseHeaders.orEmpty()
                        val gatewayBlocked = isAccessGatewayRefusal(errorResponse.statusCode) { name ->
                            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
                        }
                        finish(view, null, gatewayBlocked)
                    }

                    // Second, independent trigger. The gate's prefix match is defeated by a proxy
                    // that rewrites the origin, so a cookie that is simply there still wins.
                    private fun captureIfTokenPresent(view: WebView, url: String) {
                        if (finished || url.startsWith("about:")) return
                        val cookies = CookieManager.getInstance().getCookie(serverUrl)
                        if (extractRefreshTokenFromCookies(cookies) != null) {
                            finish(view, null)
                        }
                    }
                }

                val cookies = CookieManager.getInstance()
                cookies.setAcceptCookie(true)
                cookies.setAcceptThirdPartyCookies(this, true)
                val startUrl = "${cleanServerUrl(serverUrl)}/oauth/$provider"
                fun start() {
                    scope.launch {
                        signInPages.prepare()
                        loadUrl(startUrl)
                    }
                }
                // Both clears are asynchronous, so the load is issued from their callbacks: that
                // ordering is the only thing keeping a stale token from being read back before the
                // round-trip has even reached the provider.
                if (keepProviderSession) {
                    // Every cookie on the server's origin goes, not just refreshToken, so no server
                    // state (connect.sid, markers) carries into the new session. The provider's live
                    // on its own origin and stay.
                    val names = CookieHelper.names(cookies.getCookie(serverUrl))
                    var pending = names.size
                    if (pending == 0) start()
                    names.forEach { name ->
                        cookies.setCookie(serverUrl, expiredCookie(serverUrl, name)) {
                            if (--pending == 0) start()
                        }
                    }
                } else {
                    // The whole jar: the provider's own session cookie survives our sign-out, and
                    // leaving it lets the flow re-select whoever was last signed in at the provider
                    // and complete as them with no chooser and no error.
                    cookies.removeAllCookies { start() }
                }
            }
        },
        onRelease = { webView ->
            webView.stopLoading()
            webView.destroy()
            // A configuration change recreates the view and restarts the round-trip; it ends nothing.
            val recreating = webView.context.findActivity()?.isChangingConfigurations == true
            if (!currentSignedIn && !recreating) CookieManager.getInstance().removeAllCookies(null)
        },
    )
}
