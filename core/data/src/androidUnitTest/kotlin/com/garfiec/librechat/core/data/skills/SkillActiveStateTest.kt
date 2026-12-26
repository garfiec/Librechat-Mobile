package com.garfiec.librechat.core.data.skills

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** The server's active rule (`resolveSkillActive`) and web's override-deletion on toggle. */
class SkillActiveStateTest {

    private val me = "65f0c0ffee0000000000abcd"
    private val someoneElse = "65f0c0ffee00000000002222"

    private fun active(
        author: String? = someoneElse,
        source: String? = "inline",
        states: Map<String, Boolean> = emptyMap(),
        userId: String? = me,
        defaultActiveOnShare: Boolean = false,
        selectedByAgent: Boolean = false,
    ) = resolveSkillActive("sk", author, source, states, userId, defaultActiveOnShare, selectedByAgent)

    @Test
    fun `an override wins over every default`() {
        assertThat(active(author = me, states = mapOf("sk" to false))).isFalse()
        assertThat(active(source = "deployment", states = mapOf("sk" to false))).isFalse()
        assertThat(active(states = mapOf("sk" to true))).isTrue()
        assertThat(active(states = mapOf("sk" to true), userId = null)).isTrue()
    }

    @Test
    fun `an owned skill defaults on`() {
        assertThat(active(author = me)).isTrue()
    }

    @Test
    fun `a shared skill follows defaultActiveOnShare, off by default`() {
        assertThat(active()).isFalse()
        assertThat(active(defaultActiveOnShare = true)).isTrue()
    }

    @Test
    fun `a deployment skill defaults on for everyone`() {
        assertThat(active(source = "deployment")).isTrue()
        assertThat(active(source = "deployment", userId = null)).isTrue()
    }

    @Test
    fun `a skill the agent's creator selected defaults on, and an override still turns it off`() {
        assertThat(active(selectedByAgent = true)).isTrue()
        assertThat(active(selectedByAgent = true, states = mapOf("sk" to false))).isFalse()
        assertThat(active(selectedByAgent = true, userId = null)).isFalse()
    }

    @Test
    fun `agent selection counts from the version or the day after its commit`() {
        assertThat(agentSelectionActivatesSkills(DetectedBackend("0.9.0-rc1", BackendBuildClass.RC))).isTrue()
        assertThat(agentSelectionActivatesSkills(DetectedBackend("0.8.9", BackendBuildClass.DEV, "2026-12-25"))).isTrue()
        assertThat(agentSelectionActivatesSkills(DetectedBackend("0.8.9", BackendBuildClass.DEV, "2026-12-24"))).isFalse()
        assertThat(agentSelectionActivatesSkills(null)).isFalse()
    }

    @Test
    fun `without a user only deployment skills default on`() {
        assertThat(active(author = me, userId = null)).isFalse()
        assertThat(active(userId = null, defaultActiveOnShare = true)).isFalse()
    }

    @Test
    fun `other overrides do not leak onto this skill`() {
        assertThat(active(author = me, states = mapOf("other" to false))).isTrue()
    }

    @Test
    fun `toggling back to the default deletes the override`() {
        val states = mapOf("sk" to false, "other" to true)
        assertThat(nextSkillStates(states, "sk", active = true, defaultActive = true))
            .containsExactly("other", true)
    }

    @Test
    fun `toggling away from the default stores the override and keeps the others`() {
        val states = mapOf("other" to true)
        assertThat(nextSkillStates(states, "sk", active = false, defaultActive = true))
            .containsExactly("other", true, "sk", false)
    }

    @Test
    fun `turning on a shared skill whose default is off stores true`() {
        assertThat(nextSkillStates(emptyMap(), "sk", active = true, defaultActive = false))
            .containsExactly("sk", true)
    }
}
