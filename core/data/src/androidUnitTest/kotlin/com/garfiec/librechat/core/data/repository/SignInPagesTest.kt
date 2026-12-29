package com.garfiec.librechat.core.data.repository

import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertContains
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SignInPagesTest {
    private val webStores = mockk<WebStores>(relaxed = true)
    private val webView = mockk<WebView>()
    private val pages = SignInPages(webStores, webView)
    private val scripts = mutableListOf<String>()

    @Before
    fun setUp() {
        mockkStatic(WebViewFeature::class, WebViewCompat::class)
        every { WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) } returns true
        every { WebViewCompat.addDocumentStartJavaScript(webView, capture(scripts), setOf("*")) } returns mockk()
    }

    @After
    fun tearDown() = unmockkStatic(WebViewFeature::class, WebViewCompat::class)

    @Test
    fun `one script, with the origins noted at the start, serves the whole sign-in`() = runTest {
        coEvery { webStores.notedAmongUnnoted() } returns setOf("https://seen.example")
        pages.prepare()

        pages.opened("https://user@login.example:8443/authorize?x=1")
        pages.opened("https://login.example:8443/password")
        pages.opened("about:blank")

        assertContains(scripts.single(), "[\"https:\\/\\/seen.example\"]")
        verify(exactly = 2) { webStores.opened("https://login.example:8443") }
        verify(exactly = 2) { webStores.opened(any()) }
    }

    @Test
    fun `a page that failed to load leaves its origin to be emptied the next time`() {
        pages.failed("https://login.example/authorize")
        pages.opened("https://login.example/authorize#top")
        verify(exactly = 0) { webStores.opened(any()) }

        pages.opened("https://login.example/")
        verify(exactly = 1) { webStores.opened("https://login.example") }
    }

    @Test
    fun `no script when nothing old can be there`() = runTest {
        coEvery { webStores.notedAmongUnnoted() } returns null

        pages.prepare()

        assertEquals(emptyList(), scripts)
    }
}
