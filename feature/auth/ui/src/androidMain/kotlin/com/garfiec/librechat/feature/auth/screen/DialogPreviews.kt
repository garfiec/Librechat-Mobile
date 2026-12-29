package com.garfiec.librechat.feature.auth.screen

import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.preview.DialogPreviewHost
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.auth.resources.Res
import com.garfiec.librechat.feature.auth.resources.cancel
import com.garfiec.librechat.feature.auth.resources.continue_button
import com.garfiec.librechat.feature.auth.resources.sso_risk_body
import com.garfiec.librechat.feature.auth.resources.sso_risk_title
import com.garfiec.librechat.feature.auth.viewmodel.OpenIdConsent
import com.garfiec.librechat.feature.auth.viewmodel.PolicyLinks
import org.jetbrains.compose.resources.stringResource

@PreviewNarrowScreens
@Composable
private fun HttpWarningGlassPreview() = HttpWarningHost(UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun SsoRiskGlassPreview() = SsoRiskHost(UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun OpenIdConsentMaterialPreview() = OpenIdConsentHost(UiStyle.MATERIAL)

@PreviewNarrowScreens
@Composable
private fun OpenIdConsentGlassPreview() = OpenIdConsentHost(UiStyle.LIQUID_GLASS)

/** The OpenID policy review sheet's content, as it sits in the sheet. */
@Composable
private fun OpenIdConsentHost(style: UiStyle) = LibreChatTheme(darkTheme = true, uiStyle = style) {
    Surface {
        OpenIdConsentBody(
            consent = OpenIdConsent(providerLabel = "Acme SSO", terms = null),
            links = PolicyLinks(privacyPolicyUrl = "https://acme.example/privacy", termsOfServiceUrl = "https://acme.example/terms"),
            onAccept = {},
            onDecline = {},
        )
    }
}

@Composable
private fun HttpWarningHost(style: UiStyle, height: Dp = 640.dp) = DialogPreviewHost(style, height = height) {
    HttpWarningDialog(onConfirm = {}, onDismiss = {})
}

/** LoginScreen opens this inline, behind its ViewModel; the same call with its strings. */
@Composable
private fun SsoRiskHost(style: UiStyle, height: Dp = 640.dp) = DialogPreviewHost(style, height = height) {
    AdaptiveAlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(Res.string.sso_risk_title)) },
        text = { Text(stringResource(Res.string.sso_risk_body)) },
        confirmButton = { AdaptiveTextButton(onClick = {}) { Text(stringResource(Res.string.continue_button)) } },
        dismissButton = { AdaptiveTextButton(onClick = {}) { Text(stringResource(Res.string.cancel)) } },
    )
}
