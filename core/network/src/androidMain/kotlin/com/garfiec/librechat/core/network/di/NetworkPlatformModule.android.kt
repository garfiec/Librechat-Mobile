package com.garfiec.librechat.core.network.di

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import com.garfiec.librechat.core.common.di.KoinQualifiers
import com.garfiec.librechat.core.model.server.ClientCertificateImportError
import com.garfiec.librechat.core.network.client.AndroidSystemClientCertInspector
import com.garfiec.librechat.core.network.client.AppKeyManager
import com.garfiec.librechat.core.network.client.AppTls
import com.garfiec.librechat.core.network.client.CertificateTrustListener
import com.garfiec.librechat.core.network.client.CertificateTrustOkHttp
import com.garfiec.librechat.core.network.client.ClientCertificateStore
import com.garfiec.librechat.core.network.client.RecordingHostnameVerifier
import com.garfiec.librechat.core.network.client.SystemAliasInspectResult
import com.garfiec.librechat.core.network.client.SystemClientCertInspector
import com.garfiec.librechat.core.network.client.loadAndroidSystemClientIdentity
import com.garfiec.librechat.core.network.sse.SseHttpTransport
import io.ktor.client.engine.HttpClientEngineFactory
import org.koin.core.module.Module
import org.koin.dsl.module

actual val networkPlatformModule: Module = module {
    single<SystemClientCertInspector> {
        val context = getOrNull<Context>()?.applicationContext
        if (context != null) {
            AndroidSystemClientCertInspector(context)
        } else {
            SystemClientCertInspector { SystemAliasInspectResult.Invalid(ClientCertificateImportError.KeyChainUnavailable) }
        }
    }
    single {
        val appContext = getOrNull<Context>()?.applicationContext
        val store = get<ClientCertificateStore>()
        if (appContext != null) {
            val mainHandler = Handler(Looper.getMainLooper())
            store.onChanged(includeSeed = false) {
                mainHandler.post { runCatching { WebView.clearClientCertPreferences(null) } }
            }
        }
        AppKeyManager(
            store = store,
            systemIdentityLoader = { alias -> appContext?.let { loadAndroidSystemClientIdentity(it, alias) } },
        )
    }
    single { AppTls(get(), RecordingHostnameVerifier(get()), get(), get()) }
    single<HttpClientEngineFactory<*>> { CertificateTrustOkHttp(CertificateTrustListener(get(), get()), get()) }
    single { SseHttpTransport(get(KoinQualifiers.Streaming)) }
}
