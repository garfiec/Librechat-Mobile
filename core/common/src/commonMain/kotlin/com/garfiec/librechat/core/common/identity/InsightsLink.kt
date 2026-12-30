package com.garfiec.librechat.core.common.identity

/** The web client's Insights page: the [scope] it asks for, or one [agentId] within it; both null when it names neither. */
data class InsightsLink(val scope: String? = null, val agentId: String? = null) {
    companion object {
        private const val PAGE = "insights"
        private const val WORKSPACE = "/workspace"

        /**
         * [url] as `<serverUrl>/insights` or `<serverUrl>/workspace/insights`, or null when it isn't one on
         * [serverUrl]'s deployment. The filters are read as web's `useApplyInsightsLink` reads them: several
         * agents are all of them, since one is picked at a time.
         */
        fun parse(url: String, serverUrl: String): InsightsLink? {
            val link = parseWebIdLink(url, "/")?.takeIf { it.id == PAGE } ?: return null
            val server = normalizedOrNull(cleanServerUrl(serverUrl)) ?: return null
            if (server != normalizedOrNull(link.serverUrl) && server != normalizedOrNull(link.serverUrl.removeSuffix(WORKSPACE))) {
                return null
            }
            val filters = link.query.split('&').map { it.substringBefore('=') to it.substringAfter('=', "") }
            val scope = filters.firstOrNull { it.first == "scope" }?.second
            val agentIds = filters.filter { it.first == "agentIds" && it.second.isNotEmpty() }.map { it.second }.distinct()
            return when {
                scope == "all" -> InsightsLink("all")
                agentIds.isNotEmpty() -> InsightsLink("agents", agentIds.singleOrNull())
                scope == "agents" -> InsightsLink("agents")
                else -> InsightsLink()
            }
        }
    }
}
