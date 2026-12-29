package com.garfiec.librechat.shared.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.model.server.ClientCertificateImportError
import com.garfiec.librechat.core.network.client.CertificateTrustRegistry
import com.garfiec.librechat.core.network.client.ClientCertificateStore
import com.garfiec.librechat.core.network.client.ServerTrustStore
import com.garfiec.librechat.core.ui.certificates.CertificateDetails
import com.garfiec.librechat.core.ui.certificates.CertificateDetailsSheet
import com.garfiec.librechat.core.ui.certificates.CertificateTrustActions
import com.garfiec.librechat.core.ui.certificates.ClientCertificateActions
import com.garfiec.librechat.core.ui.certificates.TrustChoice
import com.garfiec.librechat.core.ui.certificates.certificateDetails
import com.garfiec.librechat.core.ui.certificates.rememberCertificateFilePicker
import com.garfiec.librechat.core.ui.certificates.statusLabel
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.platform.verticalBarColumn
import com.garfiec.librechat.core.ui.resources.Res
import com.garfiec.librechat.core.ui.resources.cert_banner_message
import com.garfiec.librechat.core.ui.resources.cert_details_action
import com.garfiec.librechat.core.ui.resources.cert_try_again
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

/** The active server's certificate, when its latest connection was refused over it. */
class ServerCertificateBannerViewModel(
    serverDataStore: ServerDataStore,
    private val certificateTrust: CertificateTrustRegistry,
    private val configRepository: ConfigRepository,
    private val trustStore: ServerTrustStore,
    private val clientCertStore: ClientCertificateStore = ClientCertificateStore(),
    private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val retrying = MutableStateFlow(false)
    val isRetrying: StateFlow<Boolean> = retrying.asStateFlow()

    private val unreadable = MutableStateFlow(false)

    /** The certificate file last picked held no certificate. */
    val fileUnreadable: StateFlow<Boolean> = unreadable.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val failing: StateFlow<CertificateDetails?> = serverDataStore.currentUrlFlow
        .flatMapLatest { url ->
            combine(
                certificateTrust.observe(url),
                trustStore.trusted,
                trustStore.watched,
                clientCertStore.configured,
            ) { seen, trusted, watched, clientCerts ->
                seen?.takeIf { it.failure != null }?.let {
                    certificateDetails(
                        it.endpoint,
                        it,
                        trusted[it.endpoint].orEmpty(),
                        watched[it.endpoint],
                        clientCerts[it.endpoint],
                    )
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    /** Trusts one certificate of the refused chain for [endpoint], then asks again. */
    fun trust(endpoint: String, choice: TrustChoice) {
        if (trustStore.trustPresented(endpoint, choice.kind, choice.sha256, certificateTrust)) retry()
    }

    /** Accepts the authority that now vouches for [endpoint], then asks again. */
    fun acceptChange(endpoint: String) {
        trustStore.acceptChange(endpoint)
        retry()
    }

    /** Trusts what a picked certificate file holds for [endpoint], then asks again. */
    fun useFile(endpoint: String, bytes: ByteArray?) {
        val trusted = bytes != null && trustStore.trustFile(endpoint, bytes)
        unreadable.value = !trusted
        if (trusted) retry()
    }

    suspend fun importClientCertificate(endpoint: String, bytes: ByteArray, password: String): ClientCertificateImportError? =
        withContext(ioDispatcher) { clientCertStore.importPkcs12(endpoint, bytes, password) }

    suspend fun selectSystemClientCertificate(endpoint: String, alias: String): ClientCertificateImportError? =
        withContext(ioDispatcher) { clientCertStore.selectSystemAlias(endpoint, alias) }

    fun removeClientCertificate(endpoint: String) {
        clientCertStore.remove(endpoint)
    }

    /** Asks the server again; a request that gets through clears the failure, and the banner with it. */
    fun retry() {
        if (retrying.value) return
        retrying.value = true
        viewModelScope.launch {
            try {
                configRepository.fetchStartupConfig()
            } finally {
                retrying.value = false
            }
        }
    }
}

/**
 * Says the active server's certificate was refused, with its details and a retry. Certificate
 * failures are terminal, so without this every screen would fail one request at a time.
 */
@Composable
internal fun ServerCertificateBanner(
    modifier: Modifier = Modifier,
    viewModel: ServerCertificateBannerViewModel = koinViewModel(),
) {
    val failing by viewModel.failing.collectAsStateWithLifecycle()
    val retrying by viewModel.isRetrying.collectAsStateWithLifecycle()
    val fileUnreadable by viewModel.fileUnreadable.collectAsStateWithLifecycle()
    var showDetails by rememberSaveable { mutableStateOf(false) }
    val currentFailing by rememberUpdatedState(failing)
    val pickFile =
        rememberCertificateFilePicker { bytes -> currentFailing?.let { viewModel.useFile(it.endpoint, bytes) } }
    ServerCertificateBannerContent(
        details = failing,
        retrying = retrying,
        onDetails = { showDetails = true },
        onRetry = viewModel::retry,
        modifier = modifier,
    )
    val shown = failing
    if (showDetails && shown != null) {
        CertificateDetailsSheet(
            details = shown,
            onDismiss = { showDetails = false },
            actions = CertificateTrustActions(
                onTrust = { choice ->
                    showDetails = false
                    viewModel.trust(shown.endpoint, choice)
                },
                onUseFile = pickFile?.takeIf { shown.trustChoices.isNotEmpty() },
                onAcceptChange = {
                    showDetails = false
                    viewModel.acceptChange(shown.endpoint)
                },
                fileUnreadable = fileUnreadable,
                clientCertificate = ClientCertificateActions(
                    onImportPkcs12 = { bytes, password -> viewModel.importClientCertificate(shown.endpoint, bytes, password) },
                    onSelectSystemAlias = { alias -> viewModel.selectSystemClientCertificate(shown.endpoint, alias) },
                    onRemove = { viewModel.removeClientCertificate(shown.endpoint) },
                ),
                onClientCertificateChanged = {
                    showDetails = false
                    viewModel.retry()
                },
            ),
        )
    }
}

@Composable
internal fun ServerCertificateBannerContent(
    details: CertificateDetails?,
    retrying: Boolean,
    onDetails: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = details != null,
        modifier = modifier.fillMaxWidth(),
        enter = slideInVertically() + fadeIn(),
        exit = slideOutVertically() + fadeOut(),
    ) {
        val shown = details ?: return@AnimatedVisibility
        Card(
            modifier = Modifier
                // The topmost thing in the shell, so it clears the status bar itself.
                .statusBarsPadding()
                .windowInsetsPadding(WindowInsets.verticalBarColumn)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        ) {
            FlowRow(
                modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 8.dp),
                horizontalArrangement = Arrangement.End,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f).widthIn(min = MinMessageWidth),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.WarningAmber,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = stringResource(Res.string.cert_banner_message, shown.endpointLabel),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Text(
                            text = stringResource(shown.status.statusLabel()),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
                Row {
                    AdaptiveTextButton(onClick = onDetails) {
                        Text(stringResource(Res.string.cert_details_action), color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                    AdaptiveTextButton(onClick = onRetry, enabled = !retrying) {
                        Text(stringResource(Res.string.cert_try_again), color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }
        }
    }
}

private val MinMessageWidth = 160.dp
private const val STOP_TIMEOUT_MS = 5_000L
