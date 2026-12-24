package com.garfiec.librechat.core.common.result

/**
 * Thrown when an access gateway in front of the server answered instead of the server itself
 * (issue #287). Distinct from a transport failure: the network is fine and the server is up — the
 * request never got past the gateway, so the fix is a credential in Settings → Account → Server
 * connection, not a retry.
 */
class AccessGatewayException(
    cause: Throwable? = null,
    /**
     * The gateway's sign-in page, when it named one (a forward-auth `Location` such as Authelia's
     * `https://auth.example.com/?rd=…`). Kept off [message]: it carries the request URL.
     */
    val portalUrl: String? = null,
    /**
     * The gateway is Cloudflare Access, signed in to by loading the server itself in a web view: Access
     * redirects it to a login URL it mints per request, and sets its session cookie on the server's
     * host on the way back. [portalUrl] is then that login URL when the response named one, to show
     * where the user signs in, never to load or store: its query is per-request.
     */
    val signInAtServer: Boolean = false,
) : Exception("Access gateway rejected the request", cause)

/**
 * The platform refused to send a request over plain HTTP to this host: iOS App Transport Security
 * allows cleartext only to local-network names and addresses. Retrying won't help; https will.
 */
class CleartextBlockedException(
    cause: Throwable? = null,
) : Exception("Cleartext HTTP is not permitted for this host", cause)

/**
 * What went wrong, coarsely. Deliberately broad: it exists so the UI can decide whether to offer a
 * retry (and, later, localize) without ever reading an exception message.
 */
enum class FailureKind {
    /** No usable connection — DNS, socket, offline. */
    Network,

    /** The request was sent but nothing came back in time. */
    Timeout,

    /** A response arrived but wasn't what the API promised: HTML, truncated JSON, wrong shape. */
    MalformedResponse,

    /**
     * The TLS handshake failed: the server's certificate is self-signed, from a private CA, expired,
     * or issued for another name. Retrying won't help. Recognised from the certificate exception
     * beneath the TLS failure: Android's own, or on iOS the [CertificateRejectedException]
     * `:core:network` maps the Darwin engine's certificate errors to. `certificateProblem()` says
     * which. The iOS SSE transport reports these as a plain `Exception`.
     */
    Tls,

    /** An access gateway intercepted the request. See [AccessGatewayException]. */
    AccessGateway,

    /** Plain HTTP to a host the platform won't send cleartext to. See [CleartextBlockedException]. */
    CleartextBlocked,

    /** The server answered with an error status and (usually) an explanation of its own. */
    Server,

    /** Anything unrecognised. */
    Unknown,
}

/**
 * User-facing failure text.
 *
 * These are hardcoded English, matching the existing convention in `LibreChatHttpClient`'s status
 * fallbacks — `:core:common` has no `composeResources`. [FailureKind] rides along on
 * [Result.Error] so a UI layer can localize by kind later without changing any of this.
 */
internal object FailureMessages {
    const val NETWORK = "Network unavailable. Check your connection."
    const val TIMEOUT = "The server took too long to respond."
    const val MALFORMED = "Unexpected response from the server."
    const val TLS = "A secure connection couldn't be made: the server's certificate is invalid " +
        "or isn't trusted by this device."
    const val TLS_UNTRUSTED = "A secure connection couldn't be made: this device doesn't trust the authority " +
        "that issued the server's certificate."
    const val TLS_EXPIRED = "A secure connection couldn't be made: the server's certificate has expired. " +
        "The server's owner needs to renew it."
    const val TLS_NOT_YET_VALID = "A secure connection couldn't be made: the server's certificate isn't valid " +
        "yet. Check this device's date and time."
    const val TLS_WRONG_HOST = "A secure connection couldn't be made: the server's certificate was issued " +
        "for a different address."
    const val TLS_AUTHORITY_CHANGED = "Not connected: a different certificate authority now vouches for this " +
        "server. Workplace networks and security apps do this to inspect traffic."
    const val TLS_IDENTITY_CHANGED = "Not connected: this server's certificate isn't the one you trusted. If you " +
        "didn't change it, someone may be intercepting this connection."
    const val TLS_CLIENT_CERT_REQUIRED = "A secure connection couldn't be made: this server requires a client certificate."
    const val TLS_CLIENT_CERT_REJECTED = "A secure connection couldn't be made: this server rejected your client certificate."
    const val GATEWAY = "Your server's access gateway rejected this request. " +
        "Check Server connection in Settings."
    const val CLEARTEXT_BLOCKED = "iOS requires https:// for this address. " +
        "Use https, or the server's local IP or .local name."
    const val UNKNOWN = "Something went wrong. Please try again."
}

/**
 * Longest server-authored message we will render. Past this it is not a sentence aimed at a person.
 */
private const val MAX_SERVER_MESSAGE_LENGTH = 200

/**
 * Above this length a message with no spaces at all is a token, a hash or a blob — never prose.
 */
private const val MAX_UNSPACED_LENGTH = 40

/**
 * Whether server-authored text is safe to put in front of a user.
 *
 * The server's own wording is genuinely useful ("Invalid credentials", "Email already registered"),
 * so it is kept — but only when it actually looks like a sentence. A gateway's HTML login page, a
 * redirect URL with a JWT in the query string, or a raw token would otherwise be rendered verbatim
 * in an error banner (issue #287).
 */
internal fun looksLikeUserMessage(message: String): Boolean {
    val trimmed = message.trim()
    return when {
        trimmed.isEmpty() || trimmed.length > MAX_SERVER_MESSAGE_LENGTH -> false
        // Markup, URLs and multi-line payloads are documents, not messages.
        trimmed.any { it == '<' || it == '>' || it == '\n' || it == '\r' } -> false
        trimmed.contains("://") -> false
        // A long unbroken run with no spaces is a token/hash, not a sentence.
        trimmed.length > MAX_UNSPACED_LENGTH && !trimmed.contains(' ') -> false
        else -> true
    }
}

/**
 * Classifies a failure by walking the cause chain.
 *
 * Matched on exception *type names* rather than the types themselves because `:core:common` sits
 * below `:core:network` and cannot see Ktor or kotlinx-serialization. That is a deliberate trade: a
 * renamed upstream exception degrades one category to [FailureKind.Unknown] — still a safe,
 * non-leaking message — whereas depending on Ktor here would invert the module graph.
 */
internal fun classifyFailure(throwable: Throwable): FailureKind {
    var current: Throwable? = throwable
    // Bounded: a malformed cause chain must not spin forever.
    repeat(TRAVERSAL_LIMIT) {
        val error = current ?: return FailureKind.Unknown
        val byType = when (error) {
            is AccessGatewayException -> FailureKind.AccessGateway
            is CleartextBlockedException -> FailureKind.CleartextBlocked
            is ApiException -> FailureKind.Server
            else -> null
        }
        if (byType != null) return byType
        val name = error::class.simpleName.orEmpty()
        when {
            name.contains("Timeout") -> return FailureKind.Timeout
            // A certificate problem fails the same way on every retry, so it isn't "the network".
            // Not SSLHandshakeException by name: Android also throws it for a reset mid-handshake
            // and for https:// against a plain-HTTP port. A rejected certificate is the
            // CertificateException beneath it, which this walk reaches next.
            name.contains("SSLPeerUnverified") ||
                name.contains("CertPath") ||
                name.contains("Certificate") -> return FailureKind.Tls
            name.contains("UnresolvedAddress") ||
                name.contains("UnknownHost") ||
                name.contains("ConnectException") ||
                name.contains("SocketException") ||
                name.contains("IOException") -> return FailureKind.Network
            name.contains("NoTransformationFound") ||
                name.contains("Serialization") ||
                name.contains("JsonConvert") ||
                name.contains("JsonDecoding") ||
                name.contains("ContentConvert") -> return FailureKind.MalformedResponse
        }
        current = error.cause?.takeIf { it !== error }
    }
    return FailureKind.Unknown
}

private const val TRAVERSAL_LIMIT = 8

/**
 * The safe, user-facing text for a [FailureKind], for callers that already know the kind. Use this
 * rather than [toSafeError] as a string lookup — that also logs at ERROR.
 */
fun FailureKind.message(): String = defaultMessage()

/**
 * The [FailureKind] of this failure, for callers that branch on it themselves. Unlike [toSafeError]
 * it doesn't log.
 */
fun Throwable.failureKind(): FailureKind = classifyFailure(this)

/** The safe, user-facing text for a [FailureKind]. */
internal fun FailureKind.defaultMessage(): String = when (this) {
    FailureKind.Network -> FailureMessages.NETWORK
    FailureKind.Timeout -> FailureMessages.TIMEOUT
    FailureKind.MalformedResponse -> FailureMessages.MALFORMED
    FailureKind.Tls -> FailureMessages.TLS
    FailureKind.AccessGateway -> FailureMessages.GATEWAY
    FailureKind.CleartextBlocked -> FailureMessages.CLEARTEXT_BLOCKED
    FailureKind.Server, FailureKind.Unknown -> FailureMessages.UNKNOWN
}
