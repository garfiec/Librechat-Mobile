package com.garfiec.librechat.core.network.client

import com.garfiec.librechat.core.common.result.CertificateProblem
import com.garfiec.librechat.core.model.server.CertificateAuthority
import com.garfiec.librechat.core.model.server.TrustKind
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerTrustStoreTest {

    @Test
    fun trust_applies_to_its_own_endpoint_only() {
        val store = ServerTrustStore(now = { 3L })
        assertTrue(store.trust("nas.home.lan:8443", TrustKind.Authority, listOf(CertificateFixtures.authority)))

        val records = store.forEndpoint("NAS.home.lan", 8443)
        assertEquals(listOf(TrustKind.Authority), records.map { it.kind })
        assertContentEquals(CertificateFixtures.authority, records.single().encoded())
        assertTrue(store.forEndpoint("nas.home.lan", 443).isEmpty())
        assertTrue(store.forEndpoint("other.home.lan", 8443).isEmpty())
    }

    @Test
    fun something_that_is_not_a_certificate_is_not_trusted() {
        val store = ServerTrustStore()
        assertFalse(store.trust("nas.home.lan:443", TrustKind.Exact, listOf("not a certificate".encodeToByteArray())))
        assertTrue(store.trusted.value.isEmpty())
    }

    @Test
    fun taking_trust_away_tells_the_engines_and_adding_it_does_not() {
        val store = ServerTrustStore()
        var removals = 0
        store.onTrustRemoved { removals++ }

        store.trust("nas.home.lan:443", TrustKind.Exact, listOf(CertificateFixtures.selfSigned))
        assertEquals(0, removals)
        store.trust("nas.home.lan:443", TrustKind.Authority, listOf(CertificateFixtures.authority))
        assertEquals(1, removals)
        store.remove("nas.home.lan:443")
        assertEquals(2, removals)
        store.remove("nas.home.lan:443")
        assertEquals(2, removals)
    }

    @Test
    fun seeding_never_overwrites_a_change_made_in_this_process() {
        val earlier = ServerTrustStore().apply { trust("nas.home.lan:443", TrustKind.Exact, listOf(CertificateFixtures.selfSigned)) }
        val store = ServerTrustStore()
        store.trust("nas.home.lan:443", TrustKind.Authority, listOf(CertificateFixtures.authority))

        store.seed(earlier.trusted.value.values.flatten())

        assertEquals(listOf(TrustKind.Authority), store.forEndpoint("nas.home.lan", 443).map { it.kind })
    }

    @Test
    fun a_root_change_warns_only_when_the_new_authority_is_not_built_in() {
        val store = ServerTrustStore()
        val endpoint = "chat.example.com:443"
        val first = summarizeCertificate(CertificateFixtures.authority)!!
        val other = summarizeCertificate(CertificateFixtures.selfSigned)!!

        assertNull(store.checkRoot(endpoint, first, CertificateAuthority.System))
        assertNull(store.checkRoot(endpoint, first, CertificateAuthority.System))
        assertEquals(CertificateProblem.AuthorityChanged, store.checkRoot(endpoint, other, CertificateAuthority.UserInstalled))
        // iOS can't tell an installed root from a built-in one, so any change warns there.
        assertEquals(CertificateProblem.AuthorityChanged, store.checkRoot(endpoint, other, null))
        assertEquals(first.keySha256, store.watched.value.getValue(endpoint).rootKey)

        assertNull(store.checkRoot(endpoint, other, CertificateAuthority.System))
        assertEquals(other.keySha256, store.watched.value.getValue(endpoint).rootKey)
    }

    @Test
    fun an_accepted_change_is_remembered_and_the_switch_turns_warnings_off() {
        val store = ServerTrustStore()
        val endpoint = "chat.example.com:443"
        val first = summarizeCertificate(CertificateFixtures.authority)!!
        val other = summarizeCertificate(CertificateFixtures.selfSigned)!!
        store.checkRoot(endpoint, first, CertificateAuthority.System)

        store.acceptChange(endpoint)
        assertNull(store.checkRoot(endpoint, other, CertificateAuthority.UserInstalled))
        assertNull(store.checkRoot(endpoint, other, CertificateAuthority.UserInstalled))

        store.warnOnAuthorityChange = false
        assertNull(store.checkRoot(endpoint, first, CertificateAuthority.UserInstalled))
    }

    @Test
    fun blocking_refuses_any_change_until_the_user_trusts_or_accepts_the_new_one() {
        val store = ServerTrustStore()
        val endpoint = "nas.home.lan:443"
        val first = summarizeCertificate(CertificateFixtures.authority)!!
        val other = summarizeCertificate(CertificateFixtures.selfSigned)!!
        store.checkRoot(endpoint, first, CertificateAuthority.AddedInApp)
        store.setBlockOnChange(endpoint, block = true)

        assertEquals(CertificateProblem.IdentityChanged, store.checkRoot(endpoint, other, CertificateAuthority.System))
        store.trust(endpoint, TrustKind.Exact, listOf(CertificateFixtures.selfSigned))
        assertNull(store.checkRoot(endpoint, other, CertificateAuthority.AddedInApp))
        assertEquals(CertificateProblem.IdentityChanged, store.checkRoot(endpoint, first, CertificateAuthority.AddedInApp))
        assertTrue(store.watched.value.getValue(endpoint).blockOnChange)
    }

    @Test
    fun a_pem_file_yields_each_certificate_and_a_der_file_its_one() {
        val pem = listOf(CertificateFixtures.leaf, CertificateFixtures.authority).joinToString("\n") { der ->
            "-----BEGIN CERTIFICATE-----\n" + kotlin.io.encoding.Base64.Mime.encode(der) + "\n-----END CERTIFICATE-----"
        }
        val fromPem = certificatesInFile(("Bag Attributes\n" + pem + "\n").encodeToByteArray())
        assertEquals(2, fromPem.size)
        assertContentEquals(CertificateFixtures.authority, fromPem[1])

        assertContentEquals(CertificateFixtures.leaf, certificatesInFile(CertificateFixtures.leaf).single())
        assertTrue(certificatesInFile("-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----".encodeToByteArray()).isEmpty())
    }
}
