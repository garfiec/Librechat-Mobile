package com.garfiec.librechat.feature.chat.components.artifact

import android.content.res.AssetManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.garfiec.librechat.core.data.repository.ARTIFACT_HOST_SUFFIX
import com.garfiec.librechat.core.data.repository.WebStores
import com.garfiec.librechat.feature.chat.components.web.VendoredWebAssets
import org.koin.compose.koinInject
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference

/**
 * The origin an artifact's page runs at, which is what keeps its storage apart. Each is a domain of its
 * own, not a subdomain of a shared one, where pages could leave each other cookies.
 */
internal fun artifactOrigin(storeKey: String): String = "https://$storeKey$ARTIFACT_HOST_SUFFIX"

/**
 * The origin of [artifact]'s page in a chat, null as the key is. Noted for erasing with the account when
 * the page runs its author's script; the others save nothing.
 */
@Composable
internal fun rememberInChatOrigin(artifact: Artifact): String? {
    val origin = rememberArtifactStoreKey(artifact)?.let(::artifactOrigin)
    val webStores = koinInject<WebStores>()
    val saves = ArtifactWebContent.bringsOwnLook(artifact.type)
    LaunchedEffect(origin, saves) { if (origin != null && saves) webStores.opened(origin) }
    return origin
}

/**
 * Serves an artifact's page from memory, at the root of [origin] with the vendored assets beside it.
 * Loaded from a string instead, a page loses its fragment and history state whenever Back returns to
 * an entry.
 *
 * With a null [origin] the page sits beside the assets at their own `file://` address ([assetBase]).
 * Only pins made before origins existed may ask for that: what they saved is there, shared between them.
 */
internal class ArtifactSite(
    private val origin: String?,
    private val assetBase: String,
    private val assets: AssetManager,
) {
    private val host = origin?.substringAfter("://")
    private val pageUrl = if (origin != null) "$origin/" else assetBase + SHARED_STORE_PAGE
    private val html = AtomicReference("")

    fun show(webView: WebView, html: String) {
        this.html.set(html)
        webView.loadUrl(pageUrl)
    }

    /**
     * SECURITY: whether to refuse [request], a navigation started from the page. A link in one (a docx
     * hyperlink, an HTML artifact's <a>) would otherwise replace the page with a remote one, running its
     * script with any bridges bound. A form POST never reaches `shouldOverrideUrlLoading`; the
     * artifact CSPs' `form-action 'none'` covers it.
     */
    fun refuses(request: WebResourceRequest): Boolean {
        if (!request.isForMainFrame) return false
        return when (request.url.scheme?.lowercase()) {
            "about", "data", "blob" -> false
            "file" -> host != null
            "https" -> host == null || request.url.host != host
            else -> true
        }
    }

    /**
     * Answers everything asked of the page's own host, so nothing for it goes to the network. A page can
     * give itself any path (`pushState`) and reload there: every document is the page, and an asset is
     * found by the end of its path.
     */
    fun answer(request: WebResourceRequest): WebResourceResponse? {
        if (host == null) {
            val url = request.url.toString().substringBefore('#').substringBefore('?')
            return if (request.isForMainFrame && url == pageUrl) page() else null
        }
        if (request.url.host != host) return null
        if (request.isForMainFrame) return page()
        val path = request.url.path.orEmpty()
        return VendoredWebAssets.FILES.firstOrNull { path.endsWith("/$it") }?.let(::asset) ?: notFound()
    }

    private fun page() = WebResourceResponse(
        "text/html",
        "UTF-8",
        HTTP_OK,
        "OK",
        // A remote image's host must not learn the origin, nor refuse the image for it.
        mapOf("Referrer-Policy" to "no-referrer"),
        html.get().byteInputStream(),
    )

    private fun asset(file: String): WebResourceResponse? {
        val type = when (file.substringAfterLast('.')) {
            "js" -> "text/javascript"
            "css" -> "text/css"
            else -> "application/octet-stream"
        }
        return try {
            WebResourceResponse(type, "UTF-8", assets.open(assetBase.removePrefix(ASSET_URL) + file))
        } catch (_: IOException) {
            null
        }
    }

    private fun notFound() =
        WebResourceResponse("text/plain", "UTF-8", HTTP_NOT_FOUND, "Not Found", emptyMap(), "".byteInputStream())

    private companion object {
        /** Pins saved data at this address: changing it loses that data. No such asset exists. */
        const val SHARED_STORE_PAGE = "artifact-page.html"
        const val ASSET_URL = "file:///android_asset/"
        const val HTTP_OK = 200
        const val HTTP_NOT_FOUND = 404
    }
}
