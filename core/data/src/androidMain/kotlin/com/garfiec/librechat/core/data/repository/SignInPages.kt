package com.garfiec.librechat.core.data.repository

import android.net.Uri
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray

/**
 * Keeps the web storage of the sign-in pages in [webView] to their own account. Pages from before
 * [WebStores] noted any can't be erased with it, so the first page at an origin not noted when the WebView
 * was made gets its storage emptied as it starts; cookies stay. A WebView without document-start scripts
 * can't do that before the page has read it, and doesn't. One per WebView, main thread only.
 */
class SignInPages(private val webStores: WebStores, private val webView: WebView) {

    private var failedUrl: String? = null

    /** Once, and the first page may load only after it. */
    suspend fun prepare() {
        webStores.awaitPagesErased()
        val noted = webStores.notedAmongUnnoted() ?: return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        // Never replaced: a document can start before or after its commit is reported here.
        WebViewCompat.addDocumentStartJavaScript(webView, emptyingScript(noted), setOf("*"))
    }

    /** For a page that didn't load: WebView commits its error page under the same address. */
    fun failed(url: String) {
        failedUrl = url.substringBefore('#')
    }

    /** For each address the WebView commits. */
    fun opened(url: String) {
        if (url.substringBefore('#') == failedUrl) return
        originOf(url)?.let(webStores::opened)
    }

    /** The origin of a committed (so canonical) address, spelled as `location.origin` is. */
    private fun originOf(url: String): String? {
        val uri = Uri.parse(url)
        if (uri.scheme != "https" && uri.scheme != "http") return null
        return uri.encodedAuthority?.substringAfterLast('@')?.let { "${uri.scheme}://$it" }
    }
}

/**
 * Empties localStorage and IndexedDB at an origin not in [noted], once in a WebView. What is done is kept
 * in sessionStorage, which is new with each WebView and is put back when the page clears it: first the
 * databases dealt with, then `done` when all are. A database is deleted ahead of the first `open` of it,
 * which then waits its turn; `databases()` finds the rest, on the next page if this one is left before.
 */
internal fun emptyingScript(noted: Set<String>): String = """
(() => {
  if (!location.protocol.startsWith('http') || ${JSONArray(noted)}.includes(location.origin)) return;
  const KEY = 'app-emptied', DONE = 'done';
  let tab;
  try { tab = sessionStorage; } catch (e) { return; }
  if (tab.getItem(KEY) === null) {
    if (window !== top) return;
    tab.setItem(KEY, '[]');
    localStorage.clear();
  }
  const clear = Storage.prototype.clear;
  Storage.prototype.clear = function () {
    const state = tab.getItem(KEY);
    clear.call(this);
    if (this === tab) tab.setItem(KEY, state ?? DONE);
  };
  addEventListener('pagehide', () => { if (tab.getItem(KEY) === null) tab.setItem(KEY, DONE); });
  if (tab.getItem(KEY) === DONE) return;
  const drop = (name) => {
    try {
      const dealtWith = JSON.parse(tab.getItem(KEY) ?? '"done"');
      if (!Array.isArray(dealtWith) || dealtWith.includes(name)) return;
      indexedDB.deleteDatabase(name);
      tab.setItem(KEY, JSON.stringify([...dealtWith, name]));
    } catch (e) {}
  };
  const open = IDBFactory.prototype.open;
  IDBFactory.prototype.open = function (name) {
    if (arguments.length) drop(String(name));
    return open.apply(this, arguments);
  };
  indexedDB.databases().then((all) => {
    all.forEach(({ name }) => drop(name));
    tab.setItem(KEY, DONE);
  }, () => {});
})();
""".trim()
