package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.model.events.EventActivityPage
import com.garfiec.librechat.core.model.events.EventConnection
import com.garfiec.librechat.core.model.events.EventRun
import com.garfiec.librechat.core.model.events.EventSubscription
import com.garfiec.librechat.core.model.events.EventSubscriptionsResponse
import com.garfiec.librechat.core.model.events.SetEventEnabledRequest
import com.garfiec.librechat.core.model.schedule.RevokeScheduleMcpConsentRequest
import com.garfiec.librechat.core.model.schedule.ScheduleAuthorization
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import com.garfiec.librechat.core.model.schedule.confirmRunGrantBody
import com.garfiec.librechat.core.network.api.AgentEventsApi

/**
 * The user's event automations (0.9.0-rc1). Network-direct, never cached: events, the web and the
 * server's own pauses all change them.
 */
class EventAutomationRepository(private val api: AgentEventsApi) {
    suspend fun list(): Result<EventSubscriptionsResponse> = safeApiCall { api.subscriptions() }

    suspend fun connections(): Result<List<EventConnection>> = safeApiCall { api.connections().connections }

    /** Tool access state by automation id. */
    suspend fun grantStates(): Result<Map<String, String>> = safeApiCall { api.grantStates().states }

    suspend fun setEnabled(automation: EventSubscription, enabled: Boolean): Result<EventSubscription> =
        safeApiCall { api.setEnabled(automation.id, SetEventEnabledRequest(enabled, automation.revision)) }

    suspend fun delete(id: String): Result<Unit> = safeApiCall { api.deleteSubscription(id) }

    suspend fun runs(id: String): Result<List<EventRun>> = safeApiCall { api.runs(id).runs }

    /** Of every automation when [id] is null. */
    suspend fun activity(id: String?, before: String? = null): Result<EventActivityPage> =
        safeApiCall { api.activity(id, before) }

    suspend fun grant(id: String): Result<ScheduleMcpConsentView> = safeApiCall { api.grant(id) }

    suspend fun confirmGrant(id: String, authorization: ScheduleAuthorization): Result<Unit> =
        safeApiCall { api.confirmGrant(id, confirmRunGrantBody(authorization)) }

    suspend fun revokeGrant(id: String, revision: String): Result<Unit> =
        safeApiCall { api.revokeGrant(id, RevokeScheduleMcpConsentRequest(revision)) }
}
