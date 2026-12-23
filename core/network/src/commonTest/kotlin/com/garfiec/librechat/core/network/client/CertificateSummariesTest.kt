package com.garfiec.librechat.core.network.client

import com.garfiec.librechat.core.model.server.CertificateSummary
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CertificateSummariesTest {

    @Test
    fun a_server_certificate_is_summarized() {
        assertEquals(
            CertificateSummary(
                subject = "nas.home.lan",
                names = listOf("nas.home.lan", "*.home.lan", "10.0.0.5"),
                issuer = "nas.home.lan",
                notBeforeMillis = 1_767_225_600_000,
                notAfterMillis = 1_798_804_800_000,
                sha256 = "2E214C97E58A3527037E7B5AE438489F71A314FA20C1FA3527C6874D9385B7B8",
                isAuthority = false,
                // The subject public key info's content, as `openssl pkey -pubin -outform DER` gives it less its header.
                keySha256 = "1404C597AC6E9658476B547E07A99439FD1110B1AEACBD09A21377CCE7456CE2",
            ),
            summarizeCertificate(Base64.decode(LEAF)),
        )
    }

    @Test
    fun an_authority_without_a_common_name_is_named_by_its_organization() {
        val summary = summarizeCertificate(Base64.decode(ROOT))!!

        // GeneralizedTime, used for dates from 2050.
        assertEquals(listOf("Home Lab Root", "Home Lab Root"), listOf(summary.subject, summary.issuer))
        assertEquals(2_840_140_800_000, summary.notAfterMillis)
        assertEquals(true, summary.isAuthority)
        assertEquals(emptyList(), summary.names)
    }

    @Test
    fun bytes_that_are_not_a_certificate_give_nothing() {
        assertNull(summarizeCertificate(byteArrayOf(0x30, 0x7F, 0x01)))
        assertNull(summarizeCertificate(Base64.decode(LEAF).copyOf(100)))
    }

    private companion object {
        const val LEAF = "MIIB0TCCAXegAwIBAgIUHE8x2WujlQT2Vrz6SlEWX9jrzkkwCgYIKoZIzj0EAwIwKjERMA8GA1UECgwISG9tZSBMYWIxFTATBgNVBAMM" +
            "DG5hcy5ob21lLmxhbjAeFw0yNjAxMDEwMDAwMDBaFw0yNzAxMDExMjAwMDBaMCoxETAPBgNVBAoMCEhvbWUgTGFiMRUwEwYDVQQDDAxu" +
            "YXMuaG9tZS5sYW4wWTATBgcqhkjOPQIBBggqhkjOPQMBBwNCAAQie3IGXOJWq9KZuaLnP99tPVuwBktdh07JgIqytbwOW3pPuJOS06vA" +
            "fNwtPay1h/Wmbnmeshd5oKmV8ebsD8PZo3sweTAdBgNVHQ4EFgQUk/wS9WBA+uervck3gzZaYU1bMKUwHwYDVR0jBBgwFoAUk/wS9WBA" +
            "+uervck3gzZaYU1bMKUwKQYDVR0RBCIwIIIMbmFzLmhvbWUubGFuggoqLmhvbWUubGFuhwQKAAAFMAwGA1UdEwEB/wQCMAAwCgYIKoZI" +
            "zj0EAwIDSAAwRQIgImvUbRFjQToIz1cjj0/S4FH1nC0vmUfnO1vJdwYfUNkCIQDafhQIDeGveFj7YYYgXWHOfDgwv5oiO/6rNVvPJ00rAw=="
        const val ROOT = "MIIBhjCCAS2gAwIBAgIUa2giZ67H2IV2fvxng4RIFmk3TeowCgYIKoZIzj0EAwIwGDEWMBQGA1UECgwNSG9tZSBMYWIgUm9vdDAgFw0y" +
            "NjAxMDEwMDAwMDBaGA8yMDYwMDEwMTAwMDAwMFowGDEWMBQGA1UECgwNSG9tZSBMYWIgUm9vdDBZMBMGByqGSM49AgEGCCqGSM49AwEH" +
            "A0IABEJLxQFmXybCKVHIzKW7lbGtRN2HtCkBEkYSqASrcgNlqgVY5o9LhAAgILoXeWdwnH5+Vg1A46Hf6NEYFq6cIWCjUzBRMB0GA1Ud" +
            "DgQWBBRobAwVekY7SKGzlWaOUW2e5kU2mjAfBgNVHSMEGDAWgBRobAwVekY7SKGzlWaOUW2e5kU2mjAPBgNVHRMBAf8EBTADAQH/MAoG" +
            "CCqGSM49BAMCA0cAMEQCIEs1E7JMgGegjc0zwL18ZL3K9CLNCJ7TJQNwa0QSwrz0AiA1d8IonhABRYqV3xoj7SzdSPUW+tDoP1rknyCm" +
            "K7dJkg=="
    }
}
