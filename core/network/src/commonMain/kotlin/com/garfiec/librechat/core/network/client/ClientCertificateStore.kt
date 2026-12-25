package com.garfiec.librechat.core.network.client

import com.garfiec.librechat.core.model.server.CertificateSummary
import com.garfiec.librechat.core.model.server.ClientCertificate
import com.garfiec.librechat.core.model.server.ClientCertificateImportError
import com.garfiec.librechat.core.model.server.ClientCertificateSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.concurrent.Volatile
import kotlin.time.Clock

/**
 * Secret or platform-reference material needed by the TLS layer to present a client certificate.
 * `toString()` never prints raw key bytes or passwords.
 */
sealed interface ClientIdentityMaterial {
    class Pkcs12(val bytes: ByteArray, val password: String) : ClientIdentityMaterial {
        override fun toString(): String = "ClientIdentityMaterial.Pkcs12(bytes=${bytes.size})"
    }

    data class SystemKeyChain(val alias: String) : ClientIdentityMaterial
}

/** Result of parsing and validating a PKCS#12 (.p12 / .pfx) bundle. */
internal sealed interface Pkcs12ParseResult {
    data class Valid(val summary: CertificateSummary) : Pkcs12ParseResult
    data class Invalid(val error: ClientCertificateImportError) : Pkcs12ParseResult
}

/** Result of inspecting a device-stored client certificate alias (Android KeyChain). */
sealed interface SystemAliasInspectResult {
    data class Valid(val summary: CertificateSummary) : SystemAliasInspectResult
    data class Invalid(val error: ClientCertificateImportError) : SystemAliasInspectResult
}

/** Reads certificate metadata for an OS KeyChain alias; null on platforms without a KeyChain picker. */
fun interface SystemClientCertInspector {
    fun inspect(alias: String): SystemAliasInspectResult
}

/** Validates a PKCS#12 file and extracts the leaf certificate's display summary. */
internal expect fun parsePkcs12Identity(bytes: ByteArray, password: String): Pkcs12ParseResult

/** Lightweight one-shot latch so cold-start handshakes can await persisted mTLS material off the main thread. */
internal expect class ReadinessLatch() {
    fun signal()
    fun awaitBlocking(timeoutMillis: Long)
}

/**
 * Per-endpoint (`host:port`) client certificates for mutual TLS (mTLS).
 *
 * Each certificate is strictly scoped to its endpoint: a server's client identity is never
 * presented to any other host or port (including third-party hosts, CDNs, or identity providers).
 * Metadata ([configured]) is persisted in preferences by `:core:data`; PKCS#12 bytes and
 * passphrases are persisted only in encrypted storage via [attachPersistence] and restored via [seed].
 */
class ClientCertificateStore(
    private val systemInspector: SystemClientCertInspector? = null,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val state = MutableStateFlow<Map<String, ClientCertificate>>(emptyMap())
    private val materials = MutableStateFlow<Map<String, ClientIdentityMaterial>>(emptyMap())
    private val changeListeners = MutableStateFlow<List<Pair<Boolean, () -> Unit>>>(emptyList())
    private val seedLatch = ReadinessLatch()

    @Volatile
    private var hasSeedSource = false

    @Volatile
    private var secretSink: ((endpoint: String, material: ClientIdentityMaterial?) -> Unit)? = null

    /** Metadata for every server with a configured client certificate, keyed by `host:port`. */
    val configured: StateFlow<Map<String, ClientCertificate>> = state.asStateFlow()

    fun forEndpoint(host: String, port: Int): ClientCertificate? =
        state.value[CertificateTrustRegistry.endpointKey(host, port)]

    fun materialFor(host: String, port: Int): ClientIdentityMaterial? =
        materialForEndpoint(CertificateTrustRegistry.endpointKey(host, port))

    fun materialForEndpoint(endpoint: String): ClientIdentityMaterial? {
        if (hasSeedSource) seedLatch.awaitBlocking(SEED_WAIT_MILLIS)
        return materials.value[endpoint]
    }

    /**
     * Validates and stores a PKCS#12 bundle for [endpoint] (`host:port`), replacing any existing
     * client certificate for that endpoint. Returns null on success or the import error.
     */
    fun importPkcs12(endpoint: String, bytes: ByteArray, password: String): ClientCertificateImportError? {
        if (bytes.isEmpty()) return ClientCertificateImportError.InvalidFile
        if (bytes.size > MAX_PKCS12_BYTES) return ClientCertificateImportError.FileTooLarge
        val parsed = parsePkcs12Identity(bytes, password)
        if (parsed is Pkcs12ParseResult.Invalid) return parsed.error
        val summary = (parsed as Pkcs12ParseResult.Valid).summary
        val record = ClientCertificate(
            endpoint = endpoint,
            source = ClientCertificateSource.Pkcs12,
            alias = null,
            summary = summary,
            addedAtMillis = now(),
        )
        val material = ClientIdentityMaterial.Pkcs12(bytes.copyOf(), password)
        materials.update { it + (endpoint to material) }
        state.update { it + (endpoint to record) }
        secretSink?.invoke(endpoint, material)
        notifyChanged(fromSeed = false)
        return null
    }

    /**
     * Inspects and binds an Android KeyChain [alias] for [endpoint], replacing any existing client
     * certificate for that endpoint. Returns null on success or the error.
     */
    fun selectSystemAlias(endpoint: String, alias: String): ClientCertificateImportError? {
        val inspector = systemInspector ?: return ClientCertificateImportError.KeyChainUnavailable
        val inspected = inspector.inspect(alias)
        if (inspected is SystemAliasInspectResult.Invalid) return inspected.error
        val summary = (inspected as SystemAliasInspectResult.Valid).summary
        return bindSystemAlias(endpoint, alias, summary)
    }

    /** Binds an already-inspected system KeyChain [alias] and [summary] for [endpoint]. */
    fun bindSystemAlias(endpoint: String, alias: String, summary: CertificateSummary): ClientCertificateImportError? {
        val record = ClientCertificate(
            endpoint = endpoint,
            source = ClientCertificateSource.SystemKeyChain,
            alias = alias,
            summary = summary,
            addedAtMillis = now(),
        )
        val material = ClientIdentityMaterial.SystemKeyChain(alias)
        materials.update { it + (endpoint to material) }
        state.update { it + (endpoint to record) }
        // Any prior PKCS#12 secret for this endpoint is no longer needed.
        secretSink?.invoke(endpoint, null)
        notifyChanged(fromSeed = false)
        return null
    }

    /** Removes the client certificate for [endpoint] and clears its stored secret material. */
    fun remove(endpoint: String) {
        val hadState = endpoint in state.value || endpoint in materials.value
        if (!hadState) return
        materials.update { it - endpoint }
        state.update { it - endpoint }
        secretSink?.invoke(endpoint, null)
        notifyChanged(fromSeed = false)
    }

    /** Registers the persistence sink for PKCS#12 secrets and marks that [seed] will run on startup. */
    fun attachPersistence(sink: (endpoint: String, material: ClientIdentityMaterial?) -> Unit) {
        secretSink = sink
        hasSeedSource = true
    }

    /**
     * Restores persisted records and their secret material at startup without overwriting changes
     * already made in this process. Always signals readiness, even when nothing was stored. A record
     * whose secret can't be read stays in [configured], without material: dropping it would erase a
     * certificate the next launch may be able to read.
     */
    fun seed(records: List<ClientCertificate>, materialLoader: (ClientCertificate) -> ClientIdentityMaterial?) {
        var addedAny = false
        for (record in records) {
            if (record.endpoint in state.value) continue
            val material = when (record.source) {
                ClientCertificateSource.SystemKeyChain ->
                    record.alias?.let(ClientIdentityMaterial::SystemKeyChain)
                ClientCertificateSource.Pkcs12 -> materialLoader(record)
            }
            if (material != null) {
                materials.update { current ->
                    if (record.endpoint in current) current else current + (record.endpoint to material)
                }
            }
            state.update { current ->
                if (record.endpoint in current) current else current + (record.endpoint to record)
            }
            addedAny = true
        }
        seedLatch.signal()
        if (addedAny) notifyChanged(fromSeed = true)
    }

    /** Signals readiness if seeding failed or had nothing to load. */
    fun markSeeded() {
        seedLatch.signal()
    }

    /**
     * Runs [listener] whenever a client certificate is added, replaced, or removed, so engines drop
     * pooled connections and cached TLS sessions and perform a fresh handshake. Set [includeSeed]
     * to false for side effects that should not run during startup hydration.
     */
    fun onChanged(includeSeed: Boolean = true, listener: () -> Unit) {
        changeListeners.update { it + (includeSeed to listener) }
    }

    private fun notifyChanged(fromSeed: Boolean) {
        changeListeners.value.forEach { (includeSeed, listener) ->
            if (!fromSeed || includeSeed) listener()
        }
    }

    companion object {
        const val MAX_PKCS12_BYTES = 262_144
        private const val SEED_WAIT_MILLIS = 2_000L
    }
}
