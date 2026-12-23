package com.garfiec.librechat.core.network.client

import com.garfiec.librechat.core.model.server.TrustKind
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

class AppTrustManagerTest {

    private val authority = x509(CertificateFixtures.authority)
    private val leaf = x509(CertificateFixtures.leaf)
    private val selfSigned = x509(CertificateFixtures.selfSigned)

    private fun records(kind: TrustKind, der: ByteArray) =
        ServerTrustStore().apply { trust("nas.home.lan:443", kind, listOf(der)) }.forEndpoint("nas.home.lan", 443)

    @Test
    fun `a trusted authority vouches for what it issued, with or without the root in the chain`() {
        val records = records(TrustKind.Authority, CertificateFixtures.authority)

        assertThat(pathTrustedByApp(arrayOf(leaf), records)).containsExactly(leaf, authority).inOrder()
        assertThat(pathTrustedByApp(arrayOf(leaf, authority), records)).containsExactly(leaf, authority).inOrder()
    }

    @Test
    fun `a trusted authority does not vouch for a certificate it did not issue`() {
        assertThat(pathTrustedByApp(arrayOf(selfSigned), records(TrustKind.Authority, CertificateFixtures.authority))).isNull()
    }

    @Test
    fun `an exactly trusted certificate vouches only for itself`() {
        val records = records(TrustKind.Exact, CertificateFixtures.selfSigned)

        assertThat(pathTrustedByApp(arrayOf(selfSigned), records)).containsExactly(selfSigned)
        assertThat(pathTrustedByApp(arrayOf(leaf, authority), records)).isNull()
    }

    @Test
    fun `an expired certificate is refused for its dates however it is trusted`() {
        val expired = x509(CertificateFixtures.expiredLeaf)

        assertThrows(CertificateExpiredException::class.java) {
            pathTrustedByApp(arrayOf(expired), records(TrustKind.Authority, CertificateFixtures.authority))
        }
        assertThrows(CertificateExpiredException::class.java) {
            pathTrustedByApp(arrayOf(expired), records(TrustKind.Exact, CertificateFixtures.expiredLeaf))
        }
    }

    private fun x509(der: ByteArray) = CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
}
