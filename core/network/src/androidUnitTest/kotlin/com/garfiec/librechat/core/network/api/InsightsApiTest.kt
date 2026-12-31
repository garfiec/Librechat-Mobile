package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.insights.UsageDetail
import com.garfiec.librechat.core.model.insights.UsageItem
import com.garfiec.librechat.core.model.insights.UsageKind
import com.garfiec.librechat.core.model.insights.UsagePeriod
import com.garfiec.librechat.core.network.di.librechatJson
import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Instant

class InsightsApiTest {
    private val urls = mutableListOf<Url>()

    private fun api(response: String) = InsightsApi(
        HttpClient(
            MockEngine { request ->
                urls += request.url
                respond(response, headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
            },
        ) { install(ContentNegotiation) { json(librechatJson) } },
    )

    @Test
    fun `one agent is asked for by id under the agents scope`() = runTest {
        api("{}").overview(InsightsRequest("7d", "agents", "agent_1", "America/Chicago"))

        val url = urls.single()
        assertThat(url.encodedPath).isEqualTo("/api/insights")
        assertThat(url.parameters["range"]).isEqualTo("7d")
        assertThat(url.parameters["scope"]).isEqualTo("agents")
        assertThat(url.parameters.getAll("agentIds")).containsExactly("agent_1")
        assertThat(url.parameters["timeZone"]).isEqualTo("America/Chicago")
    }

    @Test
    fun `a whole scope names no agent, and unrecorded spend stays unknown`() = runTest {
        val overview = api(
            """{"scope":"all","agents":[{"id":"a","name":"A","avatar":"/images/a.png"}],
               "range":{"from":"x","to":"y","bucket":"hour"},
               "summary":{"totalUsers":2,"totalMessages":9,"totalTokens":5000000000,"totalCost":null,"newUsers":1},
               "previous":{"totalCost":1.5,"newUsers":null},
               "timeline":[{"date":"2026-12-08T14","conversations":1,"users":1,"messages":9,"totalTokens":5}],
               "previousTimeline":[],"models":[{"model":"m","messages":4,"cost":0.5},{"model":"n","cost":null}],
               "endpoints":[{"endpoint":"agents","conversations":3}],
               "topAgents":[{"id":"a","name":"A","conversations":2,"users":1}],
               "heatmap":[[0,2],[1,0]],"quality":{"responses":4,"errors":1,"positive":1,"negative":0},"topUsers":[{"userId":"u1","name":"Ana","email":"ana@example.com","conversations":2,"messages":9}],
               "churnedUsers":[{"userId":"u2","name":"","email":"","messages":3,
               "lastSeen":"2026-11-04T10:00:00.000Z"}]}""",
        ).overview(InsightsRequest("24h", "all", null, "UTC"))

        assertThat(urls.single().parameters.contains("agentIds")).isFalse()
        assertThat(overview.range.bucket).isEqualTo("hour")
        assertThat(overview.summary.totalCost).isNull()
        assertThat(overview.summary.totalTokens).isEqualTo(5_000_000_000)
        assertThat(overview.previous.totalCost).isEqualTo(1.5)
        assertThat(overview.timeline.single().messages).isEqualTo(9)
        assertThat(overview.models.map { it.cost }).containsExactly(0.5, null).inOrder()
        assertThat(overview.heatmap).containsExactly(listOf(0L, 2L), listOf(1L, 0L)).inOrder()
        assertThat(overview.quality.errors).isEqualTo(1)
        assertThat(overview.topUsers.single().messages).isEqualTo(9)
        assertThat(overview.churnedUsers.single().lastSeen).isEqualTo("2026-11-04T10:00:00.000Z")
    }

    @Test
    fun `conversations take the same filters, a page and a search`() = runTest {
        val answer = api(
            """{"conversations":[{"conversationId":"c1","title":"Porto","agentId":"","agentName":"","endpoint":"openAI",
               "model":"gpt-4o","date":"2026-12-08T14:00:00.000Z","userId":"u1","name":"Ana","email":"ana@example.com",
               "firstMessage":"Two adults","messages":4,"totalTokens":90}],"page":2,"pageSize":25,"pages":3,"total":60}""",
        ).conversations(InsightsRequest("7d", "all", null, "UTC"), search = "ana", page = 2, pageSize = 25)

        val url = urls.single()
        assertThat(url.encodedPath).isEqualTo("/api/insights/conversations")
        assertThat(listOf("scope", "search", "page", "pageSize").map { url.parameters[it] })
            .containsExactly("all", "ana", "2", "25").inOrder()
        assertThat(answer.pages).isEqualTo(3)
        assertThat(answer.conversations.single().firstMessage).isEqualTo("Two adults")
    }

    @Test
    fun `usage is asked for by days or by dates, never both, and a limited report has only totals`() = runTest {
        val item = UsageItem(UsageKind.MCP, "config:web search")
        val limited = api("""{"kind":"mcp","itemId":"config:web search","name":"web search","uses":3,"users":2,"limited":true}""")
            .itemUsage(item, UsagePeriod.Rolling.MONTH)
        assertThat(limited).isEqualTo(UsageDetail(name = "web search", uses = 3, users = 2, limited = true))
        with(urls.last()) {
            assertThat(encodedPath).isEqualTo("/api/insights/usage/item")
            assertThat(parameters.names()).containsExactly("days", "kind", "itemId")
            assertThat(parameters["itemId"]).isEqualTo("config:web search")
        }

        val between = UsagePeriod.Between(Instant.parse("2026-12-29T06:00:00Z"), Instant.parse("2026-12-30T15:00:00Z"))
        api("""{"items":[],"page":2,"hasMore":true}""").compareUsage(between, kind = null, leastFirst = true, page = 2)
        with(urls.last()) {
            assertThat(encodedPath).isEqualTo("/api/insights/usage/comparison")
            assertThat(parameters.names()).containsExactly("fromTimestamp", "toTimestamp", "order", "page")
            assertThat(parameters["fromTimestamp"]).isEqualTo("2026-12-29T06:00:00Z")
        }
    }
}
