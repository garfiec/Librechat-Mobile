package com.garfiec.librechat.feature.chat.library

import android.content.Context
import androidx.webkit.WebViewCompat

internal class AndroidLivePageSupport(private val context: Context) : LivePageSupport {
    /** Read each time: the WebView is updated while the app is installed. */
    override fun mayServe(): Boolean = isRecentEnough(WebViewCompat.getCurrentWebViewPackage(context)?.versionName)

    internal companion object {
        /** Before this one Chromium ignores the `Connection-Allowlist` header. */
        private const val MIN_CHROMIUM = 152

        fun isRecentEnough(versionName: String?): Boolean =
            (versionName?.substringBefore('.')?.toIntOrNull() ?: 0) >= MIN_CHROMIUM
    }
}
