package com.garfiec.librechat.core.ui.platform

import androidx.compose.runtime.Composable
import platform.Foundation.NSURL
import platform.SafariServices.SFSafariViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenURLOptionUniversalLinksOnly

/**
 * A universal link the owning app claims opens there; any other http(s) link in Safari's view over the
 * app. Other schemes (mailto:, tel:) go to the system: `SFSafariViewController` throws on them.
 */
private object IosAppLinkOpener : AppLinkOpener {
    override fun open(url: String) {
        val link = NSURL.URLWithString(url) ?: return
        if (link.scheme?.lowercase() !in WEB_SCHEMES) {
            UIApplication.sharedApplication.openURL(link, options = emptyMap<Any?, Any>(), completionHandler = null)
            return
        }
        val options = mapOf<Any?, Any>(UIApplicationOpenURLOptionUniversalLinksOnly to true)
        // The handler runs on the main queue.
        UIApplication.sharedApplication.openURL(link, options = options) { opened ->
            if (!opened) presentInSafari(link)
        }
    }

    private fun presentInSafari(link: NSURL) {
        val from = currentTopmostViewController()
        if (from == null) {
            UIApplication.sharedApplication.openURL(link, options = emptyMap<Any?, Any>(), completionHandler = null)
            return
        }
        from.presentViewController(SFSafariViewController(uRL = link), animated = true, completion = null)
    }
}

private val WEB_SCHEMES = setOf("http", "https")

@Composable
actual fun rememberAppLinkOpener(): AppLinkOpener = IosAppLinkOpener
