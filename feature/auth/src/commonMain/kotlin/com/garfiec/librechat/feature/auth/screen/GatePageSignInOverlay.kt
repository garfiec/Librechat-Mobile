package com.garfiec.librechat.feature.auth.screen

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * The gate's own sign-in page, full screen over the server screen, for a gate the browser sign-in
 * can't use. Ends when the gate sends the page back to the server with its session cookie set.
 * [keepProviderSession] when the server's own sign-in follows: the page leaves its identity provider
 * session for it ([GatePageSession]) instead of clearing the jar.
 */
@Composable
fun GatePageSignInOverlay(
    portalUrl: String,
    serverUrl: String,
    onSignInComplete: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    keepProviderSession: Boolean = false,
) {
    GatePageSignInFrame(onClose = onClose, modifier = modifier) { webViewModifier ->
        GatePageWebView(
            portalUrl = portalUrl,
            serverUrl = serverUrl,
            keepProviderSession = keepProviderSession,
            onSignInComplete = onSignInComplete,
            onFail = onClose,
            modifier = webViewModifier,
        )
    }
}

/**
 * Loads [portalUrl] in an in-app web view, with a cleared cookie jar, and reports the cookies set
 * for [serverUrl] (the app's own excluded) once the sign-in comes back to [serverUrl]'s authority
 * ([GatePageCompletion]). [onFail] when the page can't load or the gate set no cookie. A completed
 * sign-in clears the jar, or with [keepProviderSession] hands it to [GatePageSession].
 */
@Composable
internal expect fun GatePageWebView(
    portalUrl: String,
    serverUrl: String,
    keepProviderSession: Boolean,
    onSignInComplete: (String) -> Unit,
    onFail: () -> Unit,
    modifier: Modifier = Modifier,
)
