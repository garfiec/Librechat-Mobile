package com.garfiec.librechat.feature.auth.screen

import android.annotation.SuppressLint
import android.net.http.SslError
import android.view.ViewGroup
import android.webkit.ClientCertRequest
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.garfiec.librechat.core.common.di.KoinQualifiers
import com.garfiec.librechat.core.data.repository.SignInPages
import com.garfiec.librechat.core.data.repository.WebStores
import com.garfiec.librechat.core.network.client.AppKeyManager
import com.garfiec.librechat.core.network.client.ServerTrustStore
import com.garfiec.librechat.core.network.client.acceptsWebViewError
import com.garfiec.librechat.core.network.client.handleWebViewClientCertRequest
import com.garfiec.librechat.core.ui.web.SSO_ANDROID_USER_AGENT
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal actual fun GatePageWebView(
    portalUrl: String,
    serverUrl: String,
    keepProviderSession: Boolean,
    onSignInComplete: (String) -> Unit,
    onFail: () -> Unit,
    modifier: Modifier,
) {
    val scope = rememberCoroutineScope()
    val trustStore = koinInject<ServerTrustStore>()
    val keyManager = koinInject<AppKeyManager>()
    val ioDispatcher = koinInject<CoroutineDispatcher>(KoinQualifiers.IO)
    val webStores = koinInject<WebStores>()
    val currentOnSignedIn by rememberUpdatedState(onSignInComplete)
    val currentOnFailed by rememberUpdatedState(onFail)

    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                // Without explicit MATCH_PARENT, Chromium resolves CSS `100vh` to 0.
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                settings.userAgentString = SSO_ANDROID_USER_AGENT
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                val signInPages = SignInPages(webStores, this)
                var finished = false
                val completion = GatePageCompletion(serverUrl)

                fun finish(view: WebView) {
                    if (finished) return
                    finished = true
                    view.stopLoading()
                    val cookies = CookieManager.getInstance()
                    val captured = gateCookies(cookies.getCookie(serverUrl))
                    view.loadUrl("about:blank")
                    if (captured != null && keepProviderSession) {
                        // The jar holds only this sign-in: the SSO web view on this server takes it,
                        // and anything else that ends the sign-in empties it.
                        GatePageSession.keep(serverUrl) { cookies.removeAllCookies(null) }
                    } else {
                        // The jar is process-wide and the SSO web view starts from it too.
                        cookies.removeAllCookies(null)
                    }
                    if (captured != null) currentOnSignedIn(captured) else currentOnFailed()
                }

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (!request.isForMainFrame || !completion.endsSignIn(request.url.toString())) return false
                        finish(view)
                        return true
                    }

                    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                        super.doUpdateVisitedHistory(view, url, isReload)
                        signInPages.opened(url)
                        // A redirect the page commits without asking shouldOverrideUrlLoading.
                        if (!finished && completion.endsSignIn(url)) finish(view)
                    }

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

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        super.onReceivedError(view, request, error)
                        if (request.isForMainFrame) signInPages.failed(request.url.toString())
                        if (request.isForMainFrame && !finished) {
                            finished = true
                            CookieManager.getInstance().removeAllCookies(null)
                            currentOnFailed()
                        }
                    }
                }
                // Start from an empty jar, and load only once the clear has landed: setCookie and
                // removeAllCookies are asynchronous.
                CookieManager.getInstance().removeAllCookies {
                    scope.launch {
                        signInPages.prepare()
                        loadUrl(portalUrl)
                    }
                }
            }
        },
    )
}
