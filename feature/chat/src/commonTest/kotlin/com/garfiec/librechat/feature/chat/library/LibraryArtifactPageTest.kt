package com.garfiec.librechat.feature.chat.library

import kotlin.test.Test
import kotlin.test.assertTrue

class LibraryArtifactPageTest {
    private val html = LibraryArtifactPage("https://art.example.com/exhibit/t/view", "https://chat.example.com", dark = false)
        .html("function __sb_post(m){}")

    @Test
    fun everyCallOfALivePageIsAnsweredOff() {
        assertTrue("port.postMessage({ id: data.id, answer: { ok: false, code: 'off' } })" in html)
    }

    @Test
    fun aRefusedLinkIsPassedOn() {
        assertTrue("'exhibit/link-refused'" in html)
    }
}
