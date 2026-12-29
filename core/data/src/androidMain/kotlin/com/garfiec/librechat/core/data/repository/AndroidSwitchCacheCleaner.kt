package com.garfiec.librechat.core.data.repository

import android.webkit.CookieManager
import co.touchlab.kermit.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android switch-cache clear: the web storage of in-chat artifacts and sign-in pages ([WebStores]) and
 * the process-global WebView cookie jar. The jar holds the OAuth `refreshToken` cookie for every
 * server the user has OAuth'd against — per-URL clearing would leave the outgoing account's cookie
 * live (it would be read against the *current* URL), so clear it whole; an interactive OAuth
 * re-issues on demand. WebView instances themselves die with their composables when the switch pops
 * the back stack. Best-effort: a clear failure must never abort the switch itself.
 *
 * Never `WebStorage.deleteAllData()` here: it takes what pinned artifacts saved, which no account owns.
 */
class AndroidSwitchCacheCleaner(private val webStores: WebStores) : SwitchCacheCleaner {
    override suspend fun clearOnSwitch() {
        runCatching {
            withContext(Dispatchers.Main) {
                CookieManager.getInstance().apply {
                    removeAllCookies(null)
                    flush()
                }
            }
        }.onFailure { Logger.w(it) { "Switch cache clear failed" } }
        webStores.eraseAll()
    }

    override suspend fun clearOnSwitchKeepingCookies() = webStores.eraseAll()
}
