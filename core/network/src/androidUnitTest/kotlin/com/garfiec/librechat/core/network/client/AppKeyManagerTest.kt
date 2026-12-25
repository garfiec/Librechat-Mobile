package com.garfiec.librechat.core.network.client

import com.garfiec.librechat.core.common.result.CertificateProblem
import com.garfiec.librechat.core.common.result.CertificateRejectedException
import com.garfiec.librechat.core.model.server.ClientCertificateImportError
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

@OptIn(ExperimentalEncodingApi::class)
class AppKeyManagerTest {

    @Test
    fun `importPkcs12 validates password, unprotected bundles, invalid files, and size cap`() {
        val store = ClientCertificateStore()

        assertThat(store.importPkcs12("chat.example.com:443", CLIENT_P12, "wrong"))
            .isEqualTo(ClientCertificateImportError.WrongPassword)
        assertThat(store.importPkcs12("chat.example.com:443", "not a p12".encodeToByteArray(), ""))
            .isEqualTo(ClientCertificateImportError.InvalidFile)
        assertThat(store.importPkcs12("chat.example.com:443", ByteArray(ClientCertificateStore.MAX_PKCS12_BYTES + 1), ""))
            .isEqualTo(ClientCertificateImportError.FileTooLarge)

        assertThat(store.importPkcs12("chat.example.com:443", CLIENT_P12, "secret")).isNull()
        val stored = store.forEndpoint("chat.example.com", 443)
        assertThat(stored?.summary?.subject).isEqualTo("alice@example.com")
        assertThat(stored?.summary?.issuer).isEqualTo("Test Client CA")

        assertThat(store.importPkcs12("open.example.com:443", CLIENT_NO_PASS_P12, "")).isNull()
        assertThat(store.forEndpoint("open.example.com", 443)?.summary?.subject).isEqualTo("alice@example.com")
    }

    @Test
    fun `a file this Android version can't decrypt isn't called a wrong password or an invalid file`() {
        // The text of the IOExceptions Android 11's PKCS12 key store throws.
        assertThat(
            classifyPkcs12Error(
                IOException(
                    "exception decrypting data - java.security.NoSuchAlgorithmException: " +
                        "1.2.840.113549.1.5.12 SecretKeyFactory not available",
                ),
            ),
        ).isEqualTo(ClientCertificateImportError.UnsupportedEncryption)
        assertThat(
            classifyPkcs12Error(IOException("PKCS12 key store mac invalid - wrong password or corrupted file.")),
        ).isEqualTo(ClientCertificateImportError.WrongPassword)
    }

    @Test
    fun `an identity whose certificate was replaced while it loaded is not reused`() {
        val endpoint = "chat.example.com:443"
        val store = ClientCertificateStore()
        val summary = summarizeCertificate(CLIENT_CA_DER)!!
        val old = identity(CLIENT_P12, "secret")
        val new = identity(OTHER_CLIENT_P12, "other")
        val keyManager = AppKeyManager(store) { alias ->
            if (alias == "old") {
                store.bindSystemAlias(endpoint, "new", summary)
                old
            } else {
                new
            }
        }
        store.bindSystemAlias(endpoint, "old", summary)

        keyManager.identityForEndpoint(endpoint)

        assertThat(keyManager.identityForEndpoint(endpoint)).isSameInstanceAs(new)
    }

    @Test
    fun `a socket with no handshake session yet gets the certificate of the server it was opened for`() {
        val store = ClientCertificateStore()
        store.importPkcs12("chat.example.com:8443", CLIENT_P12, "secret")
        val keyManager = AppKeyManager(store)
        val socket = mockk<SSLSocket> { every { handshakeSession } returns null }
        val other = mockk<SSLSocket> { every { handshakeSession } returns null }
        keyManager.rememberPeer(socket, "chat.example.com", 8443)
        keyManager.rememberPeer(other, "chat.example.com", 443)

        assertThat(keyManager.chooseClientAlias(arrayOf("EC", "RSA"), null, socket)).isEqualTo("chat.example.com:8443")
        assertThat(keyManager.chooseClientAlias(arrayOf("EC", "RSA"), null, other)).isNull()
    }

    @Test
    fun `a certificate added under a typed address is found from how OkHttp names that host`() {
        listOf("https://münchen.example", "https://[2001:DB8:0:0:0:0:0:1]:8443", "https://Chat.Example.com").forEach { typed ->
            val connected = typed.toHttpUrl()
            assertThat(CertificateTrustRegistry.httpsEndpointKey(typed))
                .isEqualTo(CertificateTrustRegistry.endpointKey(connected.host, connected.port))
        }
        assertThat(CertificateTrustRegistry.httpsEndpointKey("https://münchen.example")).isEqualTo("xn--mnchen-3ya.example:443")
    }

    private fun identity(p12: ByteArray, password: String) =
        (loadPkcs12Identity(p12, password) as Pkcs12LoadResult.Loaded).identity

    @Test
    fun `live mTLS handshake enforces per-endpoint client cert, rejection, and removal eviction`() {
        val server = startMtlsServer()
        try {
            val endpoint = "127.0.0.1:${server.port}"
            val trustStore = ServerTrustStore()
            val clientStore = ClientCertificateStore()
            val keyManager = AppKeyManager(clientStore)
            val trustManager = trustManagerFor(server.serverCaDer)
            val socketFactory = AppTrustSocketFactory(trustManager, trustStore, keyManager, clientStore)
            val pool = okhttp3.ConnectionPool().also { p ->
                clientStore.onChanged { p.evictAll() }
            }
            val client = OkHttpClient.Builder()
                .sslSocketFactory(socketFactory, trustManager)
                .connectionPool(pool)
                .addInterceptor(ClientCertErrorInterceptor(keyManager.challenges))
                .build()
            val url = "https://127.0.0.1:${server.port}/ping"

            // 1. No client cert -> rejected as ClientCertificateRequired.
            assertThat(rejection(client, url)).isEqualTo(CertificateProblem.ClientCertificateRequired)

            // 2. Client cert bound to a DIFFERENT port must NOT be presented to this server.
            assertThat(clientStore.importPkcs12("127.0.0.1:${server.port + 1}", CLIENT_P12, "secret")).isNull()
            assertThat(rejection(client, url)).isEqualTo(CertificateProblem.ClientCertificateRequired)

            // 3. Client cert signed by an untrusted CA -> rejected as ClientCertificateRejected.
            assertThat(clientStore.importPkcs12(endpoint, OTHER_CLIENT_P12, "other")).isNull()
            assertThat(rejection(client, url)).isEqualTo(CertificateProblem.ClientCertificateRejected)

            // 4. Valid client cert for this endpoint -> handshake succeeds and server sees CN=alice@example.com.
            assertThat(clientStore.importPkcs12(endpoint, CLIENT_P12, "secret")).isNull()
            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                assertThat(response.code).isEqualTo(200)
                assertThat(response.body.string()).isEqualTo("CN=alice@example.com")
            }

            // 5. Removing the client cert evicts pooled connections & TLS sessions -> next call fails.
            clientStore.remove(endpoint)
            assertThat(rejection(client, url)).isEqualTo(CertificateProblem.ClientCertificateRequired)
        } finally {
            server.close()
        }
    }

    @Test
    fun `classifyClientCertSslException distinguishes missing vs rejected alerts and ignores unrelated errors`() {
        assertThat(
            classifyClientCertSslException(
                SSLException("Read error: TLSV13_ALERT_CERTIFICATE_REQUIRED"),
                ClientCertChallenge.RequestedWithoutCert,
            ),
        ).isEqualTo(CertificateProblem.ClientCertificateRequired)
        assertThat(
            classifyClientCertSslException(
                SSLException("Read error: SSLV3_ALERT_BAD_CERTIFICATE"),
                ClientCertChallenge.PresentedCert,
            ),
        ).isEqualTo(CertificateProblem.ClientCertificateRejected)
        assertThat(
            classifyClientCertSslException(
                SSLException("SSL handshake aborted: WRONG_VERSION_NUMBER"),
                null,
            ),
        ).isNull()
    }

    private class MtlsTestServer(
        val port: Int,
        val serverCaDer: ByteArray,
        private val socket: SSLServerSocket,
        private val worker: Thread,
    ) : AutoCloseable {
        override fun close() {
            runCatching { socket.close() }
            worker.join(2_000)
        }
    }

    private fun startMtlsServer(): MtlsTestServer {
        val serverKeyStore = KeyStore.getInstance("PKCS12").apply {
            load(SERVER_P12.inputStream(), "serverpass".toCharArray())
        }
        val alias = serverKeyStore.aliases().nextElement()
        val serverCaDer = (serverKeyStore.getCertificateChain(alias).last() as X509Certificate).encoded

        val clientTrustStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            val ca = CertificateFactory.getInstance("X.509")
                .generateCertificate(CLIENT_CA_DER.inputStream()) as X509Certificate
            setCertificateEntry("client-ca", ca)
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(serverKeyStore, "serverpass".toCharArray())
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(clientTrustStore)
        }
        val ctx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, tmf.trustManagers, null) }
        val serverSocket = (ctx.serverSocketFactory.createServerSocket(0, 16, InetAddress.getByName("127.0.0.1")) as SSLServerSocket)
            .apply { needClientAuth = true }

        val started = CountDownLatch(1)
        val worker = thread(name = "mtls-test-server", isDaemon = true) {
            started.countDown()
            while (!serverSocket.isClosed) {
                val client = try {
                    serverSocket.accept() as SSLSocket
                } catch (_: Exception) {
                    break
                }
                thread(isDaemon = true) {
                    client.use { sock ->
                        try {
                            sock.startHandshake()
                            val peer = (sock.session.peerCertificates.firstOrNull() as? X509Certificate)
                                ?.subjectX500Principal?.name.orEmpty()
                            val reader = BufferedReader(InputStreamReader(sock.inputStream))
                            while (true) {
                                val line = reader.readLine() ?: break
                                if (line.isEmpty()) break
                            }
                            val body = peer.encodeToByteArray()
                            val resp = "HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                            sock.outputStream.write(resp.encodeToByteArray())
                            sock.outputStream.write(body)
                            sock.outputStream.flush()
                        } catch (_: Exception) {
                            // Handshake failures are the point of most calls; the client asserts on them.
                        }
                    }
                }
            }
        }
        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue()
        return MtlsTestServer(serverSocket.localPort, serverCaDer, serverSocket, worker)
    }

    /** OkHttp only delivers IOExceptions safely, so the problem rides as the cause. */
    private fun rejection(client: OkHttpClient, url: String): CertificateProblem? {
        val e = assertThrows(SSLHandshakeException::class.java) {
            client.newCall(Request.Builder().url(url).build()).execute().close()
        }
        return (e.cause as? CertificateRejectedException)?.problem
    }

    private fun trustManagerFor(caDer: ByteArray): X509TrustManager {
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            val ca = CertificateFactory.getInstance("X.509").generateCertificate(caDer.inputStream()) as X509Certificate
            setCertificateEntry("server-ca", ca)
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ks) }
        return tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    private companion object {
        // Test-only EC PKCS#12 fixtures (valid until 2126).
        val SERVER_P12 = Base64.decode(
            "MIIF7AIBAzCCBaIGCSqGSIb3DQEHAaCCBZMEggWPMIIFizCCBEIGCSqGSIb3DQEHBqCCBDMwggQvAgEAMIIEKAYJKoZIhvcNAQcB" +
                "MFcGCSqGSIb3DQEFDTBKMCkGCSqGSIb3DQEFDDAcBAjS0rpg0XaSVQICCAAwDAYIKoZIhvcNAgkFADAdBglghkgBZQMEASoEEM5p" +
                "6E/ViHGMSXUV/bbTz0iAggPAL014q6aTsgfK96chg9O4Tpi8pxgh7M1DejJ43jQxsKZ+MgZ5pgD0KVtoBwhtSN3AptYIMH7MjfeH" +
                "8OyAUC0IM4mjEyR0Jjh8sB0jtTJeg1TGJT7Yi8jU+ZM+Ct5nSq//6fWljsOblV9ZVLOGxDg0C7X0ZFkSVf2WmPxssney6lYAh0AN" +
                "Gcve91zZVe0v05uCL15wps+he//WWC1QreS9/e/v2JWCBsOoj0qT1TZV1vv21sPIXkkTow4Mv5APTcXb8X169k8KmswhZZyM8bry" +
                "q0o7sghgZjAFU+p6chBVRTbNW1fzNSrMr48+bL8X2nXqRdt4Mb1q2KnRa1Hcv3X1a/HOphwKiFfX2hILXruHVbnM7Uar9t0gkWjv" +
                "Msn/7dEAOKaFjZSP2N9jh6YyzHz6Y0ZkogMfK+IOTVQFzFX7Jg75dTRUnRIHxi30nYu1p5fl+ExrMTqJb2KYEajoqIXK644juvUS" +
                "Hl1zGB/hfgJwQG7q57ajU4vRUkI5KWVd4EhJmx1T/rQ+Q/M6af0OBeO3NfpgbRXDUWeU0G0lp/tBTwzFczeAOBgIytKNiGScWKOD" +
                "6+qYwWuQ1f+I5xfCG5PUfV8aAYhrHj3WKI3Y0+yPjguAZHBVUN8pMFCre9RFVCg5ClKBTlfcrasy5LoGkTxnjBhorIT3gVaBDnKj" +
                "KbrtmXOId4qju51QdL5HbHD2aR3xrjZOL03FOvYPyv8ugw1odklC1y+1UiIka5kM3iBXgFSrTCN38ifk3MaljNC/dLHK59SKRA42" +
                "yoAaB4zHGNuiDvWMCDoPeqNN78LerWmreRQEn9L7RIiBGjeSVCxYf9eMhEFEVWr6gd/vn6FouspQF5ooss72p7R4mfgIXiUjXuz3" +
                "hbhAjhkbdSSfGG3bsqfC8Ue1Eafy8izcFLPtFSgwz0aeMUkow2zUerBOuDJcVZc+29P3uHQTtTjxkPyhIXkTQrefoP348i2al6RN" +
                "CUg+pMOREcaSLFMZ5tIY/fe9m6VrgohZei0hwLEg46KA0U1zJ2HchIdXtG5TO1dLlD6SR1bZIKVWUuXuxXJmLzfdPq7LHEcf48bA" +
                "2syQMDTvvmEH69FFcuWu3HYK7ZpA2K1vhkpZ5jEXzdUG9FM3xFQy2M+YZiXsrm1RiJ21YzNOj0c1nP28phx/DfTGFbnXWDeQstWr" +
                "QGeLGcmCWdpkdeStpExEfQwr/mpXjDjPR3xnwIT+DsIEgrFypuIB7mu9dGgwiUJqPPgh2yzCM8DPIwFjE4pQljyIHr82HtOZccyV" +
                "39m8MIIBQQYJKoZIhvcNAQcBoIIBMgSCAS4wggEqMIIBJgYLKoZIhvcNAQwKAQKgge8wgewwVwYJKoZIhvcNAQUNMEowKQYJKoZI" +
                "hvcNAQUMMBwECAEjZtQU4zgxAgIIADAMBggqhkiG9w0CCQUAMB0GCWCGSAFlAwQBKgQQ1FGw8uV2LiHoKHxIgANoMASBkLy4j2KD" +
                "eZQUbIhbzDlfOXp7m1Kv/VRhQbABeuhjgIuWuewoND7mPcXWx2HcONv085hX7JPPFf6udCh/3nfW98NcDaO9CVsMHyz6c3hwmk0k" +
                "LfQtwx/lSvGz5+spnXxKCNoaQcU0mZPyNF4CFIPO0DLBqKCmgnO05F5siXuWCQyftowuyVggXFcaJvka50gmszElMCMGCSqGSIb3" +
                "DQEJFTEWBBTEnzICaNjkwOXBV/6kGK58bEkczzBBMDEwDQYJYIZIAWUDBAIBBQAEIBK69aLXSJpodZyRfw9ailNuMTTC8EAko/jw" +
                "9HRLr9i0BAi63KKLLPqR4AICCAA=",
        )
        val CLIENT_CA_DER = Base64.decode(
            "MIIBijCCAS+gAwIBAgIUEaKb2pkJtvmVvi6nEGteOFo6RiowCgYIKoZIzj0EAwIwGTEXMBUGA1UEAwwOVGVzdCBDbGllbnQgQ0Ew" +
                "IBcNMjYxMjI0MTAyMDAyWhgPMjEyNjExMzAxMDIwMDJaMBkxFzAVBgNVBAMMDlRlc3QgQ2xpZW50IENBMFkwEwYHKoZIzj0CAQYI" +
                "KoZIzj0DAQcDQgAE33GkFQE1axt43kJQGIbyf6N1DxJhCqv5SdaT9uJgGQ+iM4giiYcnD9mCd1f0bhdL1WmJXSQOAswPQ5j6DNfx" +
                "s6NTMFEwHQYDVR0OBBYEFNqGTltWqwE6ZJ/xmmNB5x2P3dzrMB8GA1UdIwQYMBaAFNqGTltWqwE6ZJ/xmmNB5x2P3dzrMA8GA1Ud" +
                "EwEB/wQFMAMBAf8wCgYIKoZIzj0EAwIDSQAwRgIhAIsWsWWvUbI+KOCr+NQWIkm9t9DmSoxsKHlfNji8R9g9AiEAg3Ish6SPPjQV" +
                "hR+/sNXfqf7BwcOGCpUYHJUValj+W/U=",
        )
        val CLIENT_P12 = Base64.decode(
            "MIIF3AIBAzCCBZIGCSqGSIb3DQEHAaCCBYMEggV/MIIFezCCBDIGCSqGSIb3DQEHBqCCBCMwggQfAgEAMIIEGAYJKoZIhvcNAQcB" +
                "MFcGCSqGSIb3DQEFDTBKMCkGCSqGSIb3DQEFDDAcBAiHsLSSrGKOkQICCAAwDAYIKoZIhvcNAgkFADAdBglghkgBZQMEASoEEPOY" +
                "2+UUqKQjo+b0bpF19g+AggOwan2IdY9PSkhoyz5A/YYiZAILutKRbIzjWbT6r0gDLHiNse0NmN3YOe18e7JfHczBRP3nj1bO2Ffo" +
                "1JIlCbgfTBw9JapF5exQpUG/wVOB5ewVcFz7FFBH4NQc3JQ07Fsq9qZYv8EAT7rsMzpNskxJM5NnRM7x5UAfXmjAVgezuzjPnjsF" +
                "ccsHRE8XZ0nyKLxzY+pGsi2+yXx3NFDOi40qJzRc7foJMtWoMsKcEPGyikfpKUpZhFDd4XQ1n2ctvrTlRkp+MJ1naI9+IZR8wOJT" +
                "r+RHkjCAUPi9BFdfVPihxBTpUIzt/Gd02oPs3dnuUBIFGww/dmbQFglpKA6nBkAz/y/1vtcGqOKQE30t+0QbZYvkgNnTO1a+c9OX" +
                "dUHrecT10sUHWuFdZpSnuYjI6NxZJDEjbOS4kn37xLFthKrmoGOAZ0lNm76WGgSMFH07D8hycGfcxYTsNBwua+idTy4nQfxfoJgI" +
                "vw4iPNzqHElx4THJkNHS5euBRYUoWODIfRC9hawX6E9itWuoFnkDWrshHyPx9kBTxleJiTS09lz/HexyNrXkE+ZN7ry2cLIpiHcd" +
                "h9MXj3bxp9QVCOSCrwgKtTJJEaTLDzV1mD/DhEi4lRHBqxN53h6lOoCgAXUXpjG8z+WEeTB7P8rcw5s8xl2bogQHJB+iLRz5bM8h" +
                "yirK6hna4n0i+nt09T4aC8tFSRqLrj4/7lgeEUdnGbh1VtYhxfj7TyGBfZ5WTyZNetpjM6iO8XJ7W7yv4E3sGNarULtjjB8Zo/Zl" +
                "OdXCm5vJOOuHM8OdFzY8T9aLYLz0q2CqcSW8UNBhwR6pQ6R5nsw4xJ0JnvxEw+jMqx2EredNiCWocx17sP/E69KLu0KHLgcbiw+k" +
                "i6WsRsYG63SHGq2aWt0v9l2CVHGNiD8ynXvEtbn1ytlIsHxUMZNwBUfaPTl1pcb/vURQRnECzk8WV4gx7KUOjb//XtH784l6FsTM" +
                "7MRQzDoeNOd/Ipg+dQaf7mng+nqMbBhEE1cLcx8GSZxFY6eSBD7bBb3EDjLoVdB5qordnOyyrnqPyN7869XzyS82Eca1IIdPv7DA" +
                "f33yhgUddj3v/KU7xIfFNJXXZejWUqISiuR1x97y89HuGkWES42iHOPGNCjxZZTB83XZ3NTIXjudc3gbjeKAenG/Sie73bsBHyHB" +
                "jyTCbC/g9CPYT+ECJZFKOr4p4NlraeXxosegue2ijY1/nc3sGb4850VB3GY6S5GjH2jSpEcJqzn6ywAvlgswggFBBgkqhkiG9w0B" +
                "BwGgggEyBIIBLjCCASowggEmBgsqhkiG9w0BDAoBAqCB7zCB7DBXBgkqhkiG9w0BBQ0wSjApBgkqhkiG9w0BBQwwHAQIxRNyqUik" +
                "3lICAggAMAwGCCqGSIb3DQIJBQAwHQYJYIZIAWUDBAEqBBB/3vbM8NtVAji8wvM8qK0iBIGQFgf0lekgTpyuEKFc+NUDzU8Csg1D" +
                "2xEnvdSJSFqWByfSBWHzvMTA9IXagsjDO2sptyWqcncM4H8z1+yo0nbler9tEyVLjOa2c9fjxjsWgtInhneXOWb4u6E5I5ZJCj5g" +
                "hqIl/ZWEvrNmqhfjfKNIo2Wm0Cr/KTkBDTO1WUA0NpnmP4iRC7o+rtW1QaDRi+jsMSUwIwYJKoZIhvcNAQkVMRYEFFrERIoHBnAN" +
                "N3z94z363W8LJHweMEEwMTANBglghkgBZQMEAgEFAAQgGXi/D3DsgIUStb1BXJjP5FLTTwJgbpwgYN+Zxe0sWNAECI+JB1C7/t99" +
                "AgIIAA==",
        )
        val CLIENT_NO_PASS_P12 = Base64.decode(
            "MIIF3AIBAzCCBZIGCSqGSIb3DQEHAaCCBYMEggV/MIIFezCCBDIGCSqGSIb3DQEHBqCCBCMwggQfAgEAMIIEGAYJKoZIhvcNAQcB" +
                "MFcGCSqGSIb3DQEFDTBKMCkGCSqGSIb3DQEFDDAcBAi3dKbaTdZSbgICCAAwDAYIKoZIhvcNAgkFADAdBglghkgBZQMEASoEEMBX" +
                "0kyBi3sVra8htSlA0QKAggOwM6DoiUC1ZrTLgNY6y41TP+Jxi0hyw9vOUo93lc0vW9IfG0mU2ssWs3rYlrjvtxNep/GOIDmIQEQZ" +
                "08JimMBTWbkrOMSY8SkhnkgDWT3bxCaYM9ivWBo8ymASufpqCig8EzGE3/MOIMztyf5mPAh5/eTNYmLBxq7I1hjVgwdEylU6TWIj" +
                "ui4Sq9/1zcTFSwhRvtPadWglx0nyX3UQHKFvvoq21K/yaAjQRvJUViWod7lYIc34HMcyoKbHM1BnbLsHkMRknmbwMO3puCu/0X5h" +
                "MdIQdIUbPNNwDJHZDtQ5XmY3SLTeqV3apxRbr0rBc4p6L0waMxnF3OFhzJFR7v8h4le3e509zM2kTARwUHA5v0c1oCrKqjsDgdN5" +
                "1ZMmL1aUe+mHgxQLAhSKqGun74Tj4SZpXr9RLCq/9pFjXIIpVcA3yj3WudMLhvWk0bqqIlrTLYVPG53fZwupbDumgGel63/smZgq" +
                "O2KypJe9wdHItBJvE7XWxYpw1UpjHA+/IjSvIdBId6rSnHqF+GnNBXfcS4sQhgEhzd47yk9iKjF+ufM18fem+H0xKJxqFghvPjvN" +
                "1PNRCPX9nDdcgkLUkq9t+sEpQTDGlR7BxtDxQhaP1Fx75uDBt+mXlSHPTd7mhrCVe9LgsphuwDgBFugYvJ4epCOqEKkxvVsHtl94" +
                "vTFsS+kMHS/U50hzhfWsCzswtUyMNUI3/VA5a3Eb1uLIWU8glrB7/vart+/V89oPlP/ovLVO1Ktb6rniyr1RI1CqEDsBx1AW7T4T" +
                "Q4Kn90ffThCRUCWuuORh29IUoOHWK6dnAYJkFM5vGxmIgT0dpkAptZXU1cm/FAr0JSB6+cECCzd0P0q9KmRcSKMOXTAa4jzagsb5" +
                "/Y7v8jYNd2o9wor0QYPXYrvj6p4Feym5ddSpn3jlnTyCuqgmjm+V2u0z1LyQNzSIbXYykjaP/pxMOq8jHnew+r1LiZpo5xQCFf2Y" +
                "4ykAZ5OpoU/V+gw0iUJFkiAe14DYFOGCA05ntaEvLwxw3NPB2F3olh1IIgXkg9vwRtCjCHLIy2IaSHK3PxiKO1ZyXG7z8IZBAYsC" +
                "065pu1QLQhedbrjOdiAA+qOsmnjjQMYnmhhlh8iilw9c2aaUKSowLGGZ7ij7CeJ9THQ3VVXq6Wf9Xt/0ldZ8B49qoOPLpRw9MBiZ" +
                "yvyN1SgH2Qu0GevXktcOQLK4LxD1i1z+DM2I7izUIFUvbhxMlfSVrXTZ6FBaNZ2zb5yLA3flzkpKt7fx4rowggFBBgkqhkiG9w0B" +
                "BwGgggEyBIIBLjCCASowggEmBgsqhkiG9w0BDAoBAqCB7zCB7DBXBgkqhkiG9w0BBQ0wSjApBgkqhkiG9w0BBQwwHAQIaDOgchk5" +
                "du4CAggAMAwGCCqGSIb3DQIJBQAwHQYJYIZIAWUDBAEqBBD+afZzPmK2El3rcV7AO7J8BIGQdaF2r+HkEVc0C2ts/jQUtYmlAp5B" +
                "HWYzW6CJrTWLMv4yh9qFSSizzYaZdonO0Rv/K27ea+ptwMEvloIM4/1nojCy1BHlf7GqhAkAsubDuIrmXzPBlwH6Hpou6hOnpTAh" +
                "HsGlj9UE/LC7mrK2equN+IqIRDqDcSTSeHJlsFoVW5HnfcnZ8sN7o8QSOkLE1bI4MSUwIwYJKoZIhvcNAQkVMRYEFFrERIoHBnAN" +
                "N3z94z363W8LJHweMEEwMTANBglghkgBZQMEAgEFAAQgXLMGlcuJhL/qkCZeZwUCppGVr3b+NBtL9At5IE8EuKkECNGT5FVuil6y" +
                "AgIIAA==",
        )
        val OTHER_CLIENT_P12 = Base64.decode(
            "MIIEHAIBAzCCA9IGCSqGSIb3DQEHAaCCA8MEggO/MIIDuzCCAnIGCSqGSIb3DQEHBqCCAmMwggJfAgEAMIICWAYJKoZIhvcNAQcB" +
                "MFcGCSqGSIb3DQEFDTBKMCkGCSqGSIb3DQEFDDAcBAi5Pq5crovmwAICCAAwDAYIKoZIhvcNAgkFADAdBglghkgBZQMEASoEEIWw" +
                "G2Hm9K7WZA6hNmurxZSAggHwoSFNcWA1riXEaQ49qhWcmleK16ty65ysS3w4zzxZBKtyQbLlE2PkrM8bwD/SAryWdqF1nkZ//TQ8" +
                "Ntkaj5NpZmnj1S2DoyGkF5yS/ll/GFD1xZizryHr/n3yVJ2Xe3su6O7lH7rsyY9J6vzYRip7heMADzawuJm7ZIsr5i8+1e0tEK7J" +
                "2MkhYH/B+NzPAioXGd+bH8VXypo1mgq0dBZDuzWl08Aeji5l8sd12BNvd4yRo4/LcGTtst7wSFNtVEcljCGm4Q3NC8sJHt970tyn" +
                "/VLlDM/ZQqiXsZehposOLZRfXgJBekBXW4hOZ9yNs6M98onGZ0z5vCgxefhTFjJmULEt4OzHLMoFW08JHqP3tHb2oRelx+Ulrq3z" +
                "mvFmcHGAzBSSyeZ06DRJj0jgricpgHvtGCDWwHLv0Kk/d0239kKqGEyr5mH9hLylbjN0Lk13rf52gCFIKMplSjaU5rE0lCI+5cB+" +
                "pOQ+IrQVzf5OZck4dPRevoa20hc9fr5KtLZimkWZRdMZkjyhVkMOb3lwuNRca6gvyaHITTDb8Pq+2ZliOW11AFriUsra298Psef1" +
                "zb62QuTRZs7V+WTodj2rKz9IZoH3zFE0+afLyceRsBwV0M0tWhKFqleWPb3Hi5LWODR875dky5Ywe9NL0Lu5izCCAUEGCSqGSIb3" +
                "DQEHAaCCATIEggEuMIIBKjCCASYGCyqGSIb3DQEMCgECoIHvMIHsMFcGCSqGSIb3DQEFDTBKMCkGCSqGSIb3DQEFDDAcBAig0R0J" +
                "hARGhgICCAAwDAYIKoZIhvcNAgkFADAdBglghkgBZQMEASoEENBACtCWWWQC3GH7WrYl5MQEgZBamPa66562AlQ1mgHm7z9KImQ9" +
                "AUIwZScVT1NtTfRodIza2i/b+lVvz4s5cB7kLgfYBWatT+i2uOs9ckKCUblA2X31SmQxgXPqHcZSm5qOO/zV5wzTFcCo7kFwrp+8" +
                "qTMFBMd9xVBaS+2Hy5eDok/ikMtpElA7942E3obL2R+xccZZTzGJvWLUJBkGBm6+L3YxJTAjBgkqhkiG9w0BCRUxFgQUN9SSKsUD" +
                "jc/K1aJDMviJkfTMb54wQTAxMA0GCWCGSAFlAwQCAQUABCCRteB3snDAi0TL2qgXjTRVhTfiXOefvbQuQi9f3OqgIwQIlBY2bNla" +
                "PuUCAggA",
        )
    }
}
