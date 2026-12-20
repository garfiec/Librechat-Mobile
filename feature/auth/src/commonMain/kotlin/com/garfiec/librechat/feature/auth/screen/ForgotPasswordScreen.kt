package com.garfiec.librechat.feature.auth.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.feature.auth.diagnostics.DiagnosticLogLink
import com.garfiec.librechat.feature.auth.viewmodel.ForgotPasswordViewModel
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun ForgotPasswordScreen(
    onBack: () -> Unit,
    onOpenResetLink: (userId: String, token: String) -> Unit,
    modifier: Modifier = Modifier,
    /** The access gateway refused the request: back to the server screen's gate sign-in. */
    onReturnToGate: () -> Unit = {},
    viewModel: ForgotPasswordViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val currentOnReturnToGate by rememberUpdatedState(onReturnToGate)
    LaunchedEffect(uiState.gateBlocked) {
        if (uiState.gateBlocked) currentOnReturnToGate()
    }
    ForgotPasswordContent(
        uiState = uiState,
        onEmailChange = viewModel::onEmailChanged,
        onRequestReset = viewModel::requestReset,
        onResetLinkChange = viewModel::onResetLinkChanged,
        onOpenResetLink = { viewModel.resetLinkTarget()?.let { onOpenResetLink(it.userId, it.token) } },
        onBack = onBack,
        modifier = modifier,
        diagnosticLogLink = { DiagnosticLogLink() },
    )
}
