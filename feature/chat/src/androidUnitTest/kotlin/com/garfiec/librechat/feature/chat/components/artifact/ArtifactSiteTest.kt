package com.garfiec.librechat.feature.chat.components.artifact

import android.content.res.AssetManager
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtifactSiteTest {
    private val base = "file:///android_asset/res/files/web/"
    private val assets = mockk<AssetManager> {
        every { open(any()) } answers { firstArg<String>().byteInputStream() }
    }
    private val origin = artifactOrigin("abc")
    private val webView = mockk<WebView>(relaxed = true)
    private val site = ArtifactSite(origin, base, assets).apply { show(webView, "<p>page</p>") }
    private val sharedStore = ArtifactSite(null, base, assets).apply { show(webView, "<p>old</p>") }

    private fun request(url: String, mainFrame: Boolean = false) = mockk<WebResourceRequest> {
        every { this@mockk.url } returns Uri.parse(url)
        every { isForMainFrame } returns mainFrame
    }

    private fun ArtifactSite.text(url: String, mainFrame: Boolean = false) =
        answer(request(url, mainFrame))?.data?.reader()?.readText()

    @Test
    fun `the page and its assets are served at the artifact's origin`() {
        verify { webView.loadUrl("https://abc.invalid/") }
        assertEquals("<p>page</p>", site.text("https://abc.invalid/", mainFrame = true))
        assertEquals("res/files/web/react/react.production.min.js", site.text("https://abc.invalid/react/react.production.min.js"))
        assertEquals("text/javascript", site.answer(request("https://abc.invalid/mermaid/mermaid.min.js"))?.mimeType)
        assertEquals("text/css", site.answer(request("https://abc.invalid/highlight/github.min.css"))?.mimeType)
    }

    @Test
    fun `a page reloaded at a path it gave itself still loads, assets too`() {
        assertEquals("<p>page</p>", site.text("https://abc.invalid/notes/1?edit#top", mainFrame = true))
        assertEquals("res/files/web/babel/babel.min.js", site.text("https://abc.invalid/notes/babel/babel.min.js"))
    }

    @Test
    fun `nothing asked of the page's own host reaches the network`() {
        listOf(
            "https://abc.invalid/data.json",
            "http://abc.invalid/x.js",
            "https://abc.invalid:8443/",
            "https://abc.invalid/../AndroidManifest.xml",
        ).forEach { assertEquals(404, assertNotNull(site.answer(request(it)), it).statusCode, it) }
        assertNull(site.answer(request("https://example.com/a.png")))
    }

    @Test
    fun `only the page's own origin can be navigated to`() {
        listOf("https://abc.invalid/about", "blob:https://abc.invalid/1", "data:text/html,x", "about:blank")
            .forEach { assertFalse(site.refuses(request(it, mainFrame = true)), it) }
        listOf("https://def.invalid/", "http://abc.invalid/", "https://example.com/", "file:///android_asset/x.html", "intent://x")
            .forEach { assertTrue(site.refuses(request(it, mainFrame = true)), it) }
    }

    @Test
    fun `a pin from before origins existed keeps the address its data is at`() {
        verify { webView.loadUrl("file:///android_asset/res/files/web/artifact-page.html") }
        assertEquals("<p>old</p>", sharedStore.text(base + "artifact-page.html#a", mainFrame = true))
        assertNull(sharedStore.answer(request(base + "react/react.production.min.js")))
        assertFalse(sharedStore.refuses(request(base + "artifact-page.html", mainFrame = true)))
        assertTrue(sharedStore.refuses(request("https://example.com/", mainFrame = true)))
    }
}
