package com.garfiec.librechat.core.common.result

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What reaches the UI when a call fails.
 *
 * The rule these pin down: an exception's own message is never user-facing. Ktor builds its
 * messages out of the request URL, so passing one through renders an access gateway's redirect —
 * query string and `meta=` JWT included — verbatim in an error banner.
 */
class SafeErrorMessageTest {

    /** The exact shape that put a JWT on screen: Ktor's type-mismatch message quoting the URL. */
    private class NoTransformationFoundException(message: String) : Exception(message)

    private class HttpRequestTimeoutException : Exception("Request timeout has expired")

    private class IOException(message: String) : Exception(message)

    private class SSLHandshakeException(message: String, cause: Throwable? = null) : Exception(message, cause)

    private class SSLPeerUnverifiedException(message: String) : Exception(message)

    private class CertificateException(message: String) : Exception(message)

    private class CertPathValidatorException(message: String) : Exception(message)

    private class SSLException(message: String) : Exception(message)

    private class ChainedCertificateException(cause: Throwable) : Exception("chain", cause)

    private class ChainedCertPathValidatorException(cause: Throwable?) : Exception("validator", cause)

    private class CertificateAuthorityChangedException : Exception("authority changed")

    private class CertificateIdentityChangedException(cause: Throwable?) : Exception("identity changed", cause)

    private class CertificateExpiredException(message: String) : Exception(message)

    private class CertificateNotYetValidException(message: String) : Exception(message)

    private val gatewayRedirectMessage =
        "Expected response body of the type 'class com.garfiec.librechat.core.model.User' " +
            "but was 'class io.ktor.utils.io.SourceByteReadChannel'\n" +
            "In response from `https://team.cloudflareaccess.com/cdn-cgi/access/login/" +
            "chat.example.com?kid=0000000000000000&meta=eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiJ9`"

    @Test
    fun `the gateway redirect message never reaches the user`() {
        val error = NoTransformationFoundException(gatewayRedirectMessage).toSafeError()

        assertEquals(FailureMessages.MALFORMED, error.message)
        assertEquals(FailureKind.MalformedResponse, error.kind)
        // The specifics that must not be on screen.
        assertFalse(error.message.orEmpty().contains("cloudflareaccess"))
        assertFalse(error.message.orEmpty().contains("meta="))
        assertFalse(error.message.orEmpty().contains("eyJ"))
        // ...but they are still recoverable for a bug report.
        assertTrue(error.exception is NoTransformationFoundException)
    }

    @Test
    fun `transport failures map to their own category`() {
        assertEquals(FailureKind.Timeout, HttpRequestTimeoutException().toSafeError().kind)
        assertEquals(FailureMessages.TIMEOUT, HttpRequestTimeoutException().toSafeError().message)

        assertEquals(FailureKind.Network, IOException("Connection reset").toSafeError().kind)
        assertEquals(FailureMessages.NETWORK, IOException("Connection reset").toSafeError().message)
    }

    @Test
    fun `a certificate failure is reported as TLS rather than as the network`() {
        val untrusted = SSLHandshakeException(
            "Trust anchor for certification path not found.",
            CertificateException("Trust anchor for certification path not found."),
        ).toSafeError()
        assertEquals(FailureKind.Tls, untrusted.kind)
        assertEquals(FailureMessages.TLS, untrusted.message)

        assertEquals(FailureKind.Tls, SSLPeerUnverifiedException("Hostname not verified").toSafeError().kind)
        // Android reports an untrusted chain with the validator's exception as the cause.
        val wrapped = RuntimeException("wrapped", CertPathValidatorException("Trust anchor not found"))
        assertEquals(FailureKind.Tls, wrapped.toSafeError().kind)
    }

    @Test
    fun `a certificate failure names its cause when the platform gave one`() {
        // Android's chain: SSLHandshakeException > CertificateException > CertPathValidatorException,
        // and for a date problem the validator's own cause is the dated exception.
        fun chain(validatorCause: Throwable?) = SSLHandshakeException(
            "handshake",
            ChainedCertificateException(ChainedCertPathValidatorException(validatorCause)),
        )

        val untrusted = chain(null).toSafeError()
        assertEquals(CertificateProblem.Untrusted, chain(null).certificateProblem())
        assertEquals(FailureMessages.TLS_UNTRUSTED, untrusted.message)

        val expired = chain(CertificateExpiredException("timestamp check failed")).toSafeError()
        assertEquals(FailureKind.Tls, expired.kind)
        assertEquals(FailureMessages.TLS_EXPIRED, expired.message)

        val notYet = chain(CertificateNotYetValidException("timestamp check failed")).toSafeError()
        assertEquals(FailureMessages.TLS_NOT_YET_VALID, notYet.message)

        val wrongHost = SSLPeerUnverifiedException("Hostname example.com not verified").toSafeError()
        assertEquals(FailureMessages.TLS_WRONG_HOST, wrongHost.message)

        val ios = CertificateRejectedException(CertificateProblem.NotYetValid, RuntimeException("darwin"))
        assertEquals(FailureKind.Tls, ios.toSafeError().kind)
        assertEquals(FailureMessages.TLS_NOT_YET_VALID, ios.toSafeError().message)
        assertEquals(FailureMessages.TLS, CertificateRejectedException(problem = null).toSafeError().message)

        // The app's own refusals for a changed certificate, named so they can be read the same way.
        val authority = SSLHandshakeException("handshake", CertificateAuthorityChangedException())
        assertEquals(CertificateProblem.AuthorityChanged, authority.certificateProblem())
        assertEquals(FailureMessages.TLS_AUTHORITY_CHANGED, authority.toSafeError().message)
        val identity =
            SSLHandshakeException("handshake", CertificateIdentityChangedException(ChainedCertPathValidatorException(null)))
        assertEquals(CertificateProblem.IdentityChanged, identity.certificateProblem())

        val clientRequired = CertificateRejectedException(CertificateProblem.ClientCertificateRequired)
        assertEquals(FailureKind.Tls, clientRequired.toSafeError().kind)
        assertEquals(FailureMessages.TLS_CLIENT_CERT_REQUIRED, clientRequired.toSafeError().message)

        val clientRejected = CertificateRejectedException(CertificateProblem.ClientCertificateRejected)
        assertEquals(FailureKind.Tls, clientRejected.toSafeError().kind)
        assertEquals(FailureMessages.TLS_CLIENT_CERT_REJECTED, clientRejected.toSafeError().message)
    }

    @Test
    fun `a bare SSLException is neither a certificate problem nor the network`() {
        // What Android throws for https:// against a plain-HTTP port. The network is fine, so it
        // must not read as "Network unavailable".
        val error = SSLException("Unable to parse TLS packet header").toSafeError()

        assertEquals(FailureKind.Unknown, error.kind)
    }

    @Test
    fun `a handshake that failed without a certificate verdict is not a certificate problem`() {
        // https:// against a plain-HTTP port, and a reset mid-handshake: both retryable or a URL fix.
        val wrongPort = SSLHandshakeException("SSL handshake aborted: WRONG_VERSION_NUMBER").toSafeError()
        assertEquals(FailureKind.Unknown, wrongPort.kind)

        val reset = SSLHandshakeException("Read error", IOException("Connection reset by peer")).toSafeError()
        assertEquals(FailureKind.Network, reset.kind)
    }

    @Test
    fun `an access gateway rejection is its own actionable category`() {
        val error = AccessGatewayException().toSafeError()

        assertEquals(FailureKind.AccessGateway, error.kind)
        assertEquals(FailureMessages.GATEWAY, error.message)
    }

    @Test
    fun `cleartext the platform refuses is its own category with a message that names https`() {
        val error = IllegalStateException("outer", CleartextBlockedException()).toSafeError()

        assertEquals(FailureKind.CleartextBlocked, error.kind)
        assertEquals(FailureMessages.CLEARTEXT_BLOCKED, error.message)
        assertTrue(error.message!!.contains("https://"))
    }

    @Test
    fun `a structured upload rejection surfaces the server's own reason`() {
        // v0.8.8-rc1 (upstream 5e464bc9): multer file-filter rejections carry statusCode + a
        // {message} body instead of collapsing to a bare 500, so the reason ("Unsupported file
        // type: <mime>", "No file provided") must reach the upload surfaces verbatim. Every
        // upload path renders Result.Error.message, so this seam is the whole contract.
        val unsupported = ApiException(
            statusCode = 415,
            message = "Unsupported file type: application/x-msdownload",
            body = """{"message":"Unsupported file type: application/x-msdownload"}""",
            serverAuthored = true,
        ).toSafeError()
        assertEquals("Unsupported file type: application/x-msdownload", unsupported.message)
        assertEquals(FailureKind.Server, unsupported.kind)

        val noFile = ApiException(
            statusCode = 400,
            message = "No file provided",
            serverAuthored = true,
        ).toSafeError()
        assertEquals("No file provided", noFile.message)
    }

    @Test
    fun `a server-authored rejection that is not prose still falls back to safe copy`() {
        // The screen stays in force on the new 400/415 bodies: a gateway or proxy putting a
        // document where the reason belongs must not render it.
        val error = ApiException(
            statusCode = 415,
            message = "<html><body>Blocked</body></html>",
            serverAuthored = true,
        ).toSafeError()
        assertEquals(FailureMessages.UNKNOWN, error.message)
    }

    /** The classifier walks the chain — Ktor wraps the interesting exception more often than not. */
    @Test
    fun `a wrapped cause is still classified`() {
        val wrapped = IllegalStateException("outer", HttpRequestTimeoutException())

        assertEquals(FailureKind.Timeout, wrapped.toSafeError().kind)
    }

    /** A self-referencing cause chain must not hang the classifier. */
    @Test
    fun `a cyclic cause chain terminates`() {
        val cyclic = object : Exception("loops") {
            override val cause: Throwable get() = this
        }

        assertEquals(FailureKind.Unknown, cyclic.toSafeError().kind)
    }

    @Test
    fun `useful server wording survives`() {
        listOf("Invalid credentials", "Email already registered", "Too many requests. Try later.")
            .forEach { serverText ->
                val error = ApiException(
                    statusCode = 400,
                    message = serverText,
                    serverAuthored = true,
                ).toSafeError()
                assertEquals(serverText, error.message)
                assertEquals(FailureKind.Server, error.kind)
            }
    }

    @Test
    fun `server text that is not a message falls back`() {
        val hostile = listOf(
            "<html><body>Sign in to continue</body></html>",
            "https://gateway.example.com/login?token=eyJhbGciOiJIUzI1NiJ9",
            "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiIsImtpZCI6IjQ4MmYxNTFkMTA3NzE4OGU1ODc0N2VkODl9",
            "a".repeat(500),
            "line one\nline two",
        )
        hostile.forEach { body ->
            val error = ApiException(
                statusCode = 500,
                message = body,
                serverAuthored = true,
            ).toSafeError()
            assertEquals(FailureMessages.UNKNOWN, error.message, "should not render: $body")
        }
    }

    /**
     * The app's own wording is trusted outright — several deliberate in-app messages run close to
     * the screening length limit, and silently swallowing one would be worse than the leak this
     * screen exists to stop.
     */
    @Test
    fun `app-authored text is never screened however long it is`() {
        val longAppMessage = "Server returned an unexpected response when starting the chat. " +
            "This usually indicates a backend version incompatibility — please check that the " +
            "server is running a supported LibreChat release, and that no proxy is rewriting it."
        val error = ApiException(statusCode = 200, message = longAppMessage).toSafeError()

        assertEquals(longAppMessage, error.message)
    }

    @Test
    fun `the message gate accepts prose and rejects payloads`() {
        assertTrue(looksLikeUserMessage("Invalid credentials"))
        assertTrue(looksLikeUserMessage("Access denied"))
        // Exactly at the unspaced limit, still fine.
        assertTrue(looksLikeUserMessage("a".repeat(40)))

        assertFalse(looksLikeUserMessage(""))
        assertFalse(looksLikeUserMessage("   "))
        assertFalse(looksLikeUserMessage("a".repeat(41)))
        assertFalse(looksLikeUserMessage("see <b>here</b>"))
        assertFalse(looksLikeUserMessage("go to https://example.com"))
    }
}
