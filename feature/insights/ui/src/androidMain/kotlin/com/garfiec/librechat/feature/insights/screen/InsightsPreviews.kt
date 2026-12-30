package com.garfiec.librechat.feature.insights.screen

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.garfiec.librechat.core.model.insights.InsightsAgent
import com.garfiec.librechat.core.model.insights.InsightsEndpoint
import com.garfiec.librechat.core.model.insights.InsightsModel
import com.garfiec.librechat.core.model.insights.InsightsOverview
import com.garfiec.librechat.core.model.insights.InsightsPoint
import com.garfiec.librechat.core.model.insights.InsightsQuality
import com.garfiec.librechat.core.model.insights.InsightsScope
import com.garfiec.librechat.core.model.insights.InsightsSummary
import com.garfiec.librechat.core.model.insights.InsightsTopAgent
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.insights.viewmodel.InsightsFilter
import com.garfiec.librechat.feature.insights.viewmodel.InsightsPeriod
import com.garfiec.librechat.feature.insights.viewmodel.InsightsUiState

private val messages = listOf(812L, 940L, 1_004L, 655L, 301L, 288L, 1_130L)

private val previewOverview = InsightsOverview(
    scope = InsightsScope.ALL,
    agents = listOf(InsightsAgent("agent_a", "Researcher"), InsightsAgent("agent_b", "Contract reviewer")),
    summary = InsightsSummary(
        totalUsers = 48, totalConversations = 1_204, totalMessages = 5_130, totalTokens = 18_400_000,
        totalCost = 1_212.4, newUsers = 3,
    ),
    previous = InsightsSummary(
        totalUsers = 41, totalConversations = 1_310, totalMessages = 5_130, totalTokens = 16_000_000, totalCost = 980.0,
    ),
    timeline = messages.mapIndexed { i, n -> InsightsPoint("2026-12-${22 + i}", conversations = n / 4, users = 20, messages = n) },
    previousTimeline = messages.mapIndexed { i, n ->
        InsightsPoint("2026-12-${15 + i}", conversations = n / 5, users = 18, messages = n * 3 / 4)
    },
    models = listOf(
        InsightsModel("claude-sonnet-5-5", cost = 610.0),
        InsightsModel("gpt-4o", cost = 320.4),
        InsightsModel("mistral-large-with-a-long-name-2412", cost = 180.0),
    ),
    topAgents = listOf(InsightsTopAgent("agent_a", "Researcher", 184, 31), InsightsTopAgent("agent_b", "Contract reviewer", 57, 8)),
    heatmap = List(7) { day -> List(24) { hour -> if (hour in 8..19) (hour * 7L + day * 13) % 40 else 0L } },
    quality = InsightsQuality(responses = 2_190, errors = 31, positive = 64, negative = 9),
    endpoints = listOf(InsightsEndpoint("agents", 980), InsightsEndpoint("anthropic", 160), InsightsEndpoint("Mock", 64)),
)

private val monthOverview = previewOverview.copy(
    timeline = List(30) { InsightsPoint("2026-11-${(it + 1).toString().padStart(2, '0')}", messages = messages[it % 7]) },
    previousTimeline = List(30) { InsightsPoint("2026-10-${(it + 1).toString().padStart(2, '0')}", messages = messages[(it + 2) % 7]) },
)

private val previewState = InsightsUiState(
    scopes = listOf(InsightsScope.ALL, InsightsScope.AGENTS),
    agents = previewOverview.agents,
    overview = previewOverview,
    answered = InsightsFilter(),
    isLoading = false,
)

@Composable
private fun Host(uiState: InsightsUiState, style: UiStyle = UiStyle.MATERIAL, dark: Boolean = false) =
    LibreChatTheme(darkTheme = dark, uiStyle = style) {
        val format = LocalDateTimeFormat.current
        InsightsScreenContent(
            uiState = uiState,
            figures = uiState.overview?.let { insightsFigures(it, format) },
            actions = InsightsActions(),
        )
    }

@PreviewNarrowScreens
@Composable
private fun InsightsMaterialPreview() = Host(previewState)

@PreviewNarrowScreens
@Composable
private fun InsightsGlassPreview() = Host(previewState, UiStyle.LIQUID_GLASS, dark = true)

@Preview(name = "840dp", widthDp = 840, heightDp = 720)
@PreviewNarrowScreens
@Composable
private fun InsightsMonthPreview() {
    val month = InsightsFilter(InsightsPeriod.MONTH)
    Host(previewState.copy(filter = month, answered = month, overview = monthOverview), dark = true)
}

@Preview(name = "Whole page", widthDp = 360, heightDp = 1_900)
@Preview(name = "Whole page, 840dp", widthDp = 840, heightDp = 1_300)
@Composable
private fun InsightsWholePagePreview() = Host(previewState)

@Preview(name = "Loading", widthDp = 360, heightDp = 640)
@Composable
private fun InsightsLoadingPreview() = Host(InsightsUiState())

@Preview(name = "Failed", widthDp = 360, heightDp = 640)
@Composable
private fun InsightsFailedPreview() = Host(previewState.copy(overview = null, loadFailed = true))

@Preview(name = "Out of date", widthDp = 360, heightDp = 640)
@Composable
private fun InsightsStalePreview() = Host(previewState.copy(loadFailed = true))

@Preview(name = "No access", widthDp = 360, heightDp = 640)
@Composable
private fun InsightsNoAccessPreview() = Host(InsightsUiState(isLoading = false, noAccess = true))
