package com.garfiec.librechat.feature.chat.components

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ExpansionStatesTest {

    @Test
    fun `the saved side takes the live side's state once`() {
        val store = ExpansionStates()
        store.record("codeexec:call_0", true)

        assertThat(store.take("codeexec:call_0")).isTrue()
        // A later card reusing the id (an older turn composing for the first time) starts fresh.
        assertThat(store.take("codeexec:call_0")).isNull()
    }

    @Test
    fun `the latest toggle is the one handed over`() {
        val store = ExpansionStates()
        store.record("workspace:msg-1", true)
        store.record("workspace:msg-1", false)

        assertThat(store.take("workspace:msg-1")).isFalse()
    }

    @Test
    fun `only the last message, once nothing streams, takes the live reply's scope`() {
        val pane = ExpansionPane.PRIMARY

        assertThat(settledReplyScope(pane, isLast = true, isStreaming = false)).isEqualTo(pane)
        assertThat(settledReplyScope(pane, isLast = false, isStreaming = false)).isNull()
        assertThat(settledReplyScope(pane, isLast = true, isStreaming = true)).isNull()
    }

    @Test
    fun `clearing a pane drops what no saved card took, and only in that pane`() {
        val store = ExpansionStates()
        val primaryKey = "${ExpansionPane.PRIMARY}|codeexec:call_0"
        val secondaryKey = "${ExpansionPane.SECONDARY}|codeexec:call_0"
        store.record(primaryKey, true)
        store.record(secondaryKey, true)

        store.clear(ExpansionPane.PRIMARY)

        assertThat(store.take(primaryKey)).isNull()
        assertThat(store.take(secondaryKey)).isTrue()
    }

    @Test
    fun `an open row is found by its call's id, a memory row by the id before its index`() {
        val scope = ExpansionPane.PRIMARY
        val store = ExpansionStates()
        store.record("$scope|memory:${memoryCardStateKey("call_1", 0)}", true)
        store.record("$scope|codeexec:call_2", false)

        assertThat(store.anyOpen(scope, listOf("call_1"))).isTrue()
        assertThat(store.anyOpen(scope, listOf("call_2"))).isFalse()
        assertThat(store.anyOpen(ExpansionPane.SECONDARY, listOf("call_1"))).isFalse()
    }
}
