package com.garfiec.librechat.core.data.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.garfiec.librechat.core.common.ChannelPolicy
import com.garfiec.librechat.core.common.DistributionChannel
import com.garfiec.librechat.core.model.server.CertificateAuthority
import com.garfiec.librechat.core.model.server.CertificateSummary
import com.garfiec.librechat.core.model.server.ServerCertificate
import com.garfiec.librechat.core.model.server.TrustKind
import com.garfiec.librechat.core.network.client.CertificateTrustRegistry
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
    }
}
