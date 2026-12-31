package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.model.events.CreateEventAutomationRequest
import com.garfiec.librechat.core.model.events.EventActivityPage
import com.garfiec.librechat.core.model.events.EventAutomationEdit
import com.garfiec.librechat.core.model.events.EventConnection
import com.garfiec.librechat.core.model.events.EventRun
import com.garfiec.librechat.core.model.events.EventRunReceipt
import com.garfiec.librechat.core.model.events.EventSubscription
import com.garfiec.librechat.core.model.events.EventSubscriptionsResponse
import com.garfiec.librechat.core.model.events.EventTestResult
import com.garfiec.librechat.core.model.events.RenewEventGrant
import com.garfiec.librechat.core.model.events.RunEventRequest
import com.garfiec.librechat.core.model.events.SetEventEnabledRequest
import com.garfiec.librechat.core.model.events.TestEventRequest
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

    suspend fun create(request: CreateEventAutomationRequest): Result<EventSubscription> = safeApiCall { api.create(request) }

    suspend fun update(
        automation: EventSubscription,
        edit: EventAutomationEdit,
        renewal: RenewEventGrant?,
    ): Result<EventSubscription> =
        safeApiCall { api.update(automation.id, edit.toBody(automation.revision, renewal)) }

    suspend fun test(id: String, type: String): Result<EventTestResult> = safeApiCall { api.test(id, TestEventRequest(type)) }

    /** The key [runReceipt] takes. */
    suspend fun run(automation: EventSubscription): Result<String> =
        safeApiCall { api.run(automation.id, RunEventRequest(automation.revision)).key }

    suspend fun runReceipt(id: String, key: String): Result<EventRunReceipt> = safeApiCall { api.runReceipt(id, key) }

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
