package com.garfiec.librechat.feature.insights.viewmodel

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.InsightsRepository
import com.garfiec.librechat.core.model.insights.InsightsAgent
import com.garfiec.librechat.core.model.insights.InsightsConversation
import com.garfiec.librechat.core.model.insights.InsightsConversations
import com.garfiec.librechat.core.model.insights.InsightsOverview
import com.garfiec.librechat.core.model.insights.InsightsQuery
import com.garfiec.librechat.core.model.insights.InsightsScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

internal class FakeInsightsRepository : InsightsRepository {
    var held = listOf(InsightsScope.ALL, InsightsScope.AGENTS)
    var answer: (agentId: String?) -> Result<InsightsOverview> = { Result.Success(InsightsOverview(agents = listOf(AGENT))) }
    var pages: (search: String?, page: Int) -> Result<InsightsConversations> = { search, page ->
        Result.Success(InsightsConversations(listOf(InsightsConversation("${search.orEmpty()}$page")), pages = 3))
    }
    val requests = mutableListOf<String>()

    override val scopes: Flow<List<String>> get() = flowOf(held)
    override fun offered(isAdmin: Boolean): Flow<Boolean> = flowOf(true)
    override suspend fun loadScopes(): Result<List<String>> = Result.Success(held)

    override suspend fun overview(query: InsightsQuery): Result<InsightsOverview> {
        requests += query.text()
        delay(1)
        return answer(query.agentId)
    }

    override suspend fun conversations(query: InsightsQuery, search: String?, page: Int): Result<InsightsConversations> {
        requests += "${query.text()} $search $page"
        delay(1)
        return pages(search, page)
    }

    private fun InsightsQuery.text() = "${dates?.let { "${it.start}/${it.end}" } ?: range} $scope $agentId"
}

internal val AGENT = InsightsAgent("agent_1", "Researcher")
internal val REFUSED = Result.Error(ApiException(403, "Forbidden"))
