package com.garfiec.librechat.feature.settings.screen

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.feature.settings.resources.*
import com.garfiec.librechat.feature.settings.resources.Res
import com.garfiec.librechat.feature.settings.viewmodel.AccountSettingsViewModel
import com.garfiec.librechat.feature.settings.viewmodel.BackgroundSignInViewModel
import com.garfiec.librechat.feature.settings.viewmodel.IntegrationAccountsNotice
import com.garfiec.librechat.feature.settings.viewmodel.IntegrationAccountsViewModel
import com.garfiec.librechat.feature.settings.viewmodel.PullRequestAccountNotice
import com.garfiec.librechat.feature.settings.viewmodel.PullRequestAccountViewModel
import com.garfiec.librechat.feature.settings.viewmodel.delegate.EmailChangeNotice
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

/** Settings › Account: profile, balance, security, connected accounts, sign out and deletion. */
@Composable
fun AccountSettingsPage(
    onLogout: () -> Unit,
    onSignInAgain: () -> Unit,
    onNavigateToPasskeys: () -> Unit,
    onOpenEventConnections: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    viewModel: AccountSettingsViewModel = koinViewModel(),
    pullRequestAccountViewModel: PullRequestAccountViewModel = koinViewModel(),
    integrationAccountsViewModel: IntegrationAccountsViewModel = koinViewModel(),
    backgroundSignInViewModel: BackgroundSignInViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pullRequestAccount by pullRequestAccountViewModel.uiState.collectAsStateWithLifecycle()
    val integrationAccounts by integrationAccountsViewModel.uiState.collectAsStateWithLifecycle()
    val backgroundSignIn by backgroundSignInViewModel.uiState.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current
    val currentOnLogout by rememberUpdatedState(onLogout)
    val currentOnSignInAgain by rememberUpdatedState(onSignInAgain)
    val retryLabel = stringResource(Res.string.action_retry)

    // Each resume after the first (back from a sub-page, or from another app) re-reads the profile,
    // so an email confirmed in the browser (or an avatar or name changed on the web) shows up, along
    // with the passkey count and balance. The first resume re-reads the balance too: in the two-pane
    // home this page shares the home's ViewModel, so re-entering it builds no fresh one.
    OnResume(
        onFirst = {
            viewModel.refreshBalance()
            backgroundSignInViewModel.refresh()
        },
    ) {
        viewModel.refreshOnReturn()
        // A connect made on the web, or one whose page was closed, shows on return.
        pullRequestAccountViewModel.refresh()
        integrationAccountsViewModel.refresh()
        backgroundSignInViewModel.refresh()
    }

    val errorResText = uiState.errorRes?.let { stringResource(it) }
    LaunchedEffect(uiState.error, errorResText) {
        val error = uiState.error ?: errorResText ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = error,
            actionLabel = retryLabel.takeIf { uiState.error != null },
        )
        viewModel.dismissError()
        if (result == SnackbarResult.ActionPerformed) {
            viewModel.retry()
        }
    }

    val emailNotice = uiState.emailChangeNotice
    val emailNoticeText = when (emailNotice) {
        is EmailChangeNotice.LinkSent -> stringResource(Res.string.email_change_link_sent, emailNotice.newEmail)
        EmailChangeNotice.Updated -> stringResource(Res.string.email_change_updated)
        null -> null
    }
    LaunchedEffect(emailNotice) {
        val text = emailNoticeText ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message = text)
        // Consumed after showing: consuming first would change this effect's key and cancel the snackbar.
        viewModel.consumeEmailChangeNotice()
    }

    val pullRequestNotice = when (pullRequestAccount.notice) {
        PullRequestAccountNotice.CONNECT_FAILED -> stringResource(Res.string.pr_account_connect_error)
        PullRequestAccountNotice.NOT_AVAILABLE -> stringResource(Res.string.pr_account_not_available)
        null -> null
    }
    LaunchedEffect(pullRequestNotice) {
        val text = pullRequestNotice ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message = text)
        pullRequestAccountViewModel.consumeNotice()
    }

    val integrationNotice = when (integrationAccounts.notice) {
        IntegrationAccountsNotice.CONNECT_FAILED -> stringResource(Res.string.pr_account_connect_error)
        IntegrationAccountsNotice.DEFAULT_FAILED -> stringResource(Res.string.integration_default_error)
        IntegrationAccountsNotice.LOAD_FAILED -> stringResource(Res.string.integration_accounts_error)
        null -> null
    }
    LaunchedEffect(integrationNotice) {
        val text = integrationNotice ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message = text)
        integrationAccountsViewModel.consumeNotice()
    }

    val backgroundSignInDone = stringResource(Res.string.background_sign_in_done)
    LaunchedEffect(backgroundSignIn.justSignedIn) {
        if (!backgroundSignIn.justSignedIn) return@LaunchedEffect
        snackbarHostState.showSnackbar(message = backgroundSignInDone)
        backgroundSignInViewModel.consumeSignedIn()
    }

    LaunchedEffect(uiState.isLoggedOut, uiState.isAccountDeleted) {
        if (uiState.isLoggedOut || uiState.isAccountDeleted) {
            currentOnLogout()
        }
    }
    LaunchedEffect(uiState.isSignInAgainRequested) {
        if (uiState.isSignInAgainRequested) currentOnSignInAgain()
    }

    val actions = remember(
        viewModel,
        pullRequestAccountViewModel,
        integrationAccountsViewModel,
        backgroundSignInViewModel,
        uriHandler,
    ) {
        AccountSettingsActions(
            retry = viewModel::retry,
            retryBalance = viewModel::retryBalance,
            showAvatarDialog = viewModel::showAvatarDialog,
            dismissAvatarDialog = viewModel::dismissAvatarDialog,
            uploadAvatar = viewModel::uploadAvatar,
            openDisplayName = viewModel::openDisplayName,
            onDisplayNameDraft = viewModel::onDisplayNameDraft,
            saveDisplayName = viewModel::saveDisplayName,
            dismissDisplayName = viewModel::dismissDisplayName,
            openEmailChange = viewModel::openEmailChange,
            onEmailChangeNewEmail = viewModel::onEmailChangeNewEmail,
            onEmailChangePassword = viewModel::onEmailChangePassword,
            sendEmailChange = viewModel::sendEmailChange,
            dismissEmailChange = viewModel::dismissEmailChange,
            toggleTwoFactor = viewModel::toggleTwoFactor,
            confirmEnableTwoFactor = viewModel::confirmEnableTwoFactor,
            dismissTwoFactorSetupDialog = viewModel::dismissTwoFactorSetupDialog,
            confirmDisableTwoFactor = viewModel::confirmDisableTwoFactor,
            dismissDisableTwoFactorDialog = viewModel::dismissDisableTwoFactorDialog,
            enableTwoFactorWithOtp = viewModel::enableTwoFactorWithOtp,
            dismissEnableTwoFactorOtpDialog = viewModel::dismissEnableTwoFactorOtpDialog,
            requestRegenerateBackupCodes = viewModel::requestRegenerateBackupCodes,
            confirmRegenerateBackupCodes = viewModel::confirmRegenerateBackupCodes,
            dismissRegenerateBackupCodesConfirm = viewModel::dismissRegenerateBackupCodesConfirm,
            regenerateBackupCodesWithOtp = viewModel::regenerateBackupCodesWithOtp,
            dismissBackupCodesOtpDialog = viewModel::dismissBackupCodesOtpDialog,
            dismissBackupCodesDialog = viewModel::dismissBackupCodesDialog,
            logout = viewModel::logout,
            deleteAccount = viewModel::deleteAccount,
            dismissDeleteAccountOtpDialog = viewModel::dismissDeleteAccountOtpDialog,
            pullRequestRowClick = pullRequestAccountViewModel::onRowClick,
            pullRequestSignInOutcome = pullRequestAccountViewModel::onSignInOutcome,
            confirmPullRequestDisconnect = pullRequestAccountViewModel::confirmDisconnect,
            dismissPullRequestDisconnect = pullRequestAccountViewModel::dismissDisconnect,
            integrationAccounts = IntegrationAccountActions(
                add = integrationAccountsViewModel::addAccount,
                usePullsDefault = integrationAccountsViewModel::usePullsDefault,
                reconnect = integrationAccountsViewModel::reconnect,
                disconnect = integrationAccountsViewModel::requestDisconnect,
            ),
            integrationSignInOutcome = integrationAccountsViewModel::onSignInOutcome,
            confirmIntegrationDisconnect = integrationAccountsViewModel::confirmDisconnect,
            dismissIntegrationDisconnect = integrationAccountsViewModel::dismissDisconnect,
            backgroundSignIn = BackgroundSignInActions(
                signIn = backgroundSignInViewModel::signIn,
                signInOutcome = backgroundSignInViewModel::onSignInOutcome,
                dismissFailure = backgroundSignInViewModel::dismissFailure,
                openInBrowser = { url -> runCatching { uriHandler.openUri(url) } },
                remove = backgroundSignInViewModel::requestRemove,
                confirmRemove = backgroundSignInViewModel::confirmRemove,
                dismissRemove = backgroundSignInViewModel::dismissRemove,
                retry = backgroundSignInViewModel::refresh,
            ),
        )
    }
    AccountSettingsContent(
        uiState = uiState,
        pullRequestAccount = pullRequestAccount,
        integrationAccounts = integrationAccounts,
        backgroundSignIn = backgroundSignIn,
        actions = actions,
        onNavigateToPasskeys = onNavigateToPasskeys,
        onOpenEventConnections = onOpenEventConnections,
        rememberAvatarPicker = { onPick -> rememberAvatarPicker(onPick) },
        modifier = modifier,
        contentPadding = contentPadding,
    )
}
