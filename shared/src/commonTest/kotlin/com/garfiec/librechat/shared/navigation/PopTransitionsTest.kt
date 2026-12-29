package com.garfiec.librechat.shared.navigation

import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.garfiec.librechat.feature.chat.navigation.Chat
import kotlin.test.Test
import kotlin.test.assertEquals

class PopTransitionsTest {

    @Test
    fun defaultContentKey_matchesTheKeyEntryProviderGivesAnEntry() {
        val provider = entryProvider<NavKey> { entry<Chat> { } }
        val key = Chat(conversationId = "c1")

        assertEquals(provider(key).contentKey, defaultContentKey(key))
    }

    @Test
    fun slideBackOffset_frontFollowsTheFingerAndBothPagesEndInPlace() {
        assertEquals(0f, slideBackOffset(front = true, pose = 0f, commit = 0f))
        assertEquals(0.4f, slideBackOffset(front = true, pose = 0.4f, commit = 0f))
        assertEquals(1f, slideBackOffset(front = true, pose = 0.4f, commit = 1f))
        assertEquals(-0.3f, slideBackOffset(front = false, pose = 0f, commit = 0f))
        assertEquals(0f, slideBackOffset(front = false, pose = 0.4f, commit = 1f))
    }
}
