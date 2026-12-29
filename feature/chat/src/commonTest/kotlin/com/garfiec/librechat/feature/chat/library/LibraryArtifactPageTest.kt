package com.garfiec.librechat.feature.chat.library

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LibraryArtifactPageTest {
    private val words =
        LibraryPlaceWords(absent = "absent", failed = "</script>", again = "again", strict = "strict", nested = "nested")
    private val html = LibraryArtifactPage("https://art.example.com/exhibit/t/view", "https://chat.example.com", dark = false, words)
        .html("function __sb_post(m){}")

    @Test
    fun callsAreAnsweredOffWhereNothingIsLive() {
        assertTrue("var isLive = false;" in html)
        assertTrue("from.postMessage({ id: data.id, answer: { ok: false, code: 'off' } })" in html)
    }

    @Test
    fun linksArePassedOnOnlyWhileTheUserDoesSomethingInThePage() {
        val branch = html.substringAfter("'exhibit/link-refused') {").substringBefore("return true;").trim()
        assertEquals("if (isActive()) __sb_post({ method: data.method, params: data.params || null });", branch)
    }

    @Test
    fun aPageThatSaysHelloIsNotReportedSilent() {
        assertTrue("clearTimeout(silence)" in html.substringAfter("!== 'exhibit/hello') return;").substringBefore("port ="))
    }

    @Test
    fun everyFrameCanAskWhetherAnAddressParses() {
        assertTrue("if (!URL.canParse) URL.canParse = function (url, base)" in LibraryArtifactPage.AT_DOCUMENT_START)
        assertTrue("delete window[name]" in LibraryArtifactPage.AT_DOCUMENT_START)
    }

    @Test
    fun wordsCannotEndTheScript() {
        assertEquals(1, html.split("</script>").size - 1)
    }
}
