package com.garfiec.librechat.core.network.client

import kotlin.io.encoding.Base64

/**
 * Certificates for trust tests, valid until the 2120s: an authority ("Test Root"), a server
 * certificate for nas.home.lan it issued, an expired one from the same key and issuer, and a
 * self-signed one for the same name.
 */
object CertificateFixtures {
    val authority: ByteArray = Base64.decode(
        "MIIBjjCCATWgAwIBAgIUDs/JXD5yTMb+68O3BjaLfuvE28wwCgYIKoZIzj0EAwIwFDESMBAGA1UECgwJVGVzdCBSb290MCAX" +
        "DTI2MTIyMjE5MDA1MFoYDzIxMjYxMTI4MTkwMDUwWjAUMRIwEAYDVQQKDAlUZXN0IFJvb3QwWTATBgcqhkjOPQIBBggqhkjO" +
        "PQMBBwNCAATjEaTUMu8SDZq9V0NkZD7NN2kF6m5rYNxYZVLxWZXu2IXtfzg1VQYoivGalplQmhzpPbCI/WS6Zdo9otiQu9lx" +
        "o2MwYTAdBgNVHQ4EFgQUI5xeh31it4LdL2uk5hhfi0TOFvYwHwYDVR0jBBgwFoAUI5xeh31it4LdL2uk5hhfi0TOFvYwDwYD" +
        "VR0TAQH/BAUwAwEB/zAOBgNVHQ8BAf8EBAMCAQYwCgYIKoZIzj0EAwIDRwAwRAIgP9DJ8qxGf4Jl2YdL6wLqFhwdhuCG4xdP" +
        "uLm2bhFaUnQCIEE6bNS7eG0fmlN02sQOG9RxKbAvhUbS14mvNm8pBQ7g",
    )
    val leaf: ByteArray = Base64.decode(
        "MIIBqjCCAVCgAwIBAgIUCyjo+rxMEg7T9xuuTfQqu5afmFwwCgYIKoZIzj0EAwIwFDESMBAGA1UECgwJVGVzdCBSb290MCAX" +
        "DTI2MTIyMjE5MDA1MFoYDzIxMjUwNzE2MTkwMDUwWjAXMRUwEwYDVQQDDAxuYXMuaG9tZS5sYW4wWTATBgcqhkjOPQIBBggq" +
        "hkjOPQMBBwNCAATJd3Qv5pP8mBH60SSS2Er7HvFY5dJILtcV2I/h1b+uirmV7nNvB8V6Vaq4JgKm3/+QYskWc2++ZSilD+nK" +
        "ZGCKo3sweTAXBgNVHREEEDAOggxuYXMuaG9tZS5sYW4wCQYDVR0TBAIwADATBgNVHSUEDDAKBggrBgEFBQcDATAdBgNVHQ4E" +
        "FgQUJJiM4RWHlreOz00/krISW9SuAUMwHwYDVR0jBBgwFoAUI5xeh31it4LdL2uk5hhfi0TOFvYwCgYIKoZIzj0EAwIDSAAw" +
        "RQIgPFdwMQCFaPKDg71w7/5p44o4m+WJSmPcuSovd+he87ECIQDGwQK1sHF8/cXngW+seiJFqIWCP/0y6wqpbTo+LDlR7g==",
    )
    val expiredLeaf: ByteArray = Base64.decode(
        "MIIBqDCCAU6gAwIBAgIUCyjo+rxMEg7T9xuuTfQqu5afmF0wCgYIKoZIzj0EAwIwFDESMBAGA1UECgwJVGVzdCBSb290MB4X" +
        "DTIwMDEwMTAwMDAwMFoXDTIxMDEwMTAwMDAwMFowFzEVMBMGA1UEAwwMbmFzLmhvbWUubGFuMFkwEwYHKoZIzj0CAQYIKoZI" +
        "zj0DAQcDQgAEyXd0L+aT/JgR+tEkkthK+x7xWOXSSC7XFdiP4dW/roq5le5zbwfFelWquCYCpt//kGLJFnNvvmUopQ/pymRg" +
        "iqN7MHkwFwYDVR0RBBAwDoIMbmFzLmhvbWUubGFuMAkGA1UdEwQCMAAwEwYDVR0lBAwwCgYIKwYBBQUHAwEwHQYDVR0OBBYE" +
        "FCSYjOEVh5a3js9NP5KyElvUrgFDMB8GA1UdIwQYMBaAFCOcXod9YreC3S9rpOYYX4tEzhb2MAoGCCqGSM49BAMCA0gAMEUC" +
        "IQC8JXQamV0qLkR62usVaof/GNi/9CQCLSccVidnOUp34gIgC8Xo9HKqHhsQsiY+pJ83BAclzjhSlS7lfb/6KnRTsxk=",
    )
    val selfSigned: ByteArray = Base64.decode(
        "MIIBnTCCAUSgAwIBAgIURUfJv+gbN0WEaDp7I9eoUyGrB28wCgYIKoZIzj0EAwIwFzEVMBMGA1UEAwwMbmFzLmhvbWUubGFu" +
        "MCAXDTI2MTIyMjE5MDA1MFoYDzIxMjYxMTI4MTkwMDUwWjAXMRUwEwYDVQQDDAxuYXMuaG9tZS5sYW4wWTATBgcqhkjOPQIB" +
        "BggqhkjOPQMBBwNCAATJd3Qv5pP8mBH60SSS2Er7HvFY5dJILtcV2I/h1b+uirmV7nNvB8V6Vaq4JgKm3/+QYskWc2++ZSil" +
        "D+nKZGCKo2wwajAdBgNVHQ4EFgQUJJiM4RWHlreOz00/krISW9SuAUMwHwYDVR0jBBgwFoAUJJiM4RWHlreOz00/krISW9Su" +
        "AUMwDwYDVR0TAQH/BAUwAwEB/zAXBgNVHREEEDAOggxuYXMuaG9tZS5sYW4wCgYIKoZIzj0EAwIDRwAwRAIgFOJEkwhX5SJQ" +
        "cslw4i4y0nLBbuaFHK/NJMvUAAeKY+kCIEiz7E72EyIJglOsv+UniiOTlx0NhuqGNsQ65JcLoLQA",
    )
}
