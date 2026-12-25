package com.garfiec.librechat.core.network.client

import com.garfiec.librechat.core.common.result.CertificateProblem
import com.garfiec.librechat.core.model.server.CertificateAuthority
import com.garfiec.librechat.core.model.server.CertificateFailure
import com.garfiec.librechat.core.model.server.CertificateSummary
import com.garfiec.librechat.core.model.server.EndpointCertificates
import com.garfiec.librechat.core.model.server.ServerCertificate
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlin.time.Clock

/**
 * What the app has seen of each TLS endpoint (`host:port`): the certificate chain of the last good
 * connection, and whether the latest one failed on its certificate. Informational only: nothing is
 * trusted or blocked on it.
 *
 * Fed from three places. Android's OkHttp listener reports each new connection with its validated
 * chain and authority ([connected]). iOS's challenge handler reports the chain it was shown and the
 * platform's own verdict before the request goes on ([presented]); [CertificateOutcomePlugin] then
 * settles it when the request succeeds or fails ([confirmed], [failed]). The last good chains are
 * persisted by `:core:data`, which [seed]s them back at startup.
 */
class CertificateTrustRegistry(private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() }) {

    private class Presented(val chain: List<CertificateSummary>, val problem: CertificateProblem?)

    private val pending = MutableStateFlow<Map<String, Presented>>(emptyMap())
    private val encodings = MutableStateFlow<Map<String, ByteArray>>(emptyMap())
    private val state = MutableStateFlow<Map<String, EndpointCertificates>>(emptyMap())

    /** Every endpoint the app knows about, keyed by `host:port`. */
    val endpoints: StateFlow<Map<String, EndpointCertificates>> = state.asStateFlow()

    /**
     * Summaries of a chain the platform handed over (DER, leaf first). The encodings of the latest
     * few are kept so the user can trust one of them ([encoded]).
     */
    fun summarize(chain: List<ByteArray>): List<CertificateSummary> = chain.mapNotNull { der ->
        summarizeCertificate(der)?.also { summary ->
            encodings.update { kept ->
                (kept - summary.sha256 + (summary.sha256 to der)).entries.toList().takeLast(KEPT_ENCODINGS)
                    .associate { it.key to it.value }
            }
        }
    }

    /** The DER encoding of a certificate [summarize]d in this process, by its SHA-256. */
    fun encoded(sha256: String): ByteArray? = encodings.value[sha256]

    /**
     * A handshake with the endpoint succeeded with this chain (leaf first). In TLS 1.3 the server
     * refuses a client certificate only after that, so such a failure stands until [confirmed].
     */
    fun connected(host: String, port: Int, chain: List<CertificateSummary>, authority: CertificateAuthority?) {
        val key = endpointKey(host, port)
        pending.update { it - key }
        state.update { all ->
            val previous = all[key]
            val good = ServerCertificate(key, chain.ifEmpty { previous?.lastGood?.chain.orEmpty() }, authority, now())
            val failure = previous?.failure?.takeIf { it.problem in CLIENT_CERTIFICATE_PROBLEMS }
            if (previous?.failure == failure && previous?.lastGood?.sameAs(good) == true) {
                all
            } else {
                all + (key to EndpointCertificates(key, good, failure))
            }
        }
    }

    /** A handshake showed this chain, with the platform's verdict on it ([problem] null when it passed). */
    fun presented(host: String, port: Int, chain: List<CertificateSummary>, problem: CertificateProblem?) {
        pending.update { it + (endpointKey(host, port) to Presented(chain, problem)) }
    }

    /** A request to the endpoint completed, so the chain last [presented] for it was accepted. */
    fun confirmed(host: String, port: Int) {
        val key = endpointKey(host, port)
        val shown = pending.value[key]
        if (shown != null) {
            // A chain trusted in the app is reported through [connected] itself, so this one wasn't.
            val previous = state.value[key]?.lastGood?.authority?.takeIf { it != CertificateAuthority.AddedInApp }
            connected(host, port, shown.chain, authority = previous)
        }
        if (state.value[key]?.failure != null) {
            state.update { all -> all[key]?.let { all + (key to it.copy(failure = null)) } ?: all }
        }
    }

    /**
     * A request failed on the endpoint's certificate. [chain] is what the platform's error carried,
     * if anything; otherwise the chain last [presented].
     */
    fun failed(host: String, port: Int, problem: CertificateProblem?, chain: List<CertificateSummary>?) {
        val key = endpointKey(host, port)
        val shown = pending.value[key]
        pending.update { it - key }
        val failure = CertificateFailure(problem ?: shown?.problem, chain ?: shown?.chain.orEmpty())
        state.update { all -> all + (key to EndpointCertificates(key, all[key]?.lastGood, failure)) }
    }

    /** The platform's verdict on the chain last [presented] for the endpoint, if it rejected it. */
    fun presentedProblem(host: String, port: Int): CertificateProblem? = pending.value[endpointKey(host, port)]?.problem

    /** Restores persisted last-good chains. Never overwrites what this process has already seen. */
    fun seed(records: List<ServerCertificate>) {
        state.update { all ->
            all + records.filter { it.endpoint !in all }.associate { it.endpoint to EndpointCertificates(it.endpoint, it, null) }
        }
    }

    /** The endpoint [serverUrl] connects to. Null for `http://`, an unparseable URL, or nothing seen yet. */
    fun observe(serverUrl: String): Flow<EndpointCertificates?> {
        val key = httpsEndpointKey(serverUrl) ?: return flowOf(null)
        return state.map { it[key] }.distinctUntilChanged()
    }

    /** The authority behind [serverUrl]'s last good connection. See [observe]. */
    fun observeAuthority(serverUrl: String): Flow<CertificateAuthority?> =
        observe(serverUrl).map { it?.lastGood?.authority }.distinctUntilChanged()

    private fun ServerCertificate.sameAs(other: ServerCertificate) =
        authority == other.authority && chain.map { it.sha256 } == other.chain.map { it.sha256 }

    companion object {
        private const val KEPT_ENCODINGS = 16
        private val CLIENT_CERTIFICATE_PROBLEMS =
            setOf(CertificateProblem.ClientCertificateRequired, CertificateProblem.ClientCertificateRejected)

        fun endpointKey(host: String, port: Int): String {
            val bare = canonicalHost(host.removePrefix("[").removeSuffix("]"))
            val formatted = if (':' in bare) "[$bare]" else bare
            return "$formatted:$port"
        }

        /** `host:port` for an `https://` [serverUrl], else null. */
        fun httpsEndpointKey(serverUrl: String): String? {
            val url = runCatching { Url(serverUrl.trim()) }.getOrNull() ?: return null
            if (url.protocol != URLProtocol.HTTPS || url.host.isBlank()) return null
            return endpointKey(url.host, url.port)
        }
    }
}

/** [host] as the platform's HTTP stack names it, so a typed address and a connection to it match. */
internal expect fun canonicalHost(host: String): String
