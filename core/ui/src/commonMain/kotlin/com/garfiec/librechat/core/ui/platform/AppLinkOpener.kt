package com.garfiec.librechat.core.ui.platform

import androidx.compose.runtime.Composable

/**
 * Opens an http(s) link in the app that owns it when one is installed (Android App Links, iOS
 * universal links), so a GitHub or Linear link lands in that app; otherwise in a browser tab over
 * this app (Custom Tabs, `SFSafariViewController`), so the user comes straight back. Other schemes
 * (mailto:, tel:) go to the system handler.
 */
interface AppLinkOpener {
    fun open(url: String)
}

/** The platform [AppLinkOpener], bound to the composition's context. */
@Composable
expect fun rememberAppLinkOpener(): AppLinkOpener
