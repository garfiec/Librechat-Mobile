package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.data.datastore.ScheduleWatchList
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.request.ChatResumeRequest
import com.garfiec.librechat.core.model.request.ToolApprovalResolution
import com.garfiec.librechat.core.model.schedule.CreateScheduleRequest
import com.garfiec.librechat.core.model.schedule.FixedSchedulePause
import com.garfiec.librechat.core.model.schedule.FixedScheduleStop
import com.garfiec.librechat.core.model.schedule.RevokeScheduleMcpConsentRequest
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleAuthorization
import com.garfiec.librechat.core.model.schedule.ScheduleListResponse
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import com.garfiec.librechat.core.model.schedule.ScheduleRunHistory
import com.garfiec.librechat.core.model.schedule.ScheduleRunNowResponse
import com.garfiec.librechat.core.model.schedule.UpdateScheduleRequest
import com.garfiec.librechat.core.model.schedule.confirmRunGrantBody
import com.garfiec.librechat.core.model.schedule.confirmScheduleMcpConsentBody
import com.garfiec.librechat.core.network.api.SchedulesApi
import com.garfiec.librechat.core.network.sse.SseClient
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update

class ScheduleRepositoryImpl(
    private val schedulesApi: SchedulesApi,
    private val watchList: ScheduleWatchList,
    private val accounts: ActiveAccountProvider,
    private val sseClient: SseClient,
) : ScheduleRepository {

    override val attentionCount: Flow<Int> = watchList.attentionCount()

    override suspend fun acknowledgeAttention() {
        accounts.currentAccountId()?.let { watchList.acknowledgeAttention(it) }
    }

    private val refusedWrites = MutableStateFlow<Set<AccountId>>(emptySet())

    override val writesRefused: Flow<Boolean> =
        combine(accounts.state, refusedWrites) { state, refused -> (state as? AccountState.Resolved)?.id in refused }

    override fun noteWritesRefused() {
        val account = accounts.currentAccountId() ?: return
        refusedWrites.update { it + account }
    }

    override suspend fun listSchedules(): Result<ScheduleListResponse> {
        // Captured before the request, so a list that lands after an account switch is not stored
        // under the new account.
        val account = accounts.currentAccountId()
        val result = safeApiCall { schedulesApi.listSchedules() }
        if (result is Result.Success && account != null) watchList.replace(account, result.data.schedules)
        return result
    }

    override suspend fun getSchedule(id: String): Result<Schedule> =
        safeApiCall { schedulesApi.getSchedule(id) }

    override suspend fun createSchedule(request: CreateScheduleRequest): Result<Schedule> =
        safeApiCall { schedulesApi.createSchedule(request) }

    override suspend fun updateSchedule(
        id: String,
        request: UpdateScheduleRequest,
    ): Result<Schedule> {
        // A no-op edit is a 400 server-side. Answering it here keeps a Save on an untouched form
        // from reporting a failure the user cannot act on.
        if (request.isEmpty) return safeApiCall { schedulesApi.getSchedule(id) }
        return safeApiCall { schedulesApi.updateSchedule(id, request) }
    }

    override suspend fun deleteSchedule(id: String): Result<Unit> =
        safeApiCall { schedulesApi.deleteSchedule(id) }.let { result ->
            // `202` means a live run is still draining, which is still a successful delete from
            // the caller's point of view — the row will not fire again either way.
            when (result) {
                is Result.Success -> Result.Success(Unit)
                is Result.Error -> result
                is Result.Loading -> Result.Loading
            }
        }

    override suspend fun runScheduleNow(id: String): Result<ScheduleRunNowResponse> =
        safeApiCall { schedulesApi.runScheduleNow(id) }

    override suspend fun getMcpConsent(id: String): Result<ScheduleMcpConsentView> =
        safeApiCall { schedulesApi.getMcpConsent(id) }

    override suspend fun confirmMcpConsent(
        id: String,
        offerDigest: String,
        expectedRevision: String?,
        lifetimeHours: Int,
    ): Result<ScheduleMcpConsentView> = safeApiCall {
        schedulesApi.confirmMcpConsent(id, confirmScheduleMcpConsentBody(offerDigest, expectedRevision, lifetimeHours))
    }

    override suspend fun confirmMcpGrant(id: String, authorization: ScheduleAuthorization): Result<ScheduleMcpConsentView> =
        safeApiCall { schedulesApi.confirmMcpConsent(id, confirmRunGrantBody(authorization)) }

    override suspend fun getMcpOffer(agentId: String): Result<ScheduleMcpConsentView> =
        safeApiCall { schedulesApi.getMcpOffer(agentId) }

    override suspend fun revokeMcpConsent(id: String, expectedRevision: String): Result<Unit> =
        safeApiCall { schedulesApi.revokeMcpConsent(id, RevokeScheduleMcpConsentRequest(expectedRevision)) }

    override suspend fun listRunHistory(before: String?, limit: Int?): Result<ScheduleRunHistory> =
        safeApiCall { schedulesApi.listRunHistory(before, limit) }

    override suspend fun getFixedRunPause(runId: String): Result<FixedSchedulePause> =
        safeApiCall { schedulesApi.getFixedRunPause(runId) }

    override suspend fun getFixedRunStop(runId: String): Result<FixedScheduleStop> =
        safeApiCall { schedulesApi.getFixedRunStop(runId) }

    override suspend fun stopFixedRun(runId: String, stop: FixedScheduleStop): Result<Unit> =
        safeApiCall { schedulesApi.stopFixedRun(runId, stop.conversationId, stop.stopRef) }

    override suspend fun resumeFixedRun(
        pause: FixedSchedulePause,
        decisions: List<ToolApprovalResolution>,
    ): Result<Unit> = safeApiCall {
        schedulesApi.resumeFixedRun(
            approvalRef = pause.approvalRef,
            request = ChatResumeRequest(
                conversationId = pause.conversationId,
                actionId = pause.actionId,
                generationCreatedAt = pause.generationCreatedAt,
                endpoint = AGENTS_ENDPOINT,
                agentId = pause.agentId,
                decisions = decisions,
            ),
        )
    }

    override fun followFixedRun(runId: String): Flow<StreamEvent> =
        sseClient.connect("api/schedules/runs/${runId.encodeURLPathPart()}/stream", resume = true)

    private companion object {
        const val AGENTS_ENDPOINT = "agents"
    }
}
