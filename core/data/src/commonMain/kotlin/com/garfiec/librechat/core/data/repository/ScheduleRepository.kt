package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.request.ToolApprovalResolution
import com.garfiec.librechat.core.model.schedule.CreateScheduleRequest
import com.garfiec.librechat.core.model.schedule.FixedSchedulePause
import com.garfiec.librechat.core.model.schedule.FixedScheduleStop
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleAuthorization
import com.garfiec.librechat.core.model.schedule.ScheduleListResponse
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import com.garfiec.librechat.core.model.schedule.ScheduleRunHistory
import com.garfiec.librechat.core.model.schedule.ScheduleRunNowResponse
import com.garfiec.librechat.core.model.schedule.UpdateScheduleRequest
import kotlinx.coroutines.flow.Flow

/**
 * Scheduled chats. Server is the sole source of truth — no local cache, like
 * [ProjectRepository] and [McpRepository].
 *
 * Caching would be actively wrong here: `nextRunAt`, `lastRun` and `inFlight` all change without
 * this client doing anything, and a stale card claiming a run is still generating is worse than a
 * spinner. Each successful [listSchedules] also rewrites the
 * [com.garfiec.librechat.core.data.datastore.ScheduleWatchList] that run notifications compare
 * against; nothing on screen ever reads it.
 */
interface ScheduleRepository {

    /** How many of the active account's schedules need attention the user hasn't seen, as last listed. */
    val attentionCount: Flow<Int>

    /** The user has seen the schedules as last listed: drawer pill, badge and summary clear. */
    suspend fun acknowledgeAttention()

    /**
     * The active account's server answered a schedule write `501 SCHEDULES_NOT_SUPPORTED` since
     * launch: it is clustered whatever its config says, so every schedule screen is read-only.
     */
    val writesRefused: Flow<Boolean>

    /** Records that the active account's server refused a write as clustered (see [writesRefused]). */
    fun noteWritesRefused()

    /** The list AND the deployment's policy, which the editor needs before it can offer choices. */
    suspend fun listSchedules(): Result<ScheduleListResponse>

    suspend fun getSchedule(id: String): Result<Schedule>

    suspend fun createSchedule(request: CreateScheduleRequest): Result<Schedule>

    /**
     * Applies only what [request] carries.
     *
     * An empty request is answered locally with a read of the unchanged row — success, not a
     * refusal — because the server 400s an update that changes nothing and a Save on an untouched
     * form would then report a failure the user cannot act on. The caller therefore cannot tell an
     * empty edit from an applied one, which is deliberate: both leave the server as it was.
     */
    suspend fun updateSchedule(id: String, request: UpdateScheduleRequest): Result<Schedule>

    suspend fun deleteSchedule(id: String): Result<Unit>

    suspend fun runScheduleNow(id: String): Result<ScheduleRunNowResponse>

    /** The schedule's MCP consent (v0.8.9-rc1): status, targets and the offer to authorize. */
    suspend fun getMcpConsent(id: String): Result<ScheduleMcpConsentView>

    /**
     * Authorizes the offer identified by [offerDigest] for [lifetimeHours]. [expectedRevision] is
     * the view's `revision`, null for a first authorization. Never touches the schedule itself.
     */
    suspend fun confirmMcpConsent(
        id: String,
        offerDigest: String,
        expectedRevision: String?,
        lifetimeHours: Int,
    ): Result<ScheduleMcpConsentView>

    /** Records the owner's choice from the offer (0.8.10-rc1); the authorization names the grant it replaces. */
    suspend fun confirmMcpGrant(id: String, authorization: ScheduleAuthorization): Result<ScheduleMcpConsentView>

    /** What a schedule of [agentId] could be allowed, before it exists or once it moves to that agent. */
    suspend fun getMcpOffer(agentId: String): Result<ScheduleMcpConsentView>

    suspend fun revokeMcpConsent(id: String, expectedRevision: String): Result<Unit>

    /** One page of the caller's runs, newest first (0.8.10-rc1); [before] is the last page's `next`. */
    suspend fun listRunHistory(before: String? = null, limit: Int? = null): Result<ScheduleRunHistory>

    /** A fixed-chat run's pause and the references to decide it (0.8.10-rc1). */
    suspend fun getFixedRunPause(runId: String): Result<FixedSchedulePause>

    suspend fun getFixedRunStop(runId: String): Result<FixedScheduleStop>

    suspend fun stopFixedRun(runId: String, stop: FixedScheduleStop): Result<Unit>

    /** Sends the owner's decisions on [pause]; the run goes on in its own chat. */
    suspend fun resumeFixedRun(pause: FixedSchedulePause, decisions: List<ToolApprovalResolution>): Result<Unit>

    /**
     * Read-only attachment to a fixed-chat run that is generating (`GET /api/schedules/runs/:runId/stream`,
     * 0.8.10-rc1): a sync frame, then its deltas and final frame. Ends without an event when the
     * server answers 404 (the run ended or changed).
     */
    fun followFixedRun(runId: String): Flow<StreamEvent>
}
