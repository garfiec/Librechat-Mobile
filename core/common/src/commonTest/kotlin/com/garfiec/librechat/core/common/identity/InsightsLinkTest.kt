package com.garfiec.librechat.core.common.identity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class InsightsLinkTest {
    private val server = "https://chat.example.com/librechat/"

    @Test
    fun readsBothAddressesOfThePage() {
        listOf("insights", "workspace/insights", "insights/", "insights?range=7d#top").forEach {
            assertEquals(InsightsLink(), InsightsLink.parse("https://chat.example.com/librechat/$it", server), it)
        }
    }

    @Test
    fun readsTheFiltersAsTheWebDoes() {
        mapOf(
            "scope=all&agentIds=a" to InsightsLink("all"),
            "scope=agents" to InsightsLink("agents"),
            "agentIds=agent_1&agentIds=agent_1" to InsightsLink("agents", "agent_1"),
            "scope=agents&agentIds=a&agentIds=b" to InsightsLink("agents"),
            "scope=mine&agentIds=" to InsightsLink(),
        ).forEach { (query, link) ->
            assertEquals(link, InsightsLink.parse("https://chat.example.com/librechat/workspace/insights?$query", server), query)
        }
    }

    @Test
    fun anotherServerOrPageIsNoInsightsLink() {
        listOf(
            "https://chat.example.com/insights",
            "https://other.example/librechat/insights",
            "https://chat.example.com/librechat/workspace/projects",
            "https://chat.example.com/librechat/c/insights",
        ).forEach { assertNull(InsightsLink.parse(it, server), it) }
    }
}
