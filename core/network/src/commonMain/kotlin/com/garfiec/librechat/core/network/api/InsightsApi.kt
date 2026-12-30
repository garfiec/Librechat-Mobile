package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.insights.InsightsAccess
import com.garfiec.librechat.core.model.insights.InsightsConversations
import com.garfiec.librechat.core.model.insights.InsightsOverview
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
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

    suspend fun overview(request: InsightsRequest): InsightsOverview =
        client.get {
            url { appendPathSegments("api", "insights") }
            filters(request)
        }.body()

    /** [page] counts from 1. */
    suspend fun conversations(request: InsightsRequest, search: String?, page: Int, pageSize: Int): InsightsConversations =
        client.get {
            url { appendPathSegments("api", "insights", "conversations") }
            filters(request)
            parameter("search", search)
            parameter("page", page)
            parameter("pageSize", pageSize)
        }.body()

    private fun HttpRequestBuilder.filters(request: InsightsRequest) {
        parameter("range", request.range)
        parameter("fromTimestamp", request.from)
        parameter("toTimestamp", request.to)
        parameter("scope", request.scope)
        parameter("agentIds", request.agentId)
        parameter("timeZone", request.timeZone)
    }
}

/**
 * The server ignores a [range] or [timeZone] it doesn't know and answers for its defaults.
 * [from] and [to] are ISO instants, read only for the `custom` range.
 */
data class InsightsRequest(
    val range: String,
    val scope: String,
    val agentId: String?,
    val timeZone: String,
    val from: String? = null,
    val to: String? = null,
)
