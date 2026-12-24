package com.garfiec.librechat.core.data.datastore

import com.garfiec.librechat.core.network.client.CertificateTrustRegistry
import com.garfiec.librechat.core.network.client.ClientCertificateStore
import com.garfiec.librechat.core.network.client.ClientIdentityMaterial
import com.garfiec.librechat.core.network.client.ServerTrustStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Persists, for servers on the roster, [CertificateTrustRegistry]'s last good chain and the
 * authority [ServerTrustStore] remembers, every server certificate the user trusted in the app, and
 * every per-server mTLS client certificate ([ClientCertificateStore]). Each is seeded before
 * anything is written back. Trust and client certificates are kept from before sign-in, so they are
 * dropped only when a server leaves the roster (its last account removed).
 *
 * Client certificate metadata lives in [AppPreferences.ClientCertificates]; PKCS#12 private key
 * bytes and passphrases live only in [SecureValueStore] under `mtls:<endpoint>`.
 */
@OptIn(ExperimentalEncodingApi::class)
class ServerCertificateStore(
    preferences: PreferenceStore,
    registry: CertificateTrustRegistry,
    trustStore: ServerTrustStore,
    roster: AccountRoster,
    appScope: CoroutineScope,
    clientCertStore: ClientCertificateStore = ClientCertificateStore(),
    secure: SecureValueStore? = null,
    ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    init {
        if (secure != null) {
            // UNDISPATCHED queues each change on the (FIFO) lock in call order.
            val secretWrites = Mutex()
            clientCertStore.attachPersistence { endpoint, material ->
                appScope.launch(NonCancellable, start = CoroutineStart.UNDISPATCHED) {
                    secretWrites.withLock {
                        withContext(ioDispatcher) {
                            when (material) {
                                is ClientIdentityMaterial.Pkcs12 -> {
                                    val payload = StoredPkcs12Secret(
                                        p12 = Base64.encode(material.bytes),
                                        password = material.password,
                                    )
                                    secure.writeSecure(secretKey(endpoint), secretJson.encodeToString(payload))
                                }
                                is ClientIdentityMaterial.SystemKeyChain, null -> secure.removeSecure(secretKey(endpoint))
                            }
                        }
                    }
                }
            }
        }
        appScope.launch {
            trustStore.seed(preferences.observe(AppPreferences.TrustedCertificates).first())
            launch {
                var saved: Set<String>? = null
                roster.entriesFlow()
                    .map { entries -> entries.mapNotNullTo(HashSet()) { CertificateTrustRegistry.httpsEndpointKey(it.serverUrl) } }
                    .distinctUntilChanged()
                    .collect { endpoints ->
                        val removed = saved?.minus(endpoints).orEmpty()
                        removed.forEach { endpoint ->
                            trustStore.remove(endpoint)
                            clientCertStore.remove(endpoint)
                        }
                        saved = endpoints
                    }
            }
            trustStore.trusted
                .map { all -> all.values.flatten().sortedWith(compareBy({ it.endpoint }, { it.addedAtMillis })) }
                .distinctUntilChanged()
                .collect { records ->
                    if (preferences.observe(AppPreferences.TrustedCertificates).first() != records) {
                        preferences.set(AppPreferences.TrustedCertificates, records)
                    }
                }
        }
        appScope.launch {
            try {
                val records = preferences.observe(AppPreferences.ClientCertificates).first()
                withContext(ioDispatcher) {
                    clientCertStore.seed(records) { record ->
                        val raw = secure?.readSecure(secretKey(record.endpoint))?.takeIf { it.isNotBlank() }
                            ?: return@seed null
                        val secret = runCatching { secretJson.decodeFromString<StoredPkcs12Secret>(raw) }.getOrNull()
                            ?: return@seed null
                        val bytes = runCatching { Base64.decode(secret.p12) }.getOrNull() ?: return@seed null
                        ClientIdentityMaterial.Pkcs12(bytes, secret.password)
                    }
                }
            } finally {
                clientCertStore.markSeeded()
            }
            clientCertStore.configured
                .map { all -> all.values.sortedBy { it.endpoint } }
                .distinctUntilChanged()
                .collect { records ->
                    if (preferences.observe(AppPreferences.ClientCertificates).first() != records) {
                        preferences.set(AppPreferences.ClientCertificates, records)
                    }
                }
        }
        appScope.launch {
            preferences.observe(AppPreferences.CertificateChangeWarning).collect { trustStore.warnOnAuthorityChange = it }
        }
        appScope.launch {
            trustStore.seedWatched(preferences.observe(AppPreferences.WatchedServers).first())
            combine(trustStore.watched, roster.entriesFlow()) { watched, entries ->
                val saved = entries.mapNotNullTo(HashSet()) { CertificateTrustRegistry.httpsEndpointKey(it.serverUrl) }
                watched.filterKeys { it in saved }.values.sortedBy { it.endpoint }
            }
                .distinctUntilChanged()
                .collect { records ->
                    if (preferences.observe(AppPreferences.WatchedServers).first() != records) {
                        preferences.set(AppPreferences.WatchedServers, records)
                    }
                }
        }
        appScope.launch {
            registry.seed(preferences.observe(AppPreferences.ServerCertificates).first())
            combine(registry.endpoints, roster.entriesFlow()) { endpoints, entries ->
                val saved = entries.mapNotNullTo(HashSet()) { CertificateTrustRegistry.httpsEndpointKey(it.serverUrl) }
                endpoints.filterKeys { it in saved }.values.mapNotNull { it.lastGood }.sortedBy { it.endpoint }
            }
                .distinctUntilChanged()
                .collect { records ->
                    if (preferences.observe(AppPreferences.ServerCertificates).first() != records) {
                        preferences.set(AppPreferences.ServerCertificates, records)
                    }
                }
        }
    }

    private companion object {
        val secretJson = Json { ignoreUnknownKeys = true }
        fun secretKey(endpoint: String) = "mtls:$endpoint"
    }
}

@Serializable
private data class StoredPkcs12Secret(
    val p12: String,
    val password: String,
) {
    override fun toString(): String = "StoredPkcs12Secret(p12=<redacted>)"
}
