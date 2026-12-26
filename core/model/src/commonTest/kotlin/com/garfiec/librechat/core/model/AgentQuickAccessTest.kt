package com.garfiec.librechat.core.model

import com.garfiec.librechat.core.common.EndpointConstants
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentQuickAccessTest {

    @Test
    fun parseId_roundTripsValidIdsAndRejectsInvalidOnes() {
        val id = AgentShortcutRecord.idFor("srv:alice", "agent_code-1")
        assertEquals("srv:alice" to "agent_code-1", AgentShortcutRecord.parseId(id))

        assertNull(AgentShortcutRecord.parseId("model:openAI:gpt-4o"))
        assertNull(AgentShortcutRecord.parseId("agent::agent_1"))
        assertNull(AgentShortcutRecord.parseId("agent:srv:alice:bad id with spaces"))
        assertNull(AgentShortcutRecord.parseId("agent:srv:alice:../escape"))
    }

    @Test
    fun resolveStarredAgents_mergesLiveOverCacheAndOrdersMruFirst() {
        val favorites = listOf(
            UserFavorite(agentId = "a1"),
            UserFavorite(agentId = "a2"),
            UserFavorite(agentId = "a3"),
            UserFavorite(agentId = "a_unknown"),
        )
        val cached = listOf(
            CachedAgentSummary(id = "a1", name = "Old Alpha", avatarUrl = "/old.png"),
            CachedAgentSummary(id = "a2", name = "Beta"),
            CachedAgentSummary(id = "a3", name = "Gamma"),
        )
        val live = listOf(
            Agent(id = "a1", name = "Fresh Alpha", model = "gpt-5"),
        )

        val resolved = AgentQuickAccess.resolveStarredAgents(
            favorites = favorites,
            liveAgents = live,
            cachedAgents = cached,
            recentAgentIds = listOf("a3", "a1"),
        )

        assertEquals(listOf("a3", "a1", "a2"), resolved.map { it.id })
        assertEquals("Fresh Alpha", resolved[1].name)
        assertEquals("/old.png", resolved[1].avatarUrl)
        assertEquals("gpt-5", resolved[1].model)
    }

    @Test
    fun rankShortcutsWithFavorites_boostsStarredBackfillsColdStartAndDropsUnnamedBareAgents() {
        val topUsed = listOf(
            ModelRef(endpoint = "openAI", model = "gpt-4o"),
            ModelRef(endpoint = "anthropic", model = "claude-sonnet"),
            // Bare agent with no human-readable label and not in knownAgents must never leak raw ID.
            ModelRef(endpoint = EndpointConstants.AGENTS, model = "agent_opaque_id", label = null),
            ModelRef(endpoint = EndpointConstants.AGENTS, model = "agent_writer", label = "Writer"),
        )
        val favorites = listOf(
            UserFavorite(agentId = "agent_writer"),
            UserFavorite(agentId = "agent_researcher"),
        )
        val knownAgents = listOf(
            CachedAgentSummary(id = "agent_writer", name = "Writer Pro", avatarUrl = "/writer.png"),
            CachedAgentSummary(id = "agent_researcher", name = "Researcher", avatarUrl = "/res.png"),
        )

        val ranked = AgentQuickAccess.rankShortcutsWithFavorites(
            topUsed = topUsed,
            favorites = favorites,
            knownAgents = knownAgents,
            limit = 4,
        )

        // Writer got favorite boost -> 1st; gpt-4o & claude-sonnet follow; Researcher backfills 4th slot;
        // agent_opaque_id is dropped.
        assertEquals(
            listOf("agent_writer", "gpt-4o", "claude-sonnet", "agent_researcher"),
            ranked.map { it.model },
        )
        assertEquals("Writer Pro", ranked[0].label)
        assertEquals("/writer.png", ranked[0].avatarUrl)
        assertEquals("Researcher", ranked[3].label)
    }

    @Test
    fun modelRefReconciledWith_updatesBareAgentLabelsAndDropsUnlabeledAgents() {
        val refs = listOf(
            ModelRef(endpoint = EndpointConstants.AGENTS, model = "agent_1", label = "Old Name"),
            ModelRef(endpoint = EndpointConstants.AGENTS, model = "agent_evicted", label = "Still Valid"),
            ModelRef(endpoint = EndpointConstants.AGENTS, model = "agent_unlabeled", label = null),
            ModelRef(endpoint = "openAI", model = "gpt-4o"),
        )
        val known = listOf(
            CachedAgentSummary(id = "agent_1", name = "New Name", avatarUrl = "/a1.png"),
        )

        val reconciled = refs.reconciledWith(specs = null, agents = known)

        assertEquals(3, reconciled.size)
        assertEquals("New Name", reconciled[0].label)
        assertEquals("/a1.png", reconciled[0].avatarUrl)
        assertEquals("Still Valid", reconciled[1].label)
        assertEquals("gpt-4o", reconciled[2].model)
    }

    @Test
    fun pinnedShortcutIdDoesNotCollideWithDynamicAgentShortcutId() {
        val dynamicId = AgentShortcutRecord.idFor("acct-1", "agent_abc")
        val pinnedId = AgentShortcutRecord.pinnedIdFor("acct-1", "agent_abc", "uuid-123")
        assertEquals("acct-1" to "agent_abc", AgentShortcutRecord.parseId(dynamicId))
        assertNull(AgentShortcutRecord.parseId(pinnedId))
        assertTrue(pinnedId.startsWith(AgentShortcutRecord.PIN_PREFIX))
        assertTrue(dynamicId != pinnedId)
    }
}
