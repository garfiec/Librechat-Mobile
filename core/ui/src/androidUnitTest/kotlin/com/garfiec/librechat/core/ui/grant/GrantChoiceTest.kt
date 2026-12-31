package com.garfiec.librechat.core.ui.grant

import com.garfiec.librechat.core.model.code.CodeWorkspaceSelection
import com.garfiec.librechat.core.model.schedule.MCP_ALL
import com.garfiec.librechat.core.model.schedule.RunGrantTools
import com.garfiec.librechat.core.model.schedule.ScheduleAuthorization
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentOffer
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import com.garfiec.librechat.core.model.schedule.ScheduledMcpResource
import com.garfiec.librechat.core.model.schedule.ScheduledMcpTarget
import com.garfiec.librechat.core.model.schedule.ScheduledMcpToolSelection
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Where the owner's choice of tools starts, and what Confirm sends for it. */
class GrantChoiceTest {

    private fun target(server: String, vararg tools: String) = ScheduledMcpTarget(
        resource = ScheduledMcpResource(serverName = server),
        permittedTools = listOf(ScheduledMcpToolSelection(agentId = "a", tools = tools.toList())),
    )

    private val offer = ScheduleMcpConsentView(
        targets = listOf(target("github", "list_prs", "merge"), target("slack", MCP_ALL, "post")),
        tools = RunGrantTools(offered = listOf("web_search", "execute_code")),
        offer = ScheduleMcpConsentOffer(digest = "d", maxLifetimeHours = 168, everything = true),
    )

    private val base = ScheduleAuthorization(offerDigest = "d", lifetimeHours = 168, allow = emptyMap())

    @Test
    fun a_new_grant_that_can_be_whole_starts_whole_with_every_box_ticked() {
        val choice = GrantChoice.from(offer)

        assertThat(choice.everything).isTrue()
        assertThat(choice.allow["github"]).containsExactly("list_prs", "merge")
        assertThat(choice.other).containsExactly("execute_code", "web_search")
        val sent = choice.applyTo(base)
        assertThat(sent.allow).isEmpty()
        assertThat(sent.everything).isTrue()
        assertThat(sent.tools).isNull()
        assertThat(sent.ask).isNull()
    }

    @Test
    fun a_new_or_revoked_grant_can_start_empty_but_a_stored_one_starts_from_what_it_allows() {
        val choice = GrantChoice.from(offer, startsEmpty = true)
        assertThat(choice.allowsSomething).isFalse()
        assertThat(choice.withEverything(true).applyTo(base).everything).isTrue()

        val stored = offer.copy(revision = "r1", allowed = mapOf("github" to listOf("merge")))
        assertThat(GrantChoice.from(stored, startsEmpty = true).allow["github"]).containsExactly("merge")
        assertThat(GrantChoice.from(stored.copy(everything = true), startsEmpty = true).everything).isTrue()

        val revoked = stored.copy(everything = true, state = "revoked")
        assertThat(GrantChoice.from(revoked, startsEmpty = true).allowsSomething).isFalse()
    }

    @Test
    fun a_stored_tool_by_tool_grant_starts_from_what_it_allows_and_a_changed_tool_starts_unticked() {
        val stored = offer.copy(
            revision = "r1",
            allowed = mapOf("github" to listOf("list_prs", "merge")),
            changed = mapOf("github" to listOf("merge")),
            tools = offer.tools.copy(allowed = listOf("web_search", "gone")),
        )

        val choice = GrantChoice.from(stored)

        assertThat(choice.everything).isFalse()
        assertThat(choice.allow["github"]).containsExactly("list_prs")
        assertThat(choice.allow["slack"]).isEmpty()
        assertThat(choice.other).containsExactly("web_search")
        assertThat(choice.isWhereItStarts(stored)).isTrue()
        assertThat(choice.withTool(stored, "github", "merge", ticked = true).isWhereItStarts(stored)).isFalse()
    }

    @Test
    fun the_whole_server_ticks_every_tool_and_keeps_them_ticked() {
        val start = GrantChoice.from(offer).withEverything(false).withTool(offer, "slack", MCP_ALL, ticked = false)
        val whole = start.withTool(offer, "slack", MCP_ALL, ticked = true)

        assertThat(whole.allow["slack"]).containsExactly(MCP_ALL, "post")
        assertThat(whole.withTool(offer, "slack", "post", ticked = false).allow["slack"]).contains("post")
    }

    @Test
    fun tool_by_tool_sends_every_server_the_other_tools_and_only_questions_about_allowed_tools() {
        val choice = GrantChoice.from(offer).withEverything(false)
            .withTool(offer, "github", "merge", ticked = false)
            .withAsking("github", "merge", asks = true)
            .withAsking("github", "list_prs", asks = true)
            .withOther("execute_code", ticked = false)

        val sent = choice.applyTo(base)

        assertThat(sent.allow["github"]).containsExactly("list_prs")
        assertThat(sent.ask).containsExactly("github", listOf("list_prs"))
        assertThat(sent.tools).containsExactly("web_search")
        assertThat(sent.everything).isNull()
    }

    @Test
    fun nothing_ticked_allows_nothing() {
        val none = GrantChoice(
            everything = false,
            allow = mapOf("github" to emptyList()),
            other = emptyList(),
            asking = emptyMap(),
        )

        assertThat(none.allowsSomething).isFalse()
        assertThat(none.withOther("web_search", ticked = true).allowsSomething).isTrue()
    }

    @Test
    fun workspaces_need_code_execution_or_the_whole_agent() {
        val none = GrantChoice.from(offer, startsEmpty = true)
        val view = offer.copy(codeWorkspaces = listOf(CodeWorkspaceSelection("office", "storefront")))

        assertThat(none.lacksCode(offer)).isFalse()
        assertThat(none.withOther("web_search", ticked = true).lacksCode(view)).isTrue()
        assertThat(none.withOther("execute_code", ticked = true).lacksCode(view)).isFalse()
        assertThat(none.withEverything(true).lacksCode(view)).isFalse()
    }
}
