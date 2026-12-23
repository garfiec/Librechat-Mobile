package com.garfiec.librechat.core.network.client

import com.garfiec.librechat.core.common.result.CertificateProblem
import com.garfiec.librechat.core.model.server.CertificateAuthority
import com.garfiec.librechat.core.model.server.CertificateSummary
import com.garfiec.librechat.core.model.server.TrustKind
import com.garfiec.librechat.core.model.server.TrustedCertificate
import com.garfiec.librechat.core.model.server.WatchedServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import kotlin.concurrent.Volatile
import kotlin.time.Clock

/**
 * The certificates the user trusted in this app, per endpoint (`host:port`). Each applies to its
 * own server only. The engines consult it only after the platform has refused a chain, so it can
 * add trust but never remove what the platform grants. Persisted by `:core:data`, which [seed]s it.
 *
 * It also remembers the root authority that vouched for each server ([watched]) and refuses a
 * handshake whose root changed in a way the user should see first ([checkRoot]).
 */
class ServerTrustStore(private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() }) {

    private val state = MutableStateFlow<Map<String, List<TrustedCertificate>>>(emptyMap())
    private val removalListeners = mutableListOf<() -> Unit>()
    private val watchState = MutableStateFlow<Map<String, WatchedServer>>(emptyMap())

    val trusted: StateFlow<Map<String, List<TrustedCertificate>>> = state.asStateFlow()

    val watched: StateFlow<Map<String, WatchedServer>> = watchState.asStateFlow()

    /** Warn when the authority that vouches for a server changes to one not built into the OS. */
    @Volatile
    var warnOnAuthorityChange: Boolean = true

    fun forEndpoint(host: String, port: Int): List<TrustedCertificate> =
        state.value[CertificateTrustRegistry.endpointKey(host, port)].orEmpty()

    /** Replaces what [endpoint] trusts with [certificates] (DER). Unreadable ones are dropped. */
    fun trust(endpoint: String, kind: TrustKind, certificates: List<ByteArray>): Boolean {
        val added = certificates.mapNotNull { der ->
            summarizeCertificate(der)?.let { TrustedCertificate(endpoint, kind, der.toByteString().base64(), it, now()) }
        }
        if (added.isEmpty()) return false
        val replaced = state.value[endpoint].orEmpty()
        state.update { it + (endpoint to added) }
        acceptChange(endpoint)
        if (replaced.isNotEmpty()) notifyRemoved()
        return true
    }

    /** Trusts one certificate of a chain [registry] was shown, by its SHA-256. */
    fun trustPresented(endpoint: String, kind: TrustKind, sha256: String, registry: CertificateTrustRegistry): Boolean =
        registry.encoded(sha256)?.let { trust(endpoint, kind, listOf(it)) } ?: false

    /**
     * Trusts what a picked file holds ([certificatesInFile]): its certificate authorities when it
     * has any, else exactly its first certificate. False when it holds no certificate.
     */
    fun trustFile(endpoint: String, bytes: ByteArray): Boolean {
        val certificates = certificatesInFile(bytes)
        val authorities = certificates.filter { summarizeCertificate(it)?.isAuthority == true }
        return when {
            authorities.isNotEmpty() -> trust(endpoint, TrustKind.Authority, authorities)
            certificates.isNotEmpty() -> trust(endpoint, TrustKind.Exact, certificates.take(1))
            else -> false
        }
    }

    fun remove(endpoint: String) {
        if (endpoint !in state.value) return
        state.update { it - endpoint }
        notifyRemoved()
    }

    /**
     * Checks the [root] that vouched for [endpoint] on a handshake the platform or the app accepted,
     * trusted as [authority] (null where the platform can't tell), against the root remembered from
     * the last good connection. Returns the problem to refuse the handshake with; otherwise
     * remembers [root] and returns null.
     *
     * A change to a root built into the OS, or to one the user added in the app, is remembered
     * silently: public servers move between public CAs on renewal. Anything else warns, which on
     * iOS is every change, since it can't tell a built-in root from an installed one.
     */
    fun checkRoot(endpoint: String, root: CertificateSummary, authority: CertificateAuthority?): CertificateProblem? {
        val known = watchState.value[endpoint]
        val rememberedKey = known?.rootKey
        val changed = rememberedKey != null && root.keySha256.isNotEmpty() && rememberedKey != root.keySha256
        val problem = when {
            !changed -> null
            known?.blockOnChange == true -> CertificateProblem.IdentityChanged
            authority == CertificateAuthority.System || authority == CertificateAuthority.AddedInApp -> null
            warnOnAuthorityChange -> CertificateProblem.AuthorityChanged
            else -> null
        }
        if (problem == null && root.keySha256.isNotEmpty()) {
            watchState.update { all ->
                val current = all[endpoint] ?: WatchedServer(endpoint)
                val next = current.copy(rootKey = root.keySha256, rootName = root.subject, rootAuthority = authority)
                if (next == current) all else all + (endpoint to next)
            }
        }
        return problem
    }

    /** The user accepted whatever authority [endpoint] presents next: it is remembered on the next handshake. */
    fun acceptChange(endpoint: String) {
        watchState.update { all -> all[endpoint]?.let { all + (endpoint to it.copy(rootKey = null)) } ?: all }
    }

    fun setBlockOnChange(endpoint: String, block: Boolean) {
        watchState.update { all -> all + (endpoint to (all[endpoint] ?: WatchedServer(endpoint)).copy(blockOnChange = block)) }
    }

    /** Restores persisted watch records. Never overwrites what this process has already seen. */
    fun seedWatched(records: List<WatchedServer>) {
        watchState.update { all -> all + records.associateBy { it.endpoint }.filterKeys { it !in all } }
    }

    /** Restores persisted records. Never overwrites what this process has already changed. */
    fun seed(records: List<TrustedCertificate>) {
        state.update { all -> all + records.groupBy { it.endpoint }.filterKeys { it !in all } }
    }

    /**
     * Runs [listener] whenever trust is taken away, so an engine can drop connections and TLS
     * sessions that were accepted under it.
     */
    fun onTrustRemoved(listener: () -> Unit) {
        removalListeners += listener
    }

    private fun notifyRemoved() = removalListeners.forEach { it() }
}

fun TrustedCertificate.encoded(): ByteArray = der.decodeBase64()?.toByteArray() ?: ByteArray(0)

/**
 * The certificates in a file a user picked: PEM (one or more `BEGIN CERTIFICATE` blocks) or a
 * single DER certificate. Anything else, including private keys, yields nothing.
 */
fun certificatesInFile(bytes: ByteArray): List<ByteArray> {
    val text = bytes.decodeToString()
    if (PEM_BEGIN in text) {
        return PEM_BLOCK.findAll(text).mapNotNull { match ->
            match.groupValues[1].filterNot { it.isWhitespace() }.decodeBase64()?.toByteArray()
        }.filter { summarizeCertificate(it) != null }.toList()
    }
    return listOfNotNull(bytes.takeIf { summarizeCertificate(it) != null })
}

private const val PEM_BEGIN = "-----BEGIN CERTIFICATE-----"
private val PEM_BLOCK = Regex("-----BEGIN CERTIFICATE-----([A-Za-z0-9+/=\\s]+)-----END CERTIFICATE-----")
