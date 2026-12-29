package com.garfiec.librechat.shared.navigation

import android.net.http.SslError
import android.webkit.ClientCertRequest
import android.webkit.WebView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.garfiec.librechat.core.common.di.KoinQualifiers
import com.garfiec.librechat.core.data.repository.SignInPages
import com.garfiec.librechat.core.data.repository.WebStores
import com.garfiec.librechat.core.network.client.AppKeyManager
import com.garfiec.librechat.core.network.client.ServerTrustStore
import com.garfiec.librechat.core.network.client.acceptsWebViewError
import com.garfiec.librechat.core.network.client.handleWebViewClientCertRequest
import com.garfiec.librechat.core.ui.web.LocalSignInPageStorage
import com.garfiec.librechat.core.ui.web.LocalWebViewTls
import com.garfiec.librechat.core.ui.web.SignInPageStorage
import com.garfiec.librechat.core.ui.web.WebViewTls
import kotlinx.coroutines.CoroutineDispatcher
import org.koin.compose.koinInject

@Composable
internal actual fun ProvideWebViewTls(content: @Composable () -> Unit) {
    val trustStore = koinInject<ServerTrustStore>()
    val keyManager = koinInject<AppKeyManager>()
    val ioDispatcher = koinInject<CoroutineDispatcher>(KoinQualifiers.IO)
    val scope = rememberCoroutineScope()
    val tls = remember(trustStore, keyManager, ioDispatcher, scope) {
        object : WebViewTls {
            override fun accepts(error: SslError) = trustStore.acceptsWebViewError(error)
            override fun answer(request: ClientCertRequest) =
                keyManager.handleWebViewClientCertRequest(request, scope, ioDispatcher)
        }
    }
    val webStores = koinInject<WebStores>()
    val signInPages = remember(webStores) {
        { webView: WebView ->
            val pages = SignInPages(webStores, webView)
            object : SignInPageStorage {
                override suspend fun prepare() = pages.prepare()
                override fun failed(url: String) = pages.failed(url)
                override fun opened(url: String) = pages.opened(url)
            }
        }
    }
    CompositionLocalProvider(
        LocalWebViewTls provides tls,
        LocalSignInPageStorage provides signInPages,
        content = content,
    )
}
