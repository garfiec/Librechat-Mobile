package com.garfiec.librechat.feature.settings.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.feature.settings.resources.Res
import com.garfiec.librechat.feature.settings.resources.server_certificates
import com.garfiec.librechat.feature.settings.viewmodel.ServerCertificatesViewModel
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun ServerCertificatesScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ServerCertificatesViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    SettingsPageScaffold(
        title = stringResource(Res.string.server_certificates),
        onNavigateBack = onNavigateBack,
        modifier = modifier,
    ) { contentPadding ->
        ServerCertificatesContent(
            uiState = uiState,
            contentPadding = contentPadding,
            onUseFile = viewModel::useFile,
            onStopTrusting = viewModel::stopTrusting,
            onBlockChange = viewModel::setBlockOnChange,
            onWarnOnAuthorityChange = viewModel::setWarnOnAuthorityChange,
            onImportClientCertificate = viewModel::importClientCertificate,
            onSelectSystemClientCertificate = viewModel::selectSystemClientCertificate,
            onRemoveClientCertificate = viewModel::removeClientCertificate,
        )
    }
}
