package com.garfiec.librechat.core.network.sse

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.identity.cleanServerUrl
import com.garfiec.librechat.core.common.result.AccessGatewayException
import com.garfiec.librechat.core.model.auth.OpenIdMarkers
import com.garfiec.librechat.core.network.client.AccessGatewaySignal
import com.garfiec.librechat.core.network.client.BearerResult
import com.garfiec.librechat.core.network.client.ClientCertificateStore
import com.garfiec.librechat.core.network.client.ClientIdentityMaterial
import com.garfiec.librechat.core.network.client.GateCredential
import com.garfiec.librechat.core.network.client.GateCredentialProvider
import com.garfiec.librechat.core.network.client.LibreChatHttpClient
import com.garfiec.librechat.core.network.client.ServerTrustStore
import com.garfiec.librechat.core.network.client.SwitchGate
import com.garfiec.librechat.core.network.client.TokenManager
import com.garfiec.librechat.core.network.client.encoded
import com.garfiec.librechat.core.network.client.refreshBearerFor
import com.garfiec.librechat.core.network.client.sseCustomHeaderLines
import com.garfiec.librechat.core.network.client.toNSData
import com.garfiec.librechat.core.network.sse.nwparams.librechat_make_default_tcp_parameters
import com.garfiec.librechat.core.network.sse.nwparams.librechat_make_default_tls_tcp_parameters
import com.garfiec.librechat.core.network.sse.nwparams.librechat_make_tls_tcp_parameters_with_anchors
import com.garfiec.librechat.core.network.sse.nwparams.librechat_make_tls_tcp_parameters_with_client_cert
import com.garfiec.librechat.core.network.sse.nwparams.librechat_nw_connection_receive
import io.ktor.http.Url
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import platform.Foundation.NSURL
import platform.Network.nw_connection_cancel
import platform.Network.nw_connection_create
import platform.Network.nw_connection_force_cancel
import platform.Network.nw_connection_send
import platform.Network.nw_connection_set_queue
import platform.Network.nw_connection_set_state_changed_handler
import platform.Network.nw_connection_start
import platform.Network.nw_connection_state_cancelled
import platform.Network.nw_connection_state_failed
import platform.Network.nw_connection_state_ready
import platform.Network.nw_connection_t
import platform.Network.nw_content_context_t
import platform.Network.nw_endpoint_create_host
import platform.Network.nw_error_domain_posix
import platform.Network.nw_error_domain_tls
import platform.Network.nw_error_get_error_code
import platform.Network.nw_error_get_error_domain
import platform.Network.nw_error_t
import platform.Network.nw_parameters_t
import platform.darwin.dispatch_data_create
import platform.darwin.dispatch_data_create_map
import platform.darwin.dispatch_data_get_size
import platform.darwin.dispatch_data_t
import platform.darwin.dispatch_queue_create
import platform.posix.ECONNRESET
import platform.posix.EPIPE
import platform.posix.ETIMEDOUT
import platform.posix.size_tVar

// iOS SSE transport that bypasses NSURLSession entirely.
//
// Why this exists:
// NSURLSession has an undocumented buffering behavior where
// `URLSession:dataTask:didReceiveData:` is not called for `text/*`
// Content-Type responses until 512+ bytes have been received OR the
// connection closes. `application/json` and `application/octet-stream`
// are exempt — they stream byte-by-byte. LibreChat's SSE endpoint sends
// `Content-Type: text/event-stream`, so on iOS the chat response would
// never appear until the user pressed stop (which closes the connection
// and flushes NSURLSession's buffer).
//
// This is acknowledged but unfixed Apple behavior — see Apple Developer
// Forums thread 64875 (open since 2016, last confirmed Feb 2025).
// Tracked on the Ktor side as KTOR-6378 "Darwin: The engine doesn't
// stream chunked responses with small chunks", status: Unresolved.
//
// The fix CANNOT live in Ktor or in commonMain because the buffering
// happens below Ktor — Ktor's Darwin engine faithfully forwards every
// didReceiveData callback it gets, but NSURLSession isn't calling it.
// The Android prepareGet+execute workaround (commit f182b2b) only
// addresses Ktor-layer buffering, which is a different layer.
//
// This implementation uses Network.framework's NWConnection to open a
// raw TCP (+TLS for https) connection and speak HTTP/1.1 directly, avoiding
// NSURLSession entirely for the SSE endpoint only. All other HTTP
// traffic (JSON requests, auth, conversation list, etc.) continues to
// use the Darwin engine, which works fine for non-text/* responses.
//
// Trade-offs vs NSURLSession:
// - No App Transport Security enforcement (Network.framework doesn't
//   gate on ATS the way URLSession does). Acceptable for a "bring your
//   own server" app where users may run LibreChat on local IPs.
// - No automatic system proxy detection. If we ever need it, we'll
//   read the system proxy config manually.
// - Certificates trusted in the app are applied here separately from the
//   Darwin engine's challenge handler (see the parameters below).
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
actual class SseHttpTransport(
    private val tokenManager: TokenManager,
    private val switchGate: SwitchGate,
    private val gateCredentials: GateCredentialProvider,
    private val trustStore: ServerTrustStore,
    private val clientCertStore: ClientCertificateStore = ClientCertificateStore(),
) {

    actual fun stream(streamPath: String, resume: Boolean): Flow<ByteArray> = flow {
        // Capture the (baseUrl, account, bearer) triple ONCE before opening the raw connection. This
        // is the SwitchBarrierPlugin equivalent for the NWConnection path (which can't use Ktor
        // plugins): a switch mid-stream can't tear the URL and token apart — the stream keeps running
        // against the account and server it started on, whose tokens are retained.
        val snapshot = switchGate.captureSnapshot(renewIfStale = true)
        var token = snapshot.bearer
        var markers = snapshot.openId
        var triedRefresh = false
        // Read once per stream and renewed at most once: this transport bypasses GateCredentialPlugin.
        var gate = gateCredentials.credentialFor(snapshot.baseUrl)
        var triedGateRenewal = false
        while (true) {
            try {
                emitAll(openConnection(streamPath, resume, snapshot.baseUrl, token, snapshot.customHeaders, markers, gate))
                return@flow
            } catch (e: SseHttpStatusException) {
                if (e.statusCode == 401 && !triedRefresh) {
                    Logger.w("SSE-iOS") { "401 on SSE stream, attempting token refresh" }
                    triedRefresh = true
                    // Refresh the snapshot's account (keyed + URL-pinned), never the live active one;
                    // an expiry is likewise scoped to the snapshot's account, so a switched-away
                    // stream's dead credentials can't tear down the live account's session.
                    when (val refresh = tokenManager.refreshBearerFor(snapshot)) {
                        is BearerResult.Refreshed -> {
                            token = refresh.token
                            markers = refresh.openId
                            // loop to retry with new token
                        }
                        BearerResult.Expired -> {
                            Logger.w("SSE-iOS") { "token refresh failed — session expired" }
                            tokenManager.emitSessionExpired(snapshot.accountId)
                            throw e
                        }
                        BearerResult.Transient, BearerResult.CheckUnavailable -> {
                            // Recoverable refresh failure — surface the stream error without tearing
                            // down the session; a fresh stream attempt can recover.
                            Logger.w("SSE-iOS") { "token refresh transient — not logging out" }
                            throw e
                        }
                    }
                } else {
                    throw e
                }
            } catch (e: CancellationException) {
                throw e
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                // Cause chain, not type: the gateway refusal can reach here wrapped.
                val used = gate
                if (e.accessGatewayCause() == null || used == null || triedGateRenewal) throw e
                triedGateRenewal = true
                gate = gateCredentials.onRejected(snapshot.baseUrl, used) ?: throw e
            }
        }
    }

    // debt — CyclomaticComplexMethod: complexity 38
    // debt — LongMethod: 100 lines
    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private fun openConnection(
        streamPath: String,
        resume: Boolean,
        snapshotBaseUrl: String,
        bearerToken: String?,
        customHeaders: Map<String, String>,
        markers: OpenIdMarkers?,
        gate: GateCredential?,
    ): Flow<ByteArray> = callbackFlow {
        // This URL is built by hand, so it joins onto the cleaned base like every other hand-built
        // join (Android's Ktor merge resolves the same GET itself). The base URL comes from the
        // snapshot captured before this connection (already awaited past cold-start warm-up in
        // SwitchGate.captureSnapshot), so a switch can't repoint it under a live stream.
        // SseClient passes the stream path without a leading slash, matching how
        // ChatRepositoryImpl builds it ("api/agents/chat/stream/$streamId").
        val baseUrl = cleanServerUrl(snapshotBaseUrl)
        val normalizedPath = streamPath.trimStart('/')
        val queryString = if (resume) "?resume=true" else ""
        val fullUrl = "$baseUrl/$normalizedPath$queryString"
        val url = NSURL.URLWithString(fullUrl)
            ?: run {
                close(SseStreamException("invalid SSE URL: $fullUrl"))
                return@callbackFlow
            }

        val scheme = url.scheme?.lowercase() ?: "https"
        val secure = scheme == "https"
        if (!secure && scheme != "http") {
            close(SseStreamException("unsupported SSE URL scheme: $scheme"))
            return@callbackFlow
        }
        val host = url.host ?: run {
            close(SseStreamException("missing host in SSE URL: $url"))
            return@callbackFlow
        }
        val port = (url.port?.intValue ?: if (secure) DEFAULT_HTTPS_PORT else DEFAULT_HTTP_PORT).toUShort()
        val requestPath = requestTarget(fullUrl)

        val endpoint = nw_endpoint_create_host(host, port.toString())
        // Default TLS+TCP (or, for http, plain TCP) parameters for NWConnection must come from a C shim.
        //
        // `nw_parameters_create_secure_tcp` takes two `configure` block-pointer
        // arguments. Apple exposes `NW_PARAMETERS_DEFAULT_CONFIGURATION` (which
        // expands to the exported global `_nw_parameters_configure_protocol_default_configuration`)
        // as the "no-op / use defaults" sentinel. We need to pass that sentinel
        // here, but we cannot reach it from Kotlin without crashing:
        //
        // - A Kotlin lambda gets wrapped by Kotlin/Native's cinterop bridge
        //   into a synthetic Obj-C block whose parameter type is `NSObject?`.
        //   Network.framework then invokes the block with a runtime argument
        //   of type `Network.ProtocolOptions<Network.TLSProtocol>` — a Swift
        //   generic class that does NOT inherit from NSObject on modern iOS.
        //   The generated teardown path (`block_destroy_helper`) tries to cast
        //   the Swift generic to NSObject and crashes with
        //   `TypeCastException: _TtGC7Network15ProtocolOptionsVS_11TLSProtocol_
        //   cannot be cast to class platform.darwin.NSObject`.
        //
        // - Kotlin/Native 2.3.20's platform.Network binding for
        //   `NW_PARAMETERS_DEFAULT_CONFIGURATION` is a `knifunptr_*` getter
        //   that returns a Kotlin-wrapped lambda around Apple's block pointer.
        //   Passing that through `nw_parameters_create_secure_tcp` re-bridges
        //   it as a fresh synthetic Obj-C block, and the same
        //   `block_destroy_helper` / `knbridge3` crash fires.
        //
        // The only fix is a C cinterop shim that calls the macro at C compile
        // time and hands the block pointer directly to Network.framework with
        // no Kotlin code in the middle. That shim lives in
        // `src/iosMain/cinterop/nwparams_defaults.def` and exposes
        // `librechat_make_default_tls_tcp_parameters` and `librechat_make_default_tcp_parameters`.
        val trusted = if (secure) trustStore.forEndpoint(host, port.toInt()).map { it.encoded().toNSData() } else emptyList()
        val clientIdentity = if (secure) {
            clientCertStore.materialFor(host, port.toInt()) as? ClientIdentityMaterial.Pkcs12
        } else {
            null
        }
        val parameters: nw_parameters_t =
            (
                when {
                    !secure -> librechat_make_default_tcp_parameters()
                    clientIdentity != null -> librechat_make_tls_tcp_parameters_with_client_cert(
                        trusted.ifEmpty { null },
                        clientIdentity.bytes.toNSData(),
                        clientIdentity.password,
                    )
                    trusted.isNotEmpty() -> librechat_make_tls_tcp_parameters_with_anchors(trusted)
                    else -> librechat_make_default_tls_tcp_parameters()
                }
                )
                ?: run {
                    close(SseStreamException("nw_parameters_create_secure_tcp returned null"))
                    return@callbackFlow
                }

        val connection: nw_connection_t = nw_connection_create(endpoint, parameters)
            ?: run {
                close(SseStreamException("nw_connection_create returned null"))
                return@callbackFlow
            }

        val queue = dispatch_queue_create("com.garfiec.librechat.sse.nwconnection", null)
        val parser = HttpResponseParser()
        var handled = false

        val handleError: (Throwable) -> Unit = { err ->
            if (!handled) {
                handled = true
                close(err)
                nw_connection_cancel(connection)
            }
        }

        val handleCompletion: () -> Unit = {
            if (!handled) {
                handled = true
                close(null)
                nw_connection_cancel(connection)
            }
        }

        // Recursive receive loop. Each call arms a single-shot callback; we re-arm
        // inside the callback until isComplete or an error fires. A minimum of one
        // byte is what delivers v0.8.9-rc1's 3-byte keepalive (`:\n\n`) as it
        // arrives, so it restarts the shared line parser's stall timeout on iOS as
        // it does on Android. Goes through the C shim, never
        // platform.Network.nw_connection_receive: the completion's content context
        // can be one of Network.framework's predefined contexts, which Kotlin/Native
        // mistakes for a block and throws on (see the shim).
        fun armReceive() {
            librechat_nw_connection_receive(
                connection = connection,
                minimum_incomplete_length = 1u,
                maximum_length = RECEIVE_MAX_LENGTH.toUInt(),
            ) { data, isComplete, error ->
                if (handled) return@librechat_nw_connection_receive

                if (error != null) {
                    handleError(mapNwError(error))
                    return@librechat_nw_connection_receive
                }

                if (data != null) {
                    val bytes = dispatchDataToByteArray(data)
                    if (bytes != null && bytes.isNotEmpty()) {
                        val events = parser.feed(bytes)
                        for (event in events) {
                            when (event) {
                                is HttpResponseParser.ParseEvent.HeadersComplete -> {
                                    // Must stay above the status check: a rejection is a non-2xx, so
                                    // below it the challenge is lost and it becomes a bare 302 that
                                    // SseClient retries five times before blaming the network.
                                    // Parser headers are lower-cased, and repeated lines folded into one.
                                    AccessGatewaySignal.rejection(
                                        status = event.statusCode,
                                        wwwAuthenticate = listOfNotNull(event.headers["www-authenticate"]),
                                        location = event.headers["location"],
                                        requestUrl = Url(fullUrl),
                                    )?.let {
                                        handleError(
                                            AccessGatewayException(portalUrl = it.portalUrl, signInAtServer = it.signInAtServer),
                                        )
                                        return@librechat_nw_connection_receive
                                    }
                                    if (event.statusCode !in SUCCESS_LOW..SUCCESS_HIGH) {
                                        handleError(SseHttpStatusException(event.statusCode))
                                        return@librechat_nw_connection_receive
                                    }
                                }

                                is HttpResponseParser.ParseEvent.BodyChunk -> {
                                    if (!trySend(event.bytes).isSuccess) {
                                        handleError(SseStreamException("SSE receive buffer overflow"))
                                        return@librechat_nw_connection_receive
                                    }
                                }

                                HttpResponseParser.ParseEvent.EndOfStream -> {
                                    handleCompletion()
                                    return@librechat_nw_connection_receive
                                }

                                is HttpResponseParser.ParseEvent.Error -> {
                                    handleError(SseStreamException("parser: ${event.message}"))
                                    return@librechat_nw_connection_receive
                                }
                            }
                        }
                    }
                }

                if (isComplete) {
                    handleCompletion()
                    return@librechat_nw_connection_receive
                }

                armReceive()
            }
        }

        nw_connection_set_state_changed_handler(connection) { state, error ->
            when (state) {
                nw_connection_state_ready -> {
                    val request = buildHttpRequest(
                        path = requestPath,
                        host = host,
                        port = port.toInt(),
                        secure = secure,
                        bearerToken = bearerToken,
                        customHeaders = customHeaders,
                        markers = markers,
                        gate = gate,
                    )
                    val requestBytes = request.encodeToByteArray()
                    val dispatchData = byteArrayToDispatchData(requestBytes, queue)
                    if (dispatchData == null) {
                        handleError(SseStreamException("failed to create dispatch_data for request"))
                        return@nw_connection_set_state_changed_handler
                    }
                    nw_connection_send(
                        connection = connection,
                        content = dispatchData,
                        context = NW_CONTENT_CONTEXT_DEFAULT_MESSAGE,
                        is_complete = true,
                        completion = { sendError ->
                            if (sendError != null) {
                                handleError(mapNwError(sendError))
                            } else {
                                armReceive()
                            }
                        },
                    )
                }

                nw_connection_state_failed -> {
                    val mapped = error?.let { mapNwError(it) }
                        ?: SseStreamException("nw_connection failed with no error")
                    handleError(mapped)
                }

                nw_connection_state_cancelled -> {
                    handleCompletion()
                }

                else -> {
                    // preparing / waiting / invalid — nothing to do; we wait for ready/failed
                }
            }
        }

        nw_connection_set_queue(connection, queue)
        nw_connection_start(connection)

        awaitClose {
            if (!handled) {
                handled = true
            }
            nw_connection_cancel(connection)
            // force_cancel ensures pending receives abort immediately so the
            // coroutine frame can tear down promptly.
            nw_connection_force_cancel(connection)
        }
    }

    /**
     * The request-target, cut from the URL string as built rather than read back off `NSURL`, whose
     * `path` percent-decodes: a deployment root with an escaped segment (`/my%20chat`) would
     * otherwise go out as a raw space and break the request line. Keeps the query.
     */
    private fun requestTarget(fullUrl: String): String {
        val afterScheme = fullUrl.substringAfter("://")
        val pathStart = afterScheme.indexOf('/')
        return if (pathStart < 0) "/" else afterScheme.substring(pathStart)
    }

    @Suppress("LongParameterList")
    private fun buildHttpRequest(
        path: String,
        host: String,
        port: Int,
        secure: Boolean,
        bearerToken: String?,
        customHeaders: Map<String, String>,
        markers: OpenIdMarkers?,
        gate: GateCredential?,
    ): String = buildString {
        val bracketedHost = if (':' in host) "[$host]" else host
        val defaultPort = if (secure) DEFAULT_HTTPS_PORT else DEFAULT_HTTP_PORT
        val hostHeader = if (port != defaultPort) "$bracketedHost:$port" else bracketedHost
        append("GET ").append(path).append(" HTTP/1.1\r\n")
        append("Host: ").append(hostHeader).append("\r\n")
        append("Accept: text/event-stream\r\n")
        if (bearerToken != null) {
            append("Authorization: Bearer ").append(bearerToken).append("\r\n")
        }
        append("User-Agent: ").append(LibreChatHttpClient.BROWSER_USER_AGENT).append("\r\n")
        append("Accept-Encoding: identity\r\n")
        append("Connection: close\r\n")
        // The user's gateway headers (issue #287). No host-scoping check is needed here the way the
        // Ktor plugin needs one: this connection is dialled at the snapshot's own base URL and never
        // follows a redirect, so it cannot arrive anywhere but the server the headers belong to.
        // Sanitised again inside sseCustomHeaderLines — the names reserved there are exactly the ones
        // hand-written above, so a user value can never emit a second, ambiguous copy of one.
        append(sseCustomHeaderLines(customHeaders, markers, gate))
        append("\r\n")
    }

    private fun mapNwError(error: nw_error_t): Throwable {
        val domain = nw_error_get_error_domain(error)
        val code = nw_error_get_error_code(error).toInt()
        return when (domain) {
            nw_error_domain_posix -> {
                // ECONNRESET / EPIPE / ETIMEDOUT are retryable — let SseClient's
                // exponential backoff retry loop handle them via SseStreamException.
                if (code == ECONNRESET || code == EPIPE || code == ETIMEDOUT) {
                    SseStreamException("network error (posix $code)")
                } else {
                    SseStreamException("network error (posix $code)")
                }
            }

            nw_error_domain_tls -> {
                // TLS errors (bad cert, handshake failure, pinning failure) are
                // non-retryable — the operator has to fix the cert. Wrap as a
                // plain Exception so SseClient's retry loop falls through to the
                // generic-error branch and shows a user-facing error.
                Exception("TLS error (code $code) — check the server certificate")
            }

            else -> {
                // dns, other, invalid — retryable in spirit, not worth differentiating.
                SseStreamException("nw_error domain=$domain code=$code")
            }
        }
    }

    private fun dispatchDataToByteArray(data: dispatch_data_t): ByteArray? {
        val size = dispatch_data_get_size(data).toInt()
        if (size == 0) return ByteArray(0)
        return memScoped {
            // dispatch_data_create_map returns a new contiguous dispatch_data whose
            // backing storage is guaranteed contiguous, and fills in `bufferPtr` /
            // `sizePtr` with a pointer+length into that storage. The returned
            // dispatch_data_t must outlive our read of the pointer, which it does
            // because we copy bytes out before leaving this scope.
            val sizeOut = alloc<size_tVar>()
            val bufferOut = alloc<kotlinx.cinterop.COpaquePointerVar>()
            val mapped = dispatch_data_create_map(data, bufferOut.ptr, sizeOut.ptr)
            mapped ?: return@memScoped null
            val mappedSize = sizeOut.value.toInt()
            val ptr = bufferOut.value ?: return@memScoped null
            ptr.readBytes(mappedSize)
        }
    }

    private fun byteArrayToDispatchData(bytes: ByteArray, queue: platform.darwin.dispatch_queue_t): dispatch_data_t? {
        if (bytes.isEmpty()) {
            return dispatch_data_create(null, 0u, queue, null)
        }
        return bytes.usePinned { pinned ->
            // Passing null for the destructor block tells dispatch to use
            // DISPATCH_DATA_DESTRUCTOR_DEFAULT, which copies the buffer into
            // its own allocation so we can release the pin after this call.
            dispatch_data_create(
                pinned.addressOf(0),
                bytes.size.convert(),
                queue,
                null,
            )
        }
    }

    private companion object {
        const val DEFAULT_HTTPS_PORT = 443
        const val DEFAULT_HTTP_PORT = 80
        const val RECEIVE_MAX_LENGTH = 16384
        const val SUCCESS_LOW = 200
        const val SUCCESS_HIGH = 299

        // NW_CONTENT_CONTEXT_DEFAULT_MESSAGE — passed to nw_connection_send as
        // the context argument; it represents a fresh message context. In
        // Kotlin/Native this surfaces as a global that we resolve by name at
        // link time; for our one-shot request we can pass null and let the
        // default-message context apply automatically (Apple docs confirm
        // null is equivalent to default-message for the send path).
        // Don't swap in platform.Network.NW_CONNECTION_DEFAULT_MESSAGE_CONTEXT:
        // reading it from Kotlin throws the same block-conversion NSException as
        // the receive context (see librechat_nw_connection_receive).
        val NW_CONTENT_CONTEXT_DEFAULT_MESSAGE: nw_content_context_t? = null
    }
}
