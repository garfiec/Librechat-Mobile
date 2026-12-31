package com.garfiec.librechat.feature.insights.screen

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.garfiec.librechat.core.model.insights.InsightsAgent
import com.garfiec.librechat.core.model.insights.InsightsConversation
import com.garfiec.librechat.core.model.insights.InsightsEndpoint
import com.garfiec.librechat.core.model.insights.InsightsModel
import com.garfiec.librechat.core.model.insights.InsightsOverview
import com.garfiec.librechat.core.model.insights.InsightsPoint
import com.garfiec.librechat.core.model.insights.InsightsQuality
import com.garfiec.librechat.core.model.insights.InsightsScope
import com.garfiec.librechat.core.model.insights.InsightsSummary
import com.garfiec.librechat.core.model.insights.InsightsTopAgent
import com.garfiec.librechat.core.model.insights.InsightsUser
import com.garfiec.librechat.core.model.insights.UsageKind
import com.garfiec.librechat.core.model.insights.UsagePeriod
import com.garfiec.librechat.core.model.insights.UsageRow
import com.garfiec.librechat.core.model.insights.UsageSection
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.insights.viewmodel.InsightsConversationsUiState
import com.garfiec.librechat.feature.insights.viewmodel.InsightsFilter
import com.garfiec.librechat.feature.insights.viewmodel.InsightsFocus
import com.garfiec.librechat.feature.insights.viewmodel.InsightsPeriod
import com.garfiec.librechat.feature.insights.viewmodel.InsightsUiState
import com.garfiec.librechat.feature.insights.viewmodel.UsageChoice
import com.garfiec.librechat.feature.insights.viewmodel.UsageUiState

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
    topUsers = listOf(
        InsightsUser("a", "Ana Ruiz", "ana@example.com", 612),
        InsightsUser("b", "Benedikta Okafor-Lindqvist", "benedikta.okafor-lindqvist@engineering.example.com", 431),
        InsightsUser("c", "", "", 12),
    ),
    churnedUsers = listOf(InsightsUser("d", "Ines Costa", "ines@example.com", 96, "2026-11-21T10:00:00.000Z")),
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

@Preview(name = "Whole page", widthDp = 360, heightDp = 2_300)
@Preview(name = "Whole page, 840dp", widthDp = 840, heightDp = 1_600)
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

@Composable
private fun PeopleHost(quiet: Boolean, uiState: InsightsUiState = previewState) = LibreChatTheme {
    val format = LocalDateTimeFormat.current
    InsightsPeopleContent(
        uiState = uiState,
        figures = uiState.overview?.let { insightsFigures(it, format) },
        quiet = quiet,
        onQuietChange = {},
        onBack = {},
        onRefresh = {},
        onRetry = {},
    )
}

@PreviewNarrowScreens
@Composable
private fun InsightsPeoplePreview() = PeopleHost(quiet = false)

@PreviewNarrowScreens
@Composable
private fun InsightsGoneQuietPreview() = PeopleHost(quiet = true)

private val previewConversations = InsightsConversationsUiState(
    focus = InsightsFocus(InsightsScope.ALL),
    conversations = listOf(
        InsightsConversation(
            conversationId = "1", title = "Berth prices for June", agentName = "Harbour agent", date = "2026-12-28T15:41:00.000Z",
            name = "Ana Ruiz", firstMessage = "What does a 12 metre berth cost in high season, and is water included?", messages = 14,
        ),
        InsightsConversation(conversationId = "2", endpoint = "openAI", model = "gpt-4o", date = "2026-11-02T08:00:00.000Z"),
    ),
    answered = "",
    isLoading = false,
)

@Composable
private fun ConversationsHost(uiState: InsightsConversationsUiState, style: UiStyle = UiStyle.MATERIAL) =
    LibreChatTheme(uiStyle = style) {
        val format = LocalDateTimeFormat.current
        InsightsConversationsContent(
            uiState = uiState,
            rows = uiState.conversations.map { insightsConversationRow(it, format) },
            actions = InsightsConversationsActions(),
        )
    }

@PreviewNarrowScreens
@Composable
private fun InsightsConversationsPreview() = ConversationsHost(previewConversations)

@Preview(name = "Short search, next page failed", widthDp = 360, heightDp = 640)
@Composable
private fun InsightsConversationsGlassPreview() =
    ConversationsHost(previewConversations.copy(search = "an", loadMoreFailed = true), UiStyle.LIQUID_GLASS)

@Preview(name = "No matches", widthDp = 360, heightDp = 640)
@Composable
private fun InsightsConversationsEmptyPreview() =
    ConversationsHost(previewConversations.copy(search = "zed", answered = "zed", conversations = emptyList()))

private val previewUsage = UsageUiState(
    choice = UsageChoice(kind = UsageKind.SKILL),
    answered = UsageChoice(kind = UsageKind.SKILL),
    period = UsagePeriod.Rolling.WEEK,
    rows = listOf(
        UsageRow("skill", "a", "Release notes", uses = 96, users = 11, lastUsed = "2026-12-28T15:41:00.000Z"),
        UsageRow("skill", "b", "Summarise a long meeting into decisions and owners", uses = 4, users = 2),
    ),
    totals = UsageSection("skill", uses = 100, users = 12),
    isLoading = false,
)

@Composable
private fun UsageHost(uiState: UsageUiState, style: UiStyle = UiStyle.MATERIAL) = LibreChatTheme(uiStyle = style) {
    UsageContent(
        uiState = uiState,
        rows = usageItemRows(uiState.rows, "en"),
        totals = uiState.totals?.let { previewUsageFigures },
        actions = UsageActions(),
    )
}

private val previewUsageFigures = UsageFigures(
    uses = "100",
    people = "12",
    lastUsed = null,
    bars = listOf(12L, 16L, 0L, 2L, 19L, 25L, 26L).mapIndexed { i, uses -> ChartBar("${22 + i}", "Dec ${22 + i}", uses) },
    isEmpty = false,
)

@PreviewNarrowScreens
@Composable
private fun UsagePreview() = UsageHost(previewUsage)

@Preview(name = "Every kind", widthDp = 360, heightDp = 640)
@Composable
private fun UsageGlassPreview() =
    UsageHost(previewUsage.copy(choice = UsageChoice(), answered = UsageChoice(), totals = null), UiStyle.LIQUID_GLASS)

@Preview(name = "Too old", widthDp = 360, heightDp = 640)
@Composable
private fun UsageTooOldPreview() = UsageHost(UsageUiState(isLoading = false, tooOld = true))
