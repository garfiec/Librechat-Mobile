package com.garfiec.librechat.shared.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import com.garfiec.librechat.core.network.client.ClientCertificateStore
import com.garfiec.librechat.core.network.client.ServerTrustStore
import com.garfiec.librechat.core.network.client.answerWebViewChallenge
import com.garfiec.librechat.core.ui.web.LocalWebViewTls
import com.garfiec.librechat.core.ui.web.WebViewTls
import org.koin.compose.koinInject

@Composable
internal actual fun ProvideWebViewTls(content: @Composable () -> Unit) {
    val trustStore = koinInject<ServerTrustStore>()
    val clientCertStore = koinInject<ClientCertificateStore>()
    val tls = remember(trustStore, clientCertStore) {
        WebViewTls { challenge, completionHandler ->
            answerWebViewChallenge(challenge, trustStore, clientCertStore, completionHandler)
        }
    }
    CompositionLocalProvider(LocalWebViewTls provides tls, content = content)
}
