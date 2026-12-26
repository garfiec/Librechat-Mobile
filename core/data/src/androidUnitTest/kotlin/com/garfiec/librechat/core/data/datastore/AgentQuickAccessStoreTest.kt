package com.garfiec.librechat.core.data.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.AgentShortcutRecord
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class AgentQuickAccessStoreTest {

    @get:Rule
    val tmpFolder = TemporaryFolder()

    private val testDispatcher = UnconfinedTestDispatcher()

    private fun createStore(
        name: String,
        accountProvider: InMemoryActiveAccountProvider = InMemoryActiveAccountProvider().apply {
            set(AccountId("srv:alice"))
        },
    ): AgentQuickAccessStore {
        val ds = PreferenceDataStoreFactory.create { File(tmpFolder.root, "$name.preferences_pb") }
        return AgentQuickAccessStore(ds, accountProvider)
    }

    @Test
    fun defaultAgentId_isAccountScopedAndClearable() = runTest(testDispatcher) {
        val accounts = InMemoryActiveAccountProvider().apply { set(AccountId("srv:alice")) }
        val store = createStore("default-agent", accounts)

        assertThat(store.defaultAgentId.first()).isNull()
        store.setDefaultAgentId("agent_1")
        assertThat(store.defaultAgentId.first()).isEqualTo("agent_1")

        // Switching accounts isolates the default agent slot.
        accounts.set(AccountId("srv:bob"))
        assertThat(store.defaultAgentId.first()).isNull()

        accounts.set(AccountId("srv:alice"))
        assertThat(store.defaultAgentId.first()).isEqualTo("agent_1")
        store.setDefaultAgentId(null)
        assertThat(store.defaultAgentId.first()).isNull()
    }

    @Test
    fun rememberAgents_recordAgentUsed_andForgetAgent_roundTripCleanly() = runTest(testDispatcher) {
        val store = createStore("agents-cache")

        store.rememberAgents(
            listOf(
                Agent(id = "a1", name = "Writer", model = "gpt-5"),
                Agent(id = "a2", name = "Coder", model = "claude-sonnet"),
            ),
        )
        store.recordAgentUsed("a2")
        store.recordAgentUsed("a1")
        store.setDefaultAgentId("a1")

        assertThat(store.cachedAgents.first().map { it.id }).containsExactly("a1", "a2").inOrder()
        assertThat(store.recentAgentIds.first()).containsExactly("a1", "a2").inOrder()

        store.forgetAgent("a1")

        assertThat(store.cachedAgents.first().map { it.id }).containsExactly("a2")
        assertThat(store.recentAgentIds.first()).containsExactly("a2")
        assertThat(store.defaultAgentId.first()).isNull()
    }

    @Test
    fun pinnedShortcuts_saveReplaceAndRemove() = runTest(testDispatcher) {
        val store = createStore("pinned-shortcuts")
        val record = AgentShortcutRecord(
            shortcutId = AgentShortcutRecord.idFor("srv:alice", "a1"),
            accountId = "srv:alice",
            agentId = "a1",
            label = "Writer",
            customLabel = "My Writer",
            emoji = "✍️",
        )

        store.savePinnedShortcut(record)
        assertThat(store.pinnedShortcuts.first()).containsExactly(record)

        val updated = record.copy(label = "Writer v2")
        store.savePinnedShortcut(updated)
        assertThat(store.pinnedShortcuts.first()).containsExactly(updated)

        store.removePinnedShortcut(record.shortcutId)
        assertThat(store.pinnedShortcuts.first()).isEmpty()
    }
}
