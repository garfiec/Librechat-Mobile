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
    fun aRefusedLinkIsPassedOn() {
        assertTrue("'exhibit/link-refused'" in html)
    }

    @Test
    fun wordsCannotEndTheScript() {
        assertEquals(1, html.split("</script>").size - 1)
    }
}
