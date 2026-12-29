package com.garfiec.librechat.core.common.identity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ArtifactLinkTest {
    private val server = "https://chat.example.com/librechat/"

    @Test
    fun readsTheIdAndVersionOfALinkOnTheServer() {
        assertEquals(ArtifactLink("a-1_X", 3), ArtifactLink.parse("https://chat.example.com/librechat/a/a-1_X?v=3", server))
        assertEquals(ArtifactLink("a1", 12), ArtifactLink.parse("https://CHAT.example.com/librechat/a/a1/?x=1&v=12#top", server))
    }

    @Test
    fun aLinkWithoutAUsableVersionIsTheNewest() {
        listOf("", "?v=", "?v=0", "?v=newest").forEach {
            assertEquals(ArtifactLink("a1", null), ArtifactLink.parse("https://chat.example.com/librechat/a/a1$it", server))
        }
    }

    @Test
    fun anotherServerOrPageIsNoArtifactLink() {
        listOf(
            "https://chat.example.com/a/a1",
            "https://other.example/librechat/a/a1",
            "https://chat.example.com/librechat/c/a1",
            "https://chat.example.com/librechat/a/a1/files",
            "https://chat.example.com/librechat/share/artifact/a1",
            "librechat://chat.example.com/librechat/a/a1",
        ).forEach { assertNull(ArtifactLink.parse(it, server), it) }
    }
}
