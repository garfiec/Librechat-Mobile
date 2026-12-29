package com.garfiec.librechat.core.data.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.garfiec.librechat.core.common.ChannelPolicy
import com.garfiec.librechat.core.common.DistributionChannel
import com.garfiec.librechat.core.model.server.CertificateAuthority
import com.garfiec.librechat.core.model.server.CertificateSummary
import com.garfiec.librechat.core.model.server.ServerCertificate
import com.garfiec.librechat.core.model.server.TrustKind
import com.garfiec.librechat.core.network.client.CertificateTrustRegistry
import com.garfiec.librechat.core.network.client.ClientCertificateStore
import com.garfiec.librechat.core.network.client.ServerTrustStore
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.io.encoding.Base64

@OptIn(ExperimentalCoroutinesApi::class)
class ServerCertificateStoreTest {

    @get:Rule
    val tmpFolder = TemporaryFolder()

    private fun TestScope.preferences() = PreferenceStore(
        PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmpFolder.root, "prefs.preferences_pb") },
        ChannelPolicy(DistributionChannel.OPEN_SOURCE),
    )

    private fun TestScope.roster() = AccountRoster(
        PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmpFolder.root, "roster.preferences_pb") },
        Json { ignoreUnknownKeys = true },
    )

    @Test
    fun `a saved server's certificate survives a restart and an unsaved one is not kept`() = runTest(UnconfinedTestDispatcher()) {
        val roster = roster()
        val preferences = preferences()
        roster.upsertAndActivate(AccountEntry("s:a", "https://chat.example.com/librechat", "Alice", lastActiveAt = 1))
        val first = CertificateTrustRegistry(now = { 5L })
        ServerCertificateStore(preferences, first, ServerTrustStore(), roster, backgroundScope)

        first.connected("chat.example.com", 443, listOf(cert("A")), CertificateAuthority.UserInstalled)
        first.connected("elsewhere.example.com", 443, listOf(cert("B")), CertificateAuthority.System)
        advanceUntilIdle()

        val stored =
            ServerCertificate("chat.example.com:443", listOf(cert("A")), CertificateAuthority.UserInstalled, 5L)
        assertThat(preferences.observe(AppPreferences.ServerCertificates).first()).containsExactly(stored)

        val second = CertificateTrustRegistry()
        ServerCertificateStore(preferences, second, ServerTrustStore(), roster, backgroundScope)
        advanceUntilIdle()
        assertThat(second.endpoints.value.getValue("chat.example.com:443").lastGood).isEqualTo(stored)
    }

    @Test
    fun `removing a server's last account forgets its certificate`() = runTest(UnconfinedTestDispatcher()) {
        val roster = roster()
        val preferences = preferences()
        roster.upsertAndActivate(AccountEntry("s:a", "https://chat.example.com", "Alice", lastActiveAt = 1))
        val registry = CertificateTrustRegistry()
        ServerCertificateStore(preferences, registry, ServerTrustStore(), roster, backgroundScope)
        registry.connected("chat.example.com", 443, listOf(cert("A")), CertificateAuthority.System)
        advanceUntilIdle()

        roster.removeAndDeactivate("s:a")
        advanceUntilIdle()

        assertThat(preferences.observe(AppPreferences.ServerCertificates).first()).isEmpty()
    }

    @Test
    fun `trust added before sign-in is kept across a restart and dropped when the server leaves the roster`() =
        runTest(UnconfinedTestDispatcher()) {
            val roster = roster()
            val preferences = preferences()
            val first = ServerTrustStore(now = { 7L })
            ServerCertificateStore(preferences, CertificateTrustRegistry(), first, roster, backgroundScope)
            advanceUntilIdle()
            assertThat(first.trust("nas.home.lan:443", TrustKind.Exact, listOf(Base64.decode(SELF_SIGNED)))).isTrue()
            advanceUntilIdle()

            val second = ServerTrustStore()
            ServerCertificateStore(preferences, CertificateTrustRegistry(), second, roster, backgroundScope)
            advanceUntilIdle()
            assertThat(second.forEndpoint("nas.home.lan", 443).map { it.kind to it.addedAtMillis }).containsExactly(TrustKind.Exact to 7L)

            roster.upsertAndActivate(AccountEntry("s:a", "https://nas.home.lan", "Alice", lastActiveAt = 1))
            advanceUntilIdle()
            assertThat(second.forEndpoint("nas.home.lan", 443)).isNotEmpty()
            roster.removeAndDeactivate("s:a")
            advanceUntilIdle()

            assertThat(second.forEndpoint("nas.home.lan", 443)).isEmpty()
            assertThat(preferences.observe(AppPreferences.TrustedCertificates).first()).isEmpty()
        }

    @Test
    fun `a saved server's remembered authority and block choice survive a restart`() = runTest(UnconfinedTestDispatcher()) {
        val roster = roster()
        val preferences = preferences()
        roster.upsertAndActivate(AccountEntry("s:a", "https://chat.example.com", "Alice", lastActiveAt = 1))
        val first = ServerTrustStore()
        ServerCertificateStore(preferences, CertificateTrustRegistry(), first, roster, backgroundScope)
        first.checkRoot("chat.example.com:443", cert("A").copy(keySha256 = "KEY-A"), CertificateAuthority.System)
        first.checkRoot("elsewhere.example.com:443", cert("B").copy(keySha256 = "KEY-B"), CertificateAuthority.System)
        first.setBlockOnChange("chat.example.com:443", block = true)
        advanceUntilIdle()

        val second = ServerTrustStore()
        ServerCertificateStore(preferences, CertificateTrustRegistry(), second, roster, backgroundScope)
        advanceUntilIdle()

        val kept = second.watched.value
        assertThat(kept.keys).containsExactly("chat.example.com:443")
        assertThat(kept.getValue("chat.example.com:443").rootKey).isEqualTo("KEY-A")
        assertThat(kept.getValue("chat.example.com:443").blockOnChange).isTrue()
    }

    @Test
    fun `client certificate metadata and secrets survive a restart and signing out until removed`() =
        runTest(UnconfinedTestDispatcher()) {
            val roster = roster()
            val preferences = preferences()
            val secure = MemorySecure()
            val first = ClientCertificateStore(now = { 9L })
            ServerCertificateStore(
                preferences,
                CertificateTrustRegistry(),
                ServerTrustStore(),
                roster,
                backgroundScope,
                clientCertStore = first,
                secure = secure,
                ioDispatcher = UnconfinedTestDispatcher(),
            )
            advanceUntilIdle()

            assertThat(first.importPkcs12("mtls.example.com:443", Base64.decode(CLIENT_P12), "secret")).isNull()
            advanceUntilIdle()
            assertThat(secure.values.keys).containsExactly("mtls:mtls.example.com:443")

            val second = ClientCertificateStore()
            ServerCertificateStore(
                preferences,
                CertificateTrustRegistry(),
                ServerTrustStore(),
                roster,
                backgroundScope,
                clientCertStore = second,
                secure = secure,
                ioDispatcher = UnconfinedTestDispatcher(),
            )
            advanceUntilIdle()
            assertThat(second.forEndpoint("mtls.example.com", 443)?.summary?.subject).isEqualTo("alice@example.com")
            assertThat(second.materialFor("mtls.example.com", 443)).isNotNull()

            roster.upsertAndActivate(AccountEntry("s:a", "https://mtls.example.com", "Alice", lastActiveAt = 1))
            advanceUntilIdle()
            roster.removeAndDeactivate("s:a")
            advanceUntilIdle()

            assertThat(second.materialFor("mtls.example.com", 443)).isNotNull()
            assertThat(secure.values).isNotEmpty()

            second.remove("mtls.example.com:443")
            advanceUntilIdle()

            assertThat(second.forEndpoint("mtls.example.com", 443)).isNull()
            assertThat(secure.values).isEmpty()
            assertThat(preferences.observe(AppPreferences.ClientCertificates).first()).isEmpty()
        }

    @Test
    fun `a client certificate whose secret can't be read is kept for the next launch`() =
        runTest(UnconfinedTestDispatcher()) {
            val roster = roster()
            val preferences = preferences()
            val secure = MemorySecure()
            fun launchApp() = ClientCertificateStore().also {
                ServerCertificateStore(
                    preferences,
                    CertificateTrustRegistry(),
                    ServerTrustStore(),
                    roster,
                    backgroundScope,
                    clientCertStore = it,
                    secure = secure,
                    ioDispatcher = UnconfinedTestDispatcher(),
                )
            }
            launchApp().importPkcs12("mtls.example.com:443", Base64.decode(CLIENT_P12), "secret")
            advanceUntilIdle()

            secure.unreadable = true
            val locked = launchApp()
            advanceUntilIdle()
            assertThat(locked.forEndpoint("mtls.example.com", 443)).isNotNull()
            assertThat(locked.materialFor("mtls.example.com", 443)).isNull()

            secure.unreadable = false
            val healed = launchApp()
            advanceUntilIdle()
            assertThat(healed.materialFor("mtls.example.com", 443)).isNotNull()
        }

    private class MemorySecure : SecureValueStore {
        val values = mutableMapOf<String, String>()
        var unreadable = false
        override fun readSecure(key: String): String? = values[key].takeUnless { unreadable }
        override fun writeSecure(key: String, value: String) {
            values[key] = value
        }
        override fun removeSecure(key: String) {
            values.remove(key)
        }
    }

    private fun cert(sha: String) = CertificateSummary(
        subject = "chat.example.com",
        names = listOf("chat.example.com"),
        issuer = "Home Lab Root",
        notBeforeMillis = 0,
        notAfterMillis = 1,
        sha256 = sha,
        isAuthority = false,
    )

    private companion object {
        // A self-signed certificate for nas.home.lan, valid until 2126.
        const val SELF_SIGNED =
            "MIIBnTCCAUSgAwIBAgIURUfJv+gbN0WEaDp7I9eoUyGrB28wCgYIKoZIzj0EAwIwFzEVMBMGA1UEAwwMbmFzLmhvbWUubGFu" +
            "MCAXDTI2MTIyMjE5MDA1MFoYDzIxMjYxMTI4MTkwMDUwWjAXMRUwEwYDVQQDDAxuYXMuaG9tZS5sYW4wWTATBgcqhkjOPQIB" +
            "BggqhkjOPQMBBwNCAATJd3Qv5pP8mBH60SSS2Er7HvFY5dJILtcV2I/h1b+uirmV7nNvB8V6Vaq4JgKm3/+QYskWc2++ZSil" +
            "D+nKZGCKo2wwajAdBgNVHQ4EFgQUJJiM4RWHlreOz00/krISW9SuAUMwHwYDVR0jBBgwFoAUJJiM4RWHlreOz00/krISW9Su" +
            "AUMwDwYDVR0TAQH/BAUwAwEB/zAXBgNVHREEEDAOggxuYXMuaG9tZS5sYW4wCgYIKoZIzj0EAwIDRwAwRAIgFOJEkwhX5SJQ" +
            "cslw4i4y0nLBbuaFHK/NJMvUAAeKY+kCIEiz7E72EyIJglOsv+UniiOTlx0NhuqGNsQ65JcLoLQA"

        // Test EC PKCS#12 for alice@example.com, password "secret", valid until 2126.
        const val CLIENT_P12 =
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
            "AgIIAA=="
    }
}
