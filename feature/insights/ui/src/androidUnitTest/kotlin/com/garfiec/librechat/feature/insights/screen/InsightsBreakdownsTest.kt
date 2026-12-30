package com.garfiec.librechat.feature.insights.screen

import com.garfiec.librechat.core.common.datetime.DateTimeFormatPrefs
import com.garfiec.librechat.core.common.datetime.DateTimePatterns
import com.garfiec.librechat.core.common.datetime.ResolvedDateTimeFormat
import com.garfiec.librechat.core.model.insights.InsightsAgent
import com.garfiec.librechat.core.model.insights.InsightsConversation
import com.garfiec.librechat.core.model.insights.InsightsEndpoint
import com.garfiec.librechat.core.model.insights.InsightsModel
import com.garfiec.librechat.core.model.insights.InsightsOverview
import com.garfiec.librechat.core.model.insights.InsightsQuality
import com.garfiec.librechat.core.model.insights.InsightsSummary
import com.garfiec.librechat.core.model.insights.InsightsTopAgent
import com.garfiec.librechat.core.model.insights.InsightsUser
import com.garfiec.librechat.feature.insights.resources.Res
import com.garfiec.librechat.feature.insights.resources.insights_endpoint_agents
import com.garfiec.librechat.feature.insights.resources.insights_other
import com.garfiec.librechat.feature.insights.resources.insights_responses_by_model
import com.garfiec.librechat.feature.insights.resources.insights_unknown
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class InsightsBreakdownsTest {
    private val format = ResolvedDateTimeFormat(
        prefs = DateTimeFormatPrefs(),
        patterns = DateTimePatterns(
            dateWithYear = "MMM d, y",
            dateNoYear = "MMM d",
            time = "HH:mm",
            weekdayTime = "EEE HH:mm",
            dateTime = "MMM d, y HH:mm",
            monthYear = "MMMM y",
        ),
        localeTag = "en-US",
    )

    @Test
    fun `spend the listed models don't account for is the rest`() {
        val shares = modelShares(
            InsightsOverview(
                summary = InsightsSummary(totalCost = 100.0),
                models = listOf(50.0, 20.0, 10.0, 5.2, 4.0).mapIndexed { i, cost -> InsightsModel("m$i", cost = cost) },
            ),
            "en-US",
        ).rows

        assertThat(shares.map { it.name }).containsExactly("m0", "m1", "m2", "m3", "").inOrder()
        assertThat(shares.map { it.percent }).containsExactly("50%", "20%", "10%", "5.2%", "15%").inOrder()
        assertThat(shares.last().label).isEqualTo(Res.string.insights_other)
        assertThat(shares.last().slot).isNull()
    }

    @Test
    fun `models are ranked by responses where no spend was recorded`() {
        val shares = modelShares(
            InsightsOverview(
                quality = InsightsQuality(responses = 10),
                models = listOf(InsightsModel("a", messages = 8), InsightsModel("", messages = 2)),
            ),
            "en-US",
        )

        assertThat(shares.title).isEqualTo(Res.string.insights_responses_by_model)
        assertThat(shares.rows.map { it.value }).containsExactly("8", "2").inOrder()
        assertThat(shares.rows.last().label).isEqualTo(Res.string.insights_unknown)
        assertThat(modelShares(InsightsOverview(), "en-US").rows).isEmpty()
    }

    @Test
    fun `an endpoint keeps its colour whatever its rank`() {
        val rows = endpointShares(
            InsightsOverview(
                summary = InsightsSummary(totalConversations = 10),
                endpoints = listOf("Mock" to 5L, "openAI" to 3L, "agents" to 2L).map { (name, n) -> InsightsEndpoint(name, n) },
            ),
            "en-US",
        )
            .rows

        assertThat(rows.map { it.slot }).containsExactly(3, 2, 1).inOrder()
        assertThat(rows.map { it.name }.take(2)).containsExactly("Mock", "OpenAI").inOrder()
        assertThat(rows.last().label).isEqualTo(Res.string.insights_endpoint_agents)
    }

    @Test
    fun `agents take their picture from the list of readable ones and are not ranked alone`() {
        val overview = InsightsOverview(
            agents = listOf(InsightsAgent("a", "Researcher", "/images/a.png")),
            topAgents = listOf(InsightsTopAgent("a", "Researcher", conversations = 8, users = 3), InsightsTopAgent("b", "", 2, 1)),
        )
        val rows = insightsFigures(overview, format).agents.orEmpty()

        assertThat(rows.map { it.avatar }).containsExactly("/images/a.png", null).inOrder()
        assertThat(rows.map { it.name }).containsExactly("Researcher", "b").inOrder()
        assertThat(rows.last().share).isEqualTo(0.25f)
        assertThat(insightsFigures(overview, format, oneAgent = true).agents).isNull()
    }

    @Test
    fun `the week starts on Monday though the server's starts on Sunday`() {
        val heatmap = List(7) { day -> List(24) { hour -> if (hour == 14) day.toLong() else 0L } }
        val week = checkNotNull(insightsWeek(heatmap, format))

        assertThat(week.days.map { it.short }).containsExactly("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").inOrder()
        assertThat(week.days.map { it.messages[14] }).containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 0L).inOrder()
        assertThat(week.days.first().name).isEqualTo("Monday")
        assertThat(week.hours[14]).isEqualTo("14:00")
        assertThat(week.hours).hasSize(25)
        assertThat(insightsWeek(List(7) { List(24) { 0L } }, format)).isNull()
    }

    @Test
    fun `people are shares of every message, and the quiet ones have a last day`() {
        val people = insightsPeople(
            InsightsOverview(
                summary = InsightsSummary(totalMessages = 40),
                topUsers = listOf(InsightsUser("a", "Ana", "ana@example.com", 30), InsightsUser("b", " ", "", 2)),
                churnedUsers = listOf(InsightsUser("c", "Ines", messages = 1_096, lastSeen = "2026-11-04T18:00:00.000Z")),
            ),
            format,
        )

        assertThat(people.top.map { it.percent }).containsExactly("75%", "5%").inOrder()
        assertThat(people.top.last().name).isNull()
        assertThat(people.top.last().email).isNull()
        assertThat(people.quiet.single().lastSeen).startsWith("Nov ")
        assertThat(people.quiet.single().messages).isEqualTo("1,096")
        assertThat(people.quiet.single().percent).isNull()
    }

    @Test
    fun `a conversation without a name or text says so in its row, and names what answered`() {
        val blank = insightsConversationRow(InsightsConversation("c", endpoint = "openAI", userId = "u"), format)
        assertThat(listOf(blank.title, blank.firstMessage, blank.person, blank.date)).containsExactly(null, null, null, null)
        assertThat(blank.source).isEqualTo("openAI")

        val agent = InsightsConversation("c", agentName = "Researcher", model = "gpt-4o", endpoint = "agents")
        assertThat(insightsConversationRow(agent, format).source).isEqualTo("Researcher")
    }

    @Test
    fun `a rate of nothing is unknown rather than zero`() {
        val (positive, failed) = qualityFigures(InsightsQuality(responses = 2_190, errors = 31), "en-US")

        assertThat(positive.percent).isNull()
        assertThat(failed.percent).isEqualTo("1.4%")
        assertThat(failed.whole).isEqualTo("2,190")
    }
}
