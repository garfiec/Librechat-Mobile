package com.garfiec.librechat.feature.agents.viewmodel

import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.AgentRuntimeBinding
import com.garfiec.librechat.feature.agents.AgentContactDisplayData
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Test

class AgentDisplayMappersTest {

    private fun contact(name: String? = null, email: String? = null) = buildJsonObject {
        name?.let { put("name", JsonPrimitive(it)) }
        email?.let { put("email", JsonPrimitive(it)) }
    }

    @Test
    fun `the agent's own support contact wins over the owner`() {
        val agent = Agent(
            id = "a",
            supportContact = contact(name = "Help desk", email = "help@example.com"),
            ownerContact = contact(name = "Dana"),
        )

        assertThat(agent.resolvedContact()).isEqualTo(AgentContactDisplayData("Help desk", "help@example.com"))
        assertThat(agent.toCardDisplayData(BASE).contactName).isEqualTo("Help desk")
    }

    @Test
    fun `the page keeps the database id the permissions and marketplace routes take`() {
        val page = Agent(id = "agent_abc", mongoId = "65f0c0ffee").toDetailDisplayData(BASE)

        assertThat(page.id).isEqualTo("agent_abc")
        assertThat(page.dbId).isEqualTo("65f0c0ffee")
    }

    @Test
    fun `a card fills in the reader's name, and the page keeps the text publishing sends`() {
        val agent = Agent(id = "a", description = "<p>Hi, {{user.name}}!</p>")

        assertThat(agent.toCardDisplayData(BASE, "Ana <3").description).isEqualTo("Hi, Ana <3!")
        assertThat(agent.toCardDisplayData(BASE).description).isEqualTo("Hi!")
        val page = agent.toDetailDisplayData(BASE, "Ana")
        assertThat(page.description).isEqualTo("<p>Hi, {{user.name}}!</p>")
        assertThat(page.profileName).isEqualTo("Ana")
    }

    @Test
    fun `a support contact with only an email shows the email on the card`() {
        val agent = Agent(
            id = "a",
            supportContact = contact(email = " help@example.com "),
            ownerContact = contact(name = "Dana"),
        )

        assertThat(agent.toCardDisplayData(BASE).contactName).isEqualTo("help@example.com")
    }

    @Test
    fun `an empty support contact falls back to the owner`() {
        val agent = Agent(
            id = "a",
            supportContact = contact(name = " ", email = ""),
            ownerContact = contact(name = "Dana"),
        )

        assertThat(agent.resolvedContact()).isEqualTo(AgentContactDisplayData("Dana", null))
    }

    @Test
    fun `the raw author id is never a contact`() {
        val agent = Agent(id = "a", author = "6ad0e1a7db029854749d8540", authorName = null)

        assertThat(agent.resolvedContact()).isNull()
        assertThat(agent.toCardDisplayData(BASE).contactName).isNull()
    }

    @Test
    fun `a blank description and category read as absent`() {
        val card = Agent(id = "a", description = "<p> </p>", category = " ").toCardDisplayData(BASE)

        assertThat(card.description).isNull()
        assertThat(card.categoryValue).isNull()
    }

    private companion object {
        const val BASE = "https://chat.example.com"
    }

    @Test
    fun `a remote agent is marked, and its unused model is not shown`() {
        val listed = Agent(id = "a", runtime = "a2a")
        val expanded = Agent(id = "a", model = "gpt-5", sdkRuntime = AgentRuntimeBinding("travel"))

        assertThat(listed.toCardDisplayData(BASE).isRemote).isTrue()
        assertThat(expanded.toDetailDisplayData(BASE).isRemote).isTrue()
        assertThat(expanded.toDetailDisplayData(BASE).model).isNull()
        assertThat(expanded.copy(runtime = "other").toDetailDisplayData(BASE).isRemote).isFalse()
        assertThat(Agent(id = "a", model = "gpt-5").toDetailDisplayData(BASE).isRemote).isFalse()
    }
}
