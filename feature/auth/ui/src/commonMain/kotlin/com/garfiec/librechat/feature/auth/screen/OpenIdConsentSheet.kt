package com.garfiec.librechat.feature.auth.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.platform.rememberAppLinkOpener
import com.garfiec.librechat.feature.auth.resources.Res
import com.garfiec.librechat.feature.auth.resources.continue_button
import com.garfiec.librechat.feature.auth.resources.openid_consent_body
import com.garfiec.librechat.feature.auth.resources.openid_consent_title
import com.garfiec.librechat.feature.auth.resources.openid_decline
import com.garfiec.librechat.feature.auth.resources.privacy_policy
import com.garfiec.librechat.feature.auth.resources.terms_of_service
import com.garfiec.librechat.feature.auth.viewmodel.OpenIdConsent
import com.garfiec.librechat.feature.auth.viewmodel.PolicyLinks
import org.jetbrains.compose.resources.stringResource

/**
 * The server's policies, reviewed before OpenID's automatic sign-in leaves the app. Continue sits in
 * thumb reach; dismissing the sheet declines and stays on the form.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OpenIdConsentSheet(
    consent: OpenIdConsent,
    links: PolicyLinks,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
) {
    AdaptiveModalBottomSheet(
        onDismissRequest = onDecline,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        OpenIdConsentBody(consent = consent, links = links, onAccept = onAccept, onDecline = onDecline)
    }
}

/** The sheet's content; policy links open in a browser tab over the app, so the user returns to this sheet. */
@Composable
internal fun OpenIdConsentBody(
    consent: OpenIdConsent,
    links: PolicyLinks,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val linkOpener = rememberAppLinkOpener()
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
        Text(
            text = stringResource(Res.string.openid_consent_title, consent.providerLabel ?: OPENID_DEFAULT_LABEL),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.size(8.dp))
        Text(
            text = stringResource(Res.string.openid_consent_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        consent.terms?.let { terms ->
            Column(modifier = Modifier.padding(top = 12.dp).heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                TermsBody(terms)
            }
        }
        Spacer(Modifier.size(8.dp))
        links.termsOfServiceUrl?.let { url ->
            PolicyLinkRow(stringResource(Res.string.terms_of_service)) { linkOpener.open(url) }
        }
        links.privacyPolicyUrl?.let { url ->
            PolicyLinkRow(stringResource(Res.string.privacy_policy)) { linkOpener.open(url) }
        }
        Spacer(Modifier.size(16.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            AdaptiveOutlinedButton(onClick = onDecline) { Text(stringResource(Res.string.openid_decline)) }
            AdaptiveButton(onClick = onAccept) { Text(stringResource(Res.string.continue_button)) }
        }
    }
}

@Composable
private fun PolicyLinkRow(label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(20.dp))
    }
}

/** Upstream's own fallback when `openidLabel` is unset. */
private const val OPENID_DEFAULT_LABEL = "OpenID"
