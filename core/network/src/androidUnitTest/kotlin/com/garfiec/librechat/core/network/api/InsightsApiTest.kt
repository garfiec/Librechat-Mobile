package com.garfiec.librechat.core.network.api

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
        api("{}").overview("7d", "agents", "agent_1", "America/Chicago")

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
            """{"scope":"all","agents":[{"id":"a","name":"A","avatar":{"filepath":"/x"}}],
               "range":{"from":"x","to":"y","bucket":"hour"},
               "summary":{"totalUsers":2,"totalMessages":9,"totalTokens":5000000000,"totalCost":null,"newUsers":1},
               "previous":{"totalCost":1.5,"newUsers":null},
               "timeline":[{"date":"2026-12-08T14","conversations":1,"users":1,"messages":9,"totalTokens":5}],
               "previousTimeline":[],"models":[{"model":"m"}],"heatmap":[]}""",
        ).overview("24h", "all", null, "UTC")

        assertThat(urls.single().parameters.contains("agentIds")).isFalse()
        assertThat(overview.range.bucket).isEqualTo("hour")
        assertThat(overview.summary.totalCost).isNull()
        assertThat(overview.summary.totalTokens).isEqualTo(5_000_000_000)
        assertThat(overview.previous.totalCost).isEqualTo(1.5)
        assertThat(overview.timeline.single().messages).isEqualTo(9)
    }
}
