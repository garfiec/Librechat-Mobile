package com.garfiec.librechat.shared.navigation

import androidx.compose.ui.platform.UriHandler
import com.garfiec.librechat.core.common.identity.ArtifactLink
import com.garfiec.librechat.core.common.identity.InsightsLink
import kotlin.test.Test
import kotlin.test.assertEquals

/** In-app link taps: `/share/` links go to the router, the server's artifacts to the library, its Insights page to Insights, every other URI to the platform unchanged. */
class SharedLinkUriHandlerTest {

    private val toRouter = mutableListOf<String>()
    private val toPlatform = mutableListOf<String>()
    private val toLibrary = mutableListOf<ArtifactLink>()
    private val toInsights = mutableListOf<InsightsLink>()
    private val handler = SharedLinkUriHandler(
        platform = object : UriHandler {
            override fun openUri(uri: String) {
                toPlatform += uri
            }
        },
        artifactLink = { ArtifactLink.parse(it, "https://chat.example.com") },
        onArtifact = { toLibrary += it },
        insightsLink = { InsightsLink.parse(it, "https://chat.example.com") },
        onInsights = { toInsights += it },
        onSharedLink = { toRouter += it },
    )

    @Test
    fun shareLinksGoToTheRouter() {
        val links = listOf(
            "https://chat.example.com/share/abc123",
            "https://home.example/librechat/share/xyz",
            "https://home.example/share/artifact/L1",
        )
        links.forEach(handler::openUri)

        assertEquals(links, toRouter)
        assertEquals(emptyList(), toPlatform)
    }

    @Test
    fun everyOtherUriGoesToThePlatform() {
        val others = listOf(
            "https://chat.example.com/c/abc",
            "https://example.com/shared/abc",
            "https://example.com/a/abc?v=2",
            "mailto:a@b.c",
            "tel:123",
        )
        others.forEach(handler::openUri)

        assertEquals(others, toPlatform)
        assertEquals(emptyList(), toRouter)
    }

    @Test
    fun anArtifactOfTheServerOpensInTheLibraryAtItsVersion() {
        handler.openUri("https://chat.example.com/a/abc?v=2")

        assertEquals(listOf(ArtifactLink("abc", 2)), toLibrary)
        assertEquals(emptyList(), toPlatform + toRouter)
    }

    @Test
    fun theServersInsightsPageOpensWithTheAgentItNames() {
        handler.openUri("https://chat.example.com/workspace/insights?agentIds=agent_1")

        assertEquals(listOf(InsightsLink("agents", "agent_1")), toInsights)
        assertEquals(emptyList(), toPlatform + toRouter)
    }
}
