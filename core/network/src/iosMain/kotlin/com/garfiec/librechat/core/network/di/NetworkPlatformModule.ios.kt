package com.garfiec.librechat.core.network.di

import com.garfiec.librechat.core.network.client.CertificateTrustDarwin
import com.garfiec.librechat.core.network.sse.SseHttpTransport
import io.ktor.client.engine.HttpClientEngineFactory
import org.koin.core.module.Module
import org.koin.dsl.module

actual val networkPlatformModule: Module = module {
    single<HttpClientEngineFactory<*>> { CertificateTrustDarwin(get(), get(), get()) }
    // iOS SSE transport: NWConnection-based, takes (TokenManager, SwitchGate, GateCredentialProvider,
    // ServerTrustStore, ClientCertificateStore) — the NSURLSession-bypass path.
    single { SseHttpTransport(get(), get(), get(), get(), get()) }
}
