package com.garfiec.librechat.core.ui.certificates

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.server.CertificateSummary
import com.garfiec.librechat.core.model.server.ClientCertificate
import com.garfiec.librechat.core.model.server.ClientCertificateImportError
import com.garfiec.librechat.core.model.server.ClientCertificateSource
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.DialogPreviewHost
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme

@PreviewNarrowScreens
@Composable
private fun ClientCertificateNoneMaterialPreview() = SectionHost(UiStyle.MATERIAL, certificate = null)

@PreviewNarrowScreens
@Composable
private fun ClientCertificateNoneGlassPreview() = SectionHost(UiStyle.LIQUID_GLASS, certificate = null)

@PreviewNarrowScreens
@Composable
private fun ClientCertificateSetMaterialPreview() = SectionHost(UiStyle.MATERIAL, certificate(notAfter = 4_102_444_800_000))

@PreviewNarrowScreens
@Composable
private fun ClientCertificateSetGlassPreview() = SectionHost(UiStyle.LIQUID_GLASS, certificate(notAfter = 4_102_444_800_000))

@PreviewNarrowScreens
@Composable
private fun ClientCertificateExpiredMaterialPreview() = SectionHost(UiStyle.MATERIAL, certificate(notAfter = 1_700_000_000_000))

@PreviewNarrowScreens
@Composable
private fun ClientCertificateExpiredGlassPreview() = SectionHost(UiStyle.LIQUID_GLASS, certificate(notAfter = 1_700_000_000_000))

@PreviewNarrowScreens
@Composable
private fun Pkcs12PasswordErrorMaterialPreview() = PasswordHost(UiStyle.MATERIAL)

@PreviewNarrowScreens
@Composable
private fun Pkcs12PasswordErrorGlassPreview() = PasswordHost(UiStyle.LIQUID_GLASS)

@Composable
private fun SectionHost(style: UiStyle, certificate: ClientCertificate?) {
    LibreChatTheme(darkTheme = true, uiStyle = style) {
        Box(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp)) {
            ClientCertificateSection(
                certificate = certificate,
                endpointHost = "chat.example.com",
                endpointPort = 443,
                actions = ClientCertificateActions(
                    onImportPkcs12 = { _, _ -> null },
                    onSelectSystemAlias = { null },
                    onRemove = {},
                ),
            )
        }
    }
}

/** The longest error, in the room a phone leaves with the keyboard up. */
@Composable
private fun PasswordHost(style: UiStyle) {
    DialogPreviewHost(style, height = 400.dp) {
        Pkcs12PasswordDialog(
            error = ClientCertificateImportError.UnsupportedEncryption,
            busy = false,
            onSubmit = {},
            onDismiss = {},
        )
    }
}

private fun certificate(notAfter: Long) = ClientCertificate(
    endpoint = "chat.example.com:443",
    source = ClientCertificateSource.Pkcs12,
    summary = CertificateSummary(
        subject = "alice.appleseed@engineering.example.com",
        names = emptyList(),
        issuer = "Example Home Lab Client CA",
        notBeforeMillis = 1_600_000_000_000,
        notAfterMillis = notAfter,
        sha256 = "3f7ac21b9e04d85c6612ab90ffce7734150d8ea9b26c4f01837d5ae0c94b12f6",
        isAuthority = false,
    ),
    addedAtMillis = 1_600_000_000_000,
)
