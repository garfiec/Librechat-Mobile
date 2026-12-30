package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.integration.BackgroundSignInStart
import com.garfiec.librechat.core.model.integration.BackgroundSignInStatus
import com.garfiec.librechat.core.network.client.CookieHelper
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.path
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The stored sign-in for unattended runs (`/api/background-sign-in`, 0.9.0-rc1). The writes run
 * `requireSameOrigin`, which passes because the app sends no `Origin` or `Sec-Fetch-Site`.
 */
class BackgroundSignInApi(private val client: HttpClient) {
    suspend fun status(): BackgroundSignInStatus = client.get { url { path(ROUTE) } }.body()

    /**
     * The provider page, and the cookie the callback recognises the attempt by, as `Set-Cookie`
     * values. The callback redirects to [returnTo] on the web app. The body is strict, not `arg`-wrapped.
     */
    suspend fun start(returnTo: String): Pair<BackgroundSignInStart, List<String>> {
        val response = client.post {
            url { path(ROUTE) }
            setBody(buildJsonObject { put("returnTo", returnTo) })
        }
        return response.body<BackgroundSignInStart>() to CookieHelper.setCookieValues(response.headers, setOf(FLOW_COOKIE))
    }

    suspend fun remove() {
        client.delete { url { path(ROUTE) } }
    }

    private companion object {
        const val ROUTE = "api/background-sign-in"
        const val FLOW_COOKIE = "background_sign_in"
    }
}
