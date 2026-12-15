package com.garfiec.librechat.core.ui.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri

/**
 * The owning app first: on Android 11+ the system answers that with `FLAG_ACTIVITY_REQUIRE_NON_BROWSER`;
 * before it, every app is visible, so the default handler is compared with the browsers. Then a Custom
 * Tab, built from the intent contract (an `ACTION_VIEW` carrying the session extra) so no browser
 * library is needed, and last a plain view.
 */
private class AndroidAppLinkOpener(private val context: Context) : AppLinkOpener {
    override fun open(url: String) {
        val uri = url.toUri()
        val view = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        if (openInOwningApp(view)) return
        val tab = Intent(Intent.ACTION_VIEW, uri).putExtras(Bundle().apply { putBinder(EXTRA_SESSION, null) })
        if (!start(tab)) start(Intent(Intent.ACTION_VIEW, uri))
    }

    private fun openInOwningApp(view: Intent): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            start(Intent(view).addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER))
        } else {
            ownedBeforeR(view) && start(Intent(view))
        }

    @Suppress("QueryPermissionsNeeded") // Below Android 11, which is the only time this runs, every app is visible.
    private fun ownedBeforeR(view: Intent): Boolean {
        val pm = context.packageManager
        val target = pm.resolveActivity(view, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName ?: return false
        val probe = Intent(Intent.ACTION_VIEW, BROWSER_PROBE.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
        val browsers = pm.queryIntentActivities(probe, PackageManager.MATCH_ALL).mapTo(mutableSetOf()) { it.activityInfo.packageName }
        // "android" is the chooser: several apps want the link and none is the default.
        return target != CHOOSER_PACKAGE && target !in browsers
    }

    private fun start(intent: Intent): Boolean = try {
        if (context.findActivity() == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

private const val EXTRA_SESSION = "android.support.customtabs.extra.SESSION"
private const val BROWSER_PROBE = "https://example.com"
private const val CHOOSER_PACKAGE = "android"

@Composable
actual fun rememberAppLinkOpener(): AppLinkOpener {
    val context = LocalContext.current
    return remember(context) { AndroidAppLinkOpener(context) }
}
