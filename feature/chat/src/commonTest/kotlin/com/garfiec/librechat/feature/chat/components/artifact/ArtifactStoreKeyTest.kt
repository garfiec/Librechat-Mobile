package com.garfiec.librechat.feature.chat.components.artifact

import com.garfiec.librechat.core.common.identity.AccountId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ArtifactStoreKeyTest {
    private val account = AccountId("server:user")
    private val chat = artifactHome(conversationId = "c1", shareId = null)
    private val game = Artifact("game", "text/html", "Game", "html", "<p>one</p>")
    private val nameless = game.copy(identifier = "artifact-0", hasIdentifier = false)

    @Test
    fun `an artifact's versions share a key`() {
        assertEquals(artifactStoreKey(account, chat, game), artifactStoreKey(account, chat, game.copy(content = "<p>two</p>", version = 2)))
    }

    @Test
    fun `another artifact or chat or account has another key`() {
        val keys = listOf(
            artifactStoreKey(account, chat, game),
            artifactStoreKey(account, chat, game.copy(identifier = "notes")),
            artifactStoreKey(account, artifactHome("c2", null), game),
            artifactStoreKey(account, artifactHome(null, "c1"), game),
            artifactStoreKey(AccountId("server:other"), chat, game),
            artifactStoreKey(null, chat, game),
        )
        assertEquals(keys.size, keys.toSet().size)
        // One label of a domain name, and a UUID's worth of digits.
        assertTrue(keys.all { Regex("[0-9a-f]{32}").matches(it) })
    }

    @Test
    fun `an artifact without an identifier goes by its text`() {
        assertEquals(artifactStoreKey(account, chat, nameless), artifactStoreKey(account, chat, nameless.copy(identifier = "artifact-90")))
        assertNotEquals(artifactStoreKey(account, chat, nameless), artifactStoreKey(account, chat, nameless.copy(content = "<p>two</p>")))
        // One whose author chose the stand-in's name is not it.
        assertNotEquals(artifactStoreKey(account, chat, nameless), artifactStoreKey(account, chat, nameless.copy(hasIdentifier = true)))
    }

    @Test
    fun `before the chat has an id the same identifier is not enough`() {
        assertNotEquals(artifactStoreKey(account, null, game), artifactStoreKey(account, null, game.copy(content = "<p>two</p>")))
    }
}
