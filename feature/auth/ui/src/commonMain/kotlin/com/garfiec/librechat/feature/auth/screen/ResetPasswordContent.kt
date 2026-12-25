package com.garfiec.librechat.feature.auth.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.IosTextContentType
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.core.ui.components.withIosTextContentType
import com.garfiec.librechat.feature.auth.resources.*
import com.garfiec.librechat.feature.auth.resources.Res
import com.garfiec.librechat.feature.auth.resources.send_reset_link
import com.garfiec.librechat.feature.auth.viewmodel.ResetPasswordError
import com.garfiec.librechat.feature.auth.viewmodel.ResetPasswordUiState
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResetPasswordContent(
    uiState: ResetPasswordUiState,
    onPasswordChange: (String) -> Unit,
    onConfirmPasswordChange: (String) -> Unit,
    onResetPassword: () -> Unit,
    onResetComplete: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** Opens the screen that sends a new reset link, offered when this link is invalid; null hides it. */
    onRequestNewLink: (() -> Unit)? = null,
    /** The diagnostic-log export offered under a connection error; nothing by default. */
    diagnosticLogLink: @Composable () -> Unit = {},
) {
    AdaptiveScaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Back, stringResource(Res.string.back), onBack),
                    title = BarTitle(stringResource(Res.string.reset_password_screen_title)),
                    actions = emptyList(),
                ),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(innerPadding)
                .imePadding(),
        ) {
            // The scaffold padding holds the bar column without consuming it; the banner pads that column itself.
            AuthBanner(uiState.banner, Modifier.consumeWindowInsets(innerPadding))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (uiState.isReset) {
                    Text(
                        text = stringResource(Res.string.password_reset_successful),
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.semantics { heading() },
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = stringResource(
                            if (uiState.sessionsNotRetired) Res.string.password_reset_incomplete else Res.string.password_reset_message,
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Spacer(modifier = Modifier.height(24.dp))

                    AdaptiveButton(
                        onClick = onResetComplete,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(Res.string.back_to_sign_in))
                    }
                } else {
                    Text(
                        text = stringResource(Res.string.set_new_password),
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.semantics { heading() },
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = stringResource(Res.string.enter_new_password_hint),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Spacer(modifier = Modifier.height(32.dp))

                    AdaptiveOutlinedTextField(
                        value = uiState.password,
                        onValueChange = onPasswordChange,
                        label = { Text(stringResource(Res.string.new_password_label)) },
                        modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.NewPassword },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            autoCorrectEnabled = false,
                        ).withIosTextContentType(IosTextContentType.NewPassword),
                        enabled = !uiState.isLoading,
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    AdaptiveOutlinedTextField(
                        value = uiState.confirmPassword,
                        onValueChange = onConfirmPasswordChange,
                        label = { Text(stringResource(Res.string.confirm_new_password_label)) },
                        modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.NewPassword },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            autoCorrectEnabled = false,
                        ).withIosTextContentType(IosTextContentType.NewPassword),
                        enabled = !uiState.isLoading,
                    )

                    val errorText = authErrorText(
                        uiState.refusal,
                        uiState.error ?: uiState.resetError?.let { resetPasswordErrorText(it, uiState.minPasswordLength) },
                    )
                    if (errorText != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = errorText,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (uiState.offerDiagnosticLog) diagnosticLogLink()
                        if (uiState.resetError == ResetPasswordError.InvalidLink && onRequestNewLink != null) {
                            AdaptiveTextButton(onClick = onRequestNewLink) {
                                Text(stringResource(Res.string.send_reset_link))
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    AdaptiveButton(
                        onClick = onResetPassword,
                        modifier = Modifier.fillMaxWidth(),
                        loading = uiState.isLoading,
                    ) {
                        Text(
                            stringResource(
                                if (uiState.isLoading) Res.string.progress_resetting_password else Res.string.reset_password_button,
                            ),
                        )
                    }

                    PolicyLinksFooter(uiState.policyLinks, modifier = Modifier.padding(top = 16.dp))
                }
            }
        }
    }
}

@Composable
private fun resetPasswordErrorText(error: ResetPasswordError, minPasswordLength: Int): String = when (error) {
    ResetPasswordError.MissingPassword -> stringResource(Res.string.reset_error_missing_password)
    ResetPasswordError.PasswordTooShort -> stringResource(Res.string.register_error_password_too_short, minPasswordLength)
    ResetPasswordError.PasswordMismatch -> stringResource(Res.string.register_error_password_mismatch)
    ResetPasswordError.InvalidLink -> stringResource(Res.string.reset_error_invalid_link)
    ResetPasswordError.Failed -> stringResource(Res.string.reset_error_failed)
}
