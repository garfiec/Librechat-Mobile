package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.insights.InsightsAccess
import com.garfiec.librechat.core.model.insights.InsightsOverview
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.http.appendPathSegments

/**
 * The usage dashboard (upstream `packages/api/src/insights/handlers.ts`). Every route answers 404
 * while Insights is off for this account and 403 for a scope or agent it may not read.
 */
class InsightsApi(private val client: HttpClient) {
    suspend fun access(): InsightsAccess =
        client.get { url { appendPathSegments("api", "insights", "access") } }.body()

    /** The server ignores a [range] or [timeZone] it doesn't know and answers for its defaults. */
    suspend fun overview(range: String, scope: String, agentId: String?, timeZone: String): InsightsOverview =
        client.get {
            url { appendPathSegments("api", "insights") }
            parameter("range", range)
            parameter("scope", scope)
            agentId?.let { parameter("agentIds", it) }
            parameter("timeZone", timeZone)
        }.body()
}
