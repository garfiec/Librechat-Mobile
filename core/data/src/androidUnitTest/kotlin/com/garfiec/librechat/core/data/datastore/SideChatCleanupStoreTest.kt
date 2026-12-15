package com.garfiec.librechat.core.data.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.garfiec.librechat.core.common.identity.AccountId
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SideChatCleanupStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `each account keeps its own leftovers`() = runTest {
        val store = SideChatCleanupStore(
            PreferenceDataStoreFactory.create(scope = backgroundScope) { tmp.newFile("p.preferences_pb") },
        )
        val a = AccountId("srv:a")
        val b = AccountId("srv:b")

        store.add(a, "c1")
        store.add(a, "c2")
        store.add(b, "c3")
        store.remove(a, "c1")

        assertThat(store.pending(a)).containsExactly("c2")
        assertThat(store.pending(b)).containsExactly("c3")
    }
}
