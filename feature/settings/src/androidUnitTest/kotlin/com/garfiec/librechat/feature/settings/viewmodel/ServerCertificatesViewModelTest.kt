package com.garfiec.librechat.feature.settings.viewmodel

import com.garfiec.librechat.core.data.datastore.AccountEntry
import com.garfiec.librechat.core.data.datastore.AccountRoster
import com.garfiec.librechat.core.data.datastore.AppPreferences
import com.garfiec.librechat.core.data.datastore.PreferenceStore
import com.garfiec.librechat.core.model.server.CertificateSummary
import com.garfiec.librechat.core.model.server.ClientCertificate
import com.garfiec.librechat.core.model.server.ClientCertificateSource
import com.garfiec.librechat.core.network.client.CertificateTrustRegistry
import com.garfiec.librechat.core.network.client.ClientCertificateStore
import com.garfiec.librechat.core.network.client.ServerTrustStore
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ServerCertificatesViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setup() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `an http server and a client certificate for the same port are separate rows`() = runTest(dispatcher) {
        val summary = CertificateSummary("alice", emptyList(), "CA", 0, 1, "AB", false)
        val certificate =
            ClientCertificate("nas:3080", ClientCertificateSource.Pkcs12, null, summary, addedAtMillis = 0)
        val entry = mockk<AccountEntry> { every { serverUrl } returns "http://nas:3080" }
        val viewModel = ServerCertificatesViewModel(
            roster = mockk<AccountRoster> { every { entriesFlow() } returns flowOf(listOf(entry)) },
            certificateTrust = CertificateTrustRegistry(),
            trustStore = ServerTrustStore(),
            preferences = mockk<PreferenceStore> { every { observe(AppPreferences.CertificateChangeWarning) } returns flowOf(true) },
            clientCertStore = mockk<ClientCertificateStore> {
                every { configured } returns MutableStateFlow(mapOf("nas:3080" to certificate))
            },
            ioDispatcher = dispatcher,
        )

        val rows = viewModel.uiState.first { it.servers.isNotEmpty() }.servers

        assertThat(rows.map { it.label }).containsExactly("nas:3080", "nas:3080")
        assertThat(rows.map { it.key }).containsNoDuplicates()
        assertThat(rows.last().details?.clientCertificate).isEqualTo(certificate)
    }
}
