package com.garfiec.librechat.core.network.client

import com.garfiec.librechat.core.common.result.CertificateProblem
import com.garfiec.librechat.core.model.server.CertificateAuthority
import com.garfiec.librechat.core.model.server.CertificateFailure
import com.garfiec.librechat.core.model.server.CertificateSummary
import com.garfiec.librechat.core.model.server.ServerCertificate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CertificateTrustRegistryTest {

    private val registry = CertificateTrustRegistry(now = { 1_000L })

    @Test
    fun a_connection_is_found_from_the_server_URL() = runTest {
        registry.connected("Chat.Example.com", 443, listOf(cert("a")), CertificateAuthority.UserInstalled)

        // Default port, a deployment path and a different host case all name the same server.
        val seen = registry.observe("https://chat.example.com/librechat").first()
        assertEquals(
            ServerCertificate("chat.example.com:443", listOf(cert("a")), CertificateAuthority.UserInstalled, 1_000L),
            seen?.lastGood,
        )
        assertEquals(CertificateAuthority.UserInstalled, registry.observeAuthority("https://chat.example.com").first())
    }

    @Test
    fun another_port_on_the_same_host_is_a_different_server() = runTest {
        registry.connected("chat.example.com", 8443, listOf(cert("a")), CertificateAuthority.UserInstalled)

        assertNull(registry.observe("https://chat.example.com").first())
        assertEquals(CertificateAuthority.UserInstalled, registry.observeAuthority("https://chat.example.com:8443").first())
    }

    @Test
    fun plain_http_and_unparseable_URLs_are_never_reported() = runTest {
        registry.connected("chat.example.com", 80, listOf(cert("a")), CertificateAuthority.UserInstalled)

        assertNull(registry.observe("http://chat.example.com").first())
        assertNull(registry.observe("").first())
    }

    @Test
    fun a_failure_keeps_the_last_good_chain_and_a_later_success_clears_it() = runTest {
        registry.connected("chat.example.com", 443, listOf(cert("a")), CertificateAuthority.System)
        registry.failed("chat.example.com", 443, CertificateProblem.Expired, listOf(cert("b")))

        val failed = registry.endpoints.value.getValue("chat.example.com:443")
        assertEquals(CertificateFailure(CertificateProblem.Expired, listOf(cert("b"))), failed.failure)
        assertEquals(listOf(cert("a")), failed.lastGood?.chain)

        registry.confirmed("chat.example.com", 443)
        assertNull(registry.endpoints.value.getValue("chat.example.com:443").failure)
    }

    @Test
    fun a_refused_client_certificate_outlives_the_handshake_until_a_request_completes() {
        registry.failed("chat.example.com", 443, CertificateProblem.ClientCertificateRequired, chain = null)

        registry.connected("chat.example.com", 443, listOf(cert("a")), CertificateAuthority.System)
        assertEquals(
            CertificateProblem.ClientCertificateRequired,
            registry.endpoints.value.getValue("chat.example.com:443").failure?.problem,
        )

        registry.confirmed("chat.example.com", 443)
        assertNull(registry.endpoints.value.getValue("chat.example.com:443").failure)
    }

    @Test
    fun a_presented_chain_settles_by_the_request_outcome() {
        registry.presented("chat.example.com", 443, listOf(cert("a")), problem = null)
        registry.confirmed("chat.example.com", 443)
        assertEquals(listOf(cert("a")), registry.endpoints.value.getValue("chat.example.com:443").lastGood?.chain)

        registry.presented("chat.example.com", 443, listOf(cert("b")), CertificateProblem.Untrusted)
        assertEquals(CertificateProblem.Untrusted, registry.presentedProblem("chat.example.com", 443))
        registry.failed("chat.example.com", 443, problem = null, chain = null)

        val endpoint = registry.endpoints.value.getValue("chat.example.com:443")
        assertEquals(CertificateFailure(CertificateProblem.Untrusted, listOf(cert("b"))), endpoint.failure)
        assertEquals(listOf(cert("a")), endpoint.lastGood?.chain)
        assertNull(registry.presentedProblem("chat.example.com", 443))
    }

    @Test
    fun a_chain_the_platform_passed_is_not_credited_to_trust_added_in_the_app() {
        registry.connected("chat.example.com", 443, listOf(cert("a")), CertificateAuthority.AddedInApp)
        registry.presented("chat.example.com", 443, listOf(cert("b")), problem = null)
        registry.confirmed("chat.example.com", 443)

        assertNull(registry.endpoints.value.getValue("chat.example.com:443").lastGood?.authority)
    }

    @Test
    fun seeding_never_replaces_what_this_process_saw() {
        registry.connected("chat.example.com", 443, listOf(cert("live")), CertificateAuthority.System)
        registry.seed(
            listOf(
                ServerCertificate("chat.example.com:443", listOf(cert("stored")), CertificateAuthority.System, 1L),
                ServerCertificate("nas.home.lan:443", listOf(cert("nas")), CertificateAuthority.UserInstalled, 1L),
            ),
        )

        assertEquals(listOf(cert("live")), registry.endpoints.value.getValue("chat.example.com:443").lastGood?.chain)
        assertEquals(listOf(cert("nas")), registry.endpoints.value.getValue("nas.home.lan:443").lastGood?.chain)
    }

    private fun cert(sha: String) = CertificateSummary(
        subject = sha,
        names = emptyList(),
        issuer = null,
        notBeforeMillis = 0,
        notAfterMillis = 1,
        sha256 = sha,
        isAuthority = false,
    )
}
