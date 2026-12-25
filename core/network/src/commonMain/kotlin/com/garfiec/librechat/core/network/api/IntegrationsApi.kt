package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.integration.IntegrationAccount
import com.garfiec.librechat.core.model.integration.IntegrationConnectStart
import com.garfiec.librechat.core.model.integration.IntegrationList
import com.garfiec.librechat.core.network.client.CookieHelper
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.appendPathSegments
import io.ktor.http.path
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The user's provider accounts (`/api/integrations`, 0.8.10-rc1, upstream
 * `packages/api/src/integrations/routes.ts`). None of these bodies are `arg`-wrapped.
 */
class IntegrationsApi(private val client: HttpClient) {
    suspend fun list(): IntegrationList = client.get { url { path("api/integrations") } }.body()

    /**
     * `GET /api/integrations/:provider/connect?features=…[&private=true][&account=id]`: the provider
     * page, and the `oauth_csrf` cookie the same response sets for the callback path, as `Set-Cookie`
     * values. Without that cookie in the browser the callback answers `invalid_state`.
     */
    suspend fun connect(
        provider: String,
        features: List<String>,
        accountId: String? = null,
    ): Pair<IntegrationConnectStart, List<String>> {
        val response = client.get {
            url { appendPathSegments("api", "integrations", provider, "connect") }
            parameter("features", features.joinToString(","))
            if (accountId != null) parameter("account", accountId)
        }
        return response.body<IntegrationConnectStart>() to
            CookieHelper.setCookieValues(response.headers, MCP_OAUTH_BINDING_COOKIES)
    }

    /** `PUT /api/integrations/accounts/:id/default {feature}`: makes the account the default for it. */
    suspend fun setDefault(accountId: String, feature: String): IntegrationAccount =
        client.put {
            url { appendPathSegments("api", "integrations", "accounts", accountId, "default") }
            setBody(buildJsonObject { put("feature", feature) })
        }.body()

    /** `DELETE /api/integrations/accounts/:id` → `{revoked}`. */
    suspend fun disconnect(accountId: String) {
        client.delete { url { appendPathSegments("api", "integrations", "accounts", accountId) } }
    }
}
