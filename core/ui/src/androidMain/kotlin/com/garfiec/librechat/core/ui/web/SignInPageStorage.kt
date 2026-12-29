package com.garfiec.librechat.core.ui.web

import android.webkit.WebView
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Keeps what the sign-in pages in one WebView save to their own account: `SignInPages`, which this module
 * can't reach. The app shell provides it.
 */
interface SignInPageStorage {
    /** Returns once nothing of the last account can reach the pages; the first one loads only then. */
    suspend fun prepare()

    /** For a page that didn't load, whose address the WebView commits all the same. */
    fun failed(url: String)

    /** For each address the WebView commits. */
    fun opened(url: String)
}

val LocalSignInPageStorage = staticCompositionLocalOf<((WebView) -> SignInPageStorage)?> { null }
