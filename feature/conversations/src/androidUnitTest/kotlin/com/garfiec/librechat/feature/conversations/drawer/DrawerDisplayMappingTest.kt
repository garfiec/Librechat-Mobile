package com.garfiec.librechat.feature.conversations.drawer

import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.core.model.config.ModelSpec
import com.garfiec.librechat.core.model.config.ModelSpecs
import com.garfiec.librechat.core.model.media.ProviderId
import com.garfiec.librechat.feature.conversations.components.ReadStateAction
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.time.Instant

class DrawerDisplayMappingTest {

    @Test
    fun aRowIsMarkedWatchingOnlyWhenItsChatIsKnownToFollowAPullRequest() {
        val convo = Conversation(conversationId = "c1")
        assertThat(convo.toDrawerDisplayData(null, emptyMap(), "", watchingIds = setOf("c1")).isWatching).isTrue()
        assertThat(convo.toDrawerDisplayData(null, emptyMap(), "", watchingIds = setOf("c2")).isWatching).isFalse()
    }

    @Test
    fun specLabelIsDisplayedWithoutChangingTheRawModel() {
        val convo = Conversation(conversationId = "c1", model = "internal-model", spec = "second")
        val specs = ModelSpecs(list = listOf(
            ModelSpec(name = "first", label = "First Assistant"),
            ModelSpec(name = "second", label = "Second Assistant"),
        ))

        val data = convo.toDrawerDisplayData(null, emptyMap(), "", specs)

        assertThat(data.modelLabel).isEqualTo("Second Assistant")
        assertThat(data.model).isEqualTo("internal-model")
    }

    @Test
    fun blankSpecLabelFallsBackToSpecName() {
        val convo = Conversation(conversationId = "c1", model = "internal-model", spec = "curated-spec")
        val specs = ModelSpecs(list = listOf(ModelSpec(name = "curated-spec", label = "   ")))

        assertThat(convo.toDrawerDisplayData(null, emptyMap(), "", specs).modelLabel).isEqualTo("curated-spec")
    }

    @Test
    fun missingOrUnknownSpecPreservesTheRawModelLabel() {
        val specs = ModelSpecs(list = listOf(ModelSpec(name = "other", label = "Other Assistant")))
        for (spec in listOf(null, "unknown")) {
            val convo = Conversation(conversationId = "c1", model = "raw-model", spec = spec)
            assertThat(convo.toDrawerDisplayData(null, emptyMap(), "", specs).modelLabel).isEqualTo("raw-model")
        }
    }

    @Test
    fun agentChatShowsNeitherItsIdNorAStrayModelUntilItsNameIsKnown() {
        for (model in listOf("agent_x", "gpt-4o-mini")) {
            val convo = Conversation(conversationId = "c1", endpoint = "agents", agentId = "agent_x", model = model)
            assertThat(convo.toDrawerDisplayData(null, emptyMap(), "").modelLabel).isNull()
        }
    }

    @Test
    fun agentChatShowsItsAgentsName() {
        val names = mapOf("agent_x" to "Pelican Pal")
        for (model in listOf(null, "agent_x", "gpt-4o-mini")) {
            val convo = Conversation(conversationId = "c1", endpoint = "agents", agentId = "agent_x", model = model)
            assertThat(convo.toDrawerDisplayData(null, emptyMap(), "", agentNames = names).modelLabel).isEqualTo("Pelican Pal")
        }
        val specs = ModelSpecs(list = listOf(ModelSpec(name = "pal", label = "Pal Spec")))
        val specChat = Conversation(conversationId = "c1", endpoint = "agents", agentId = "agent_x", spec = "pal")
        assertThat(specChat.toDrawerDisplayData(null, emptyMap(), "", specs, agentNames = names).modelLabel).isEqualTo("Pal Spec")
        val ephemeral = Conversation(conversationId = "c1", agentId = "ephemeral", model = "gpt-4o")
        assertThat(ephemeral.toDrawerDisplayData(null, emptyMap(), "", agentNames = names).modelLabel).isEqualTo("gpt-4o")
    }

    @Test
    fun iconURLPrefersConversationOverEndpointConfig() {
        val convo = Conversation(
            conversationId = "c1",
            endpoint = "OpenRouter",
            iconURL = "https://convo-icon.example.com/icon.png",
        )
        val configs = mapOf(
            "OpenRouter" to EndpointConfig(iconURL = "https://config-icon.example.com/icon.png"),
        )

        val data = convo.toDrawerDisplayData(activeConversationId = null, endpointConfigs = configs, serverUrl = "")

        assertThat(data.endpointIconUrl).isEqualTo("https://convo-icon.example.com/icon.png")
    }

    @Test
    fun iconURLFallsBackToEndpointConfig() {
        val convo = Conversation(
            conversationId = "c1",
            endpoint = "OpenRouter",
            iconURL = null,
        )
        val configs = mapOf(
            "OpenRouter" to EndpointConfig(iconURL = "https://config-icon.example.com/icon.png"),
        )

        val data = convo.toDrawerDisplayData(activeConversationId = null, endpointConfigs = configs, serverUrl = "")

        assertThat(data.endpointIconUrl).isEqualTo("https://config-icon.example.com/icon.png")
    }

    @Test
    fun iconURLNullWhenNeitherSet() {
        val convo = Conversation(
            conversationId = "c1",
            endpoint = "OpenRouter",
            iconURL = null,
        )
        val configs = mapOf(
            "OpenRouter" to EndpointConfig(iconURL = null),
        )

        val data = convo.toDrawerDisplayData(activeConversationId = null, endpointConfigs = configs, serverUrl = "")

        assertThat(data.endpointIconUrl).isNull()
    }

    @Test
    fun iconURLNullWhenEndpointMissingFromConfig() {
        val convo = Conversation(
            conversationId = "c1",
            endpoint = "OpenRouter",
            iconURL = null,
        )

        val data = convo.toDrawerDisplayData(
            activeConversationId = null,
            endpointConfigs = emptyMap(),
            serverUrl = "",
        )

        assertThat(data.endpointIconUrl).isNull()
    }

    /**
     * The mapping carries the timestamp through untouched — it must NOT format it. Formatting is
     * clock-dependent, so doing it here would freeze the label at whenever the mapping last ran —
     * the stale-"Just now" bug. (Malformed wire timestamps are handled upstream, at
     * deserialization: see LenientInstantSerializerTest.)
     */
    @Test
    fun updatedAtIsCopiedNotFormatted() {
        val convo = Conversation(
            conversationId = "c1",
            updatedAt = Instant.parse("2026-07-19T12:00:00Z"),
        )

        val data = convo.toDrawerDisplayData(activeConversationId = null, endpointConfigs = emptyMap(), serverUrl = "")

        assertThat(data.updatedAt).isEqualTo(Instant.parse("2026-07-19T12:00:00Z"))
    }

    @Test
    fun updatedAtNullSurvivesMapping() {
        val convo = Conversation(conversationId = "c1", updatedAt = null)

        val data = convo.toDrawerDisplayData(activeConversationId = null, endpointConfigs = emptyMap(), serverUrl = "")

        assertThat(data.updatedAt).isNull()
    }

    @Test
    fun aRelativeIconJoinsTheServer() {
        val convo = Conversation(conversationId = "c1", endpoint = "openAI", iconURL = "/images/spec.png")

        val data = convo.toDrawerDisplayData(activeConversationId = null, endpointConfigs = emptyMap(), serverUrl = "https://srv")

        assertThat(data.endpointIconUrl).isEqualTo("https://srv/images/spec.png")
        assertThat(data.iconEndpoint).isEqualTo("openAI")
    }

    @Test
    fun aCustomEndpointDrawsTheProviderTheServerResolved() {
        val configs = mapOf("My Router" to EndpointConfig(type = "custom", providerId = "openrouter"))
        val convo = Conversation(conversationId = "c1", endpoint = "My Router")

        val data = convo.toDrawerDisplayData(activeConversationId = null, endpointConfigs = configs, serverUrl = "")

        assertThat(data.iconProvider).isEqualTo(ProviderId.OPENROUTER)
        assertThat(data.endpointIconUrl).isNull()
    }

    @Test
    fun aProviderNameTheConfigDoesNotListLeavesTheEndpoint() {
        val convo = Conversation(conversationId = "c1", endpoint = "anthropic", iconURL = "groq")

        val data = convo.toDrawerDisplayData(activeConversationId = null, endpointConfigs = emptyMap(), serverUrl = "")

        assertThat(data.iconEndpoint).isEqualTo("anthropic")
        assertThat(data.iconProvider).isEqualTo(ProviderId.ANTHROPIC)
    }

    @Test
    fun aRunningRowIsMarkedRunningAndShowsNoUnreadDot() {
        val unseen = Conversation(
            conversationId = "c1",
            lastResponseAt = Instant.fromEpochMilliseconds(2_000),
            lastSeenAt = Instant.fromEpochMilliseconds(1_000),
        )

        val running = unseen.toDrawerDisplayData(null, emptyMap(), "", runningIds = setOf("c1"))
        val idle = unseen.toDrawerDisplayData(null, emptyMap(), "")

        assertThat(running.isRunning).isTrue()
        assertThat(running.isUnread).isFalse()
        assertThat(idle.isRunning).isFalse()
        assertThat(idle.isUnread).isTrue()
    }

    @Test
    fun aRunningRowOffersNoReadStateAction() {
        val running = row(isRunning = true)
        assertThat(running.readStateAction(readStateEnabled = true)).isNull()
        assertThat(running.copy(isActive = true).readStateAction(readStateEnabled = true)).isNull()
    }

    @Test
    fun readStateActionFollowsTheRowsState() {
        assertThat(row(isUnread = true).readStateAction(readStateEnabled = true)).isEqualTo(ReadStateAction.MarkRead)
        assertThat(row(isUnread = true, isActive = true).readStateAction(readStateEnabled = true))
            .isEqualTo(ReadStateAction.MarkRead)
        assertThat(row().readStateAction(readStateEnabled = true)).isEqualTo(ReadStateAction.MarkUnread)
        assertThat(row(isActive = true).readStateAction(readStateEnabled = true)).isNull()
        assertThat(row(isUnread = true).readStateAction(readStateEnabled = false)).isNull()
    }

    private fun row(isUnread: Boolean = false, isActive: Boolean = false, isRunning: Boolean = false) =
        DrawerConversationDisplayData(
            conversationId = "c1",
            title = "Chat",
            model = null,
            endpoint = null,
            updatedAt = null,
            isActive = isActive,
            isFavorite = false,
            isPinned = false,
            tags = emptyList(),
            isUnread = isUnread,
            isRunning = isRunning,
        )
}
