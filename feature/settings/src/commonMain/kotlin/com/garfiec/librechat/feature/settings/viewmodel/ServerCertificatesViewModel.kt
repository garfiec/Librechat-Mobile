package com.garfiec.librechat.feature.settings.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.data.datastore.AccountRoster
import com.garfiec.librechat.core.data.datastore.AppPreferences
import com.garfiec.librechat.core.data.datastore.PreferenceStore
import com.garfiec.librechat.core.model.server.ClientCertificateImportError
import com.garfiec.librechat.core.network.client.CertificateTrustRegistry
import com.garfiec.librechat.core.network.client.ClientCertificateStore
import com.garfiec.librechat.core.network.client.ServerTrustStore
import com.garfiec.librechat.core.ui.certificates.certificateDetails
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ServerCertificatesViewModel(
    roster: AccountRoster,
    certificateTrust: CertificateTrustRegistry,
    private val trustStore: ServerTrustStore,
    private val preferences: PreferenceStore,
    private val clientCertStore: ClientCertificateStore = ClientCertificateStore(),
    private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val unreadableFileFor = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ServerCertificatesUiState> =
        combine(
            roster.entriesFlow(),
            certificateTrust.endpoints,
            combine(trustStore.trusted, trustStore.watched, clientCertStore.configured, ::Triple),
            unreadableFileFor,
            preferences.observe(AppPreferences.CertificateChangeWarning),
        ) { entries, endpoints, (trusted, watched, clientCerts), unreadable, warn ->
            val saved = entries.map { it.serverUrl }.distinct().map { url ->
                val endpoint = CertificateTrustRegistry.httpsEndpointKey(url)
                ServerCertificateRow(
                    // The path stays: two subpath servers on one host are different servers.
                    label = url.substringAfter("://").trimEnd('/'),
                    details = endpoint?.let {
                        certificateDetails(it, endpoints[it], trusted[it].orEmpty(), watched[it], clientCerts[it])
                    },
                )
            }.distinctBy { it.label }
            val savedEndpoints = saved.mapNotNullTo(HashSet()) { it.details?.endpoint }
            // Trust or a client certificate added for a server never signed in to still applies,
            // so it must stay visible to inspect or remove.
            val unsaved = (trusted.keys + clientCerts.keys).filterNot { it in savedEndpoints }.sorted().map { endpoint ->
                ServerCertificateRow(
                    key = "unsaved:$endpoint",
                    label = endpoint,
                    details = certificateDetails(
                        endpoint,
                        endpoints[endpoint],
                        trusted[endpoint],
                        watched[endpoint],
                        clientCerts[endpoint],
                    ),
                )
            }
            ServerCertificatesUiState(
                servers = saved + unsaved,
                unreadableFileFor = unreadable,
                warnOnAuthorityChange = warn,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ServerCertificatesUiState())

    /** Trusts a picked certificate file for [endpoint] in place of what it trusted before. */
    fun useFile(endpoint: String, bytes: ByteArray?) {
        val trusted = bytes != null && trustStore.trustFile(endpoint, bytes)
        unreadableFileFor.value = endpoint.takeUnless { trusted }
    }

    fun stopTrusting(endpoint: String) {
        trustStore.remove(endpoint)
    }

    fun setBlockOnChange(endpoint: String, block: Boolean) {
        trustStore.setBlockOnChange(endpoint, block)
    }

    fun setWarnOnAuthorityChange(warn: Boolean) {
        viewModelScope.launch { preferences.set(AppPreferences.CertificateChangeWarning, warn) }
    }

    suspend fun importClientCertificate(endpoint: String, bytes: ByteArray, password: String): ClientCertificateImportError? =
        withContext(ioDispatcher) { clientCertStore.importPkcs12(endpoint, bytes, password) }

    suspend fun selectSystemClientCertificate(endpoint: String, alias: String): ClientCertificateImportError? =
        withContext(ioDispatcher) { clientCertStore.selectSystemAlias(endpoint, alias) }

    fun removeClientCertificate(endpoint: String) {
        clientCertStore.remove(endpoint)
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
