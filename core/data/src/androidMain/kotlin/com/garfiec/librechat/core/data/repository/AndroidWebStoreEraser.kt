package com.garfiec.librechat.core.data.repository

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Erases one origin's web storage. An artifact's goes with its whole site where WebView can do that;
 * never a web page's, whose site's cookies would go too and may be a sign-in under way. That one, or an
 * older WebView, takes a page of ours loaded at the origin, with nothing requested from the network:
 * `WebStorage.deleteOrigin` leaves localStorage.
 */
class AndroidWebStoreEraser(private val context: Context) : WebStoreEraser {

    override suspend fun erase(name: String): Boolean = withContext(Dispatchers.Main) {
        if (name.endsWith(ARTIFACT_HOST_SUFFIX) && WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
            eraseSite(name)
        } else {
            eraseFromPage(name)
        }
    }

    /** Leaves cookies. */
    override suspend fun eraseEverything(): Boolean = withContext(Dispatchers.Main) {
        WebStorage.getInstance().deleteAllData()
        true
    }

    private suspend fun eraseSite(name: String): Boolean {
        val erased = CompletableDeferred<Unit>()
        WebStorageCompat.deleteBrowsingDataForSite(WebStorage.getInstance(), name) { erased.complete(Unit) }
        return withTimeoutOrNull(MAX_WAIT) { erased.await() } != null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun eraseFromPage(name: String): Boolean {
        // Before the page: it reports to nobody, and could still be at it when a sign-in page loads.
        WebStorage.getInstance().deleteOrigin(name)
        val erased = CompletableDeferred<Boolean>()
        val webView = WebView(context)
        return try {
            webView.settings.javaScriptEnabled = true
            webView.settings.domStorageEnabled = true
            webView.webChromeClient = object : WebChromeClient() {
                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (title == ERASED || title == FAILED) erased.complete(title == ERASED)
                }
            }
            webView.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = WebResourceResponse(
                    "text/html",
                    "UTF-8",
                    (if (request.isForMainFrame) ERASE_PAGE else "").byteInputStream(),
                )
            }
            webView.loadUrl("$name/")
            withTimeoutOrNull(MAX_WAIT) { erased.await() } ?: false
        } finally {
            webView.destroy()
        }
    }

    private companion object {
        val MAX_WAIT = 5.seconds
        const val ERASED = "erased"
        const val FAILED = "failed"

        const val ERASE_PAGE = """<!DOCTYPE html><script>
            (async () => {
              try {
                localStorage.clear();
                const databases = indexedDB.databases ? await indexedDB.databases() : [];
                await Promise.all(databases.map(({ name }) => new Promise((done) => {
                  const request = indexedDB.deleteDatabase(name);
                  request.onsuccess = request.onerror = request.onblocked = done;
                })));
                if (window.caches) for (const name of await caches.keys()) await caches.delete(name);
                document.title = '$ERASED';
              } catch (e) {
                document.title = '$FAILED';
              }
            })();
            </script>"""
    }
}
