package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.request.ChatResumeRequest
import com.garfiec.librechat.core.model.schedule.CreateScheduleRequest
import com.garfiec.librechat.core.model.schedule.FixedSchedulePause
import com.garfiec.librechat.core.model.schedule.FixedScheduleStop
import com.garfiec.librechat.core.model.schedule.FixedScheduleStopRequest
import com.garfiec.librechat.core.model.schedule.RevokeScheduleMcpConsentRequest
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleDeleteResponse
import com.garfiec.librechat.core.model.schedule.ScheduleListResponse
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import com.garfiec.librechat.core.model.schedule.ScheduleMcpOfferRequest
import com.garfiec.librechat.core.model.schedule.ScheduleRunHistory
import com.garfiec.librechat.core.model.schedule.ScheduleRunNowResponse
import com.garfiec.librechat.core.model.schedule.UpdateScheduleRequest
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.encodeURLPathPart
import io.ktor.http.path
import kotlinx.serialization.json.JsonObject

/**
 * Scheduled chats (v0.8.8-rc2).
 *
 * **Mounted is not enabled.** The router is registered unconditionally, so a 404 here proves only
 * that the server predates the feature — never that a deployment has it turned off. Enablement is
 * `interface.schedules` plus the SCHEDULES permission, asked before any of this is called.
 *
 * Only [listSchedules] answers a wrapper; every other route answers a bare [Schedule].
 */
class SchedulesApi constructor(
    private val client: HttpClient,
) {
    suspend fun listSchedules(): ScheduleListResponse =
        client.get { url { path("api/schedules") } }.body()

    suspend fun getSchedule(id: String): Schedule =
        client.get { url { path("api/schedules/${id.encodeURLPathPart()}") } }.body()

    /** `201`, or the existing row when `clientRequestId` has been seen before. */
    suspend fun createSchedule(request: CreateScheduleRequest): Schedule =
        client.post {
            url { path("api/schedules") }
            setBody(request)
        }.body()

    /** Sends only the fields the caller set; everything omitted is left as it is. */
    suspend fun updateSchedule(id: String, request: UpdateScheduleRequest): Schedule =
        client.patch {
            url { path("api/schedules/${id.encodeURLPathPart()}") }
            setBody(request)
        }.body()

    /** `200` erased, `202` still draining a live run. Never touches the schedule engine. */
    suspend fun deleteSchedule(id: String): ScheduleDeleteResponse =
        client.delete { url { path("api/schedules/${id.encodeURLPathPart()}") } }.body()

    suspend fun runScheduleNow(id: String): ScheduleRunNowResponse =
        client.post { url { path("api/schedules/${id.encodeURLPathPart()}/run") } }.body()

    /**
     * The MCP consent view (v0.8.9-rc1). Readable by anyone who can see the schedule (no
     * SCHEDULES permission check on this route); confirm needs USE + CREATE.
     */
    suspend fun getMcpConsent(id: String): ScheduleMcpConsentView =
        client.get { url { path("api/schedules/${id.encodeURLPathPart()}/mcp-consent") } }.body()

    /**
     * What a schedule of [agentId] could be allowed before it exists, or once an edit moves it to
     * another agent (0.8.10-rc1). Needs SCHEDULES CREATE.
     */
    suspend fun getMcpOffer(agentId: String): ScheduleMcpConsentView =
        client.post {
            url { path("api/schedules/mcp-consent/offer") }
            setBody(ScheduleMcpOfferRequest(agentId))
        }.body()

    /** [body] from `confirmRunGrantBody` (or `confirmScheduleMcpConsentBody` before 0.8.10-rc1). */
    suspend fun confirmMcpConsent(id: String, body: JsonObject): ScheduleMcpConsentView =
        client.post {
            url { path("api/schedules/${id.encodeURLPathPart()}/mcp-consent") }
            setBody(body)
        }.body()

    /** `204` with no body. */
    suspend fun revokeMcpConsent(id: String, request: RevokeScheduleMcpConsentRequest) {
        client.delete {
            url { path("api/schedules/${id.encodeURLPathPart()}/mcp-consent") }
            setBody(request)
        }
    }

    /**
     * One page of the caller's runs across their schedules, newest first (0.8.10-rc1). [before] is
     * a page's `next`; a cursor this server did not issue is a 400 `invalid_cursor`.
     */
    suspend fun listRunHistory(before: String?, limit: Int?): ScheduleRunHistory =
        client.get {
            url { path("api/schedules/runs") }
            before?.let { parameter("before", it) }
            limit?.let { parameter("limit", it) }
        }.body()

    /** A fixed-chat run's pause with fresh references; 404 `FIXED_PAUSE_NOT_FOUND` once it is not paused. */
    suspend fun getFixedRunPause(runId: String): FixedSchedulePause =
        client.get { url { path("api/schedules/runs/${runId.encodeURLPathPart()}/pause") } }.body()

    /** What a Stop of a fixed-chat run sends; 404 once the run has ended. */
    suspend fun getFixedRunStop(runId: String): FixedScheduleStop =
        client.get { url { path("api/schedules/runs/${runId.encodeURLPathPart()}/stop") } }.body()

    suspend fun stopFixedRun(runId: String, conversationId: String, stopRef: String) {
        client.post {
            url { path("api/schedules/runs/${runId.encodeURLPathPart()}/stop") }
            header(FIXED_STOP_HEADER, stopRef)
            setBody(FixedScheduleStopRequest(conversationId))
        }
    }

    /**
     * Resolves a fixed-chat run's pause through the ordinary resume route, authorized by the
     * pause's `approvalRef` alone. Only acks: the run goes on in the schedule's own chat.
     * 409 `FIXED_RESUME_TARGET_CHANGED` when the pause is gone or has moved.
     */
    suspend fun resumeFixedRun(approvalRef: String, request: ChatResumeRequest) {
        client.post {
            url { path("api/agents/chat/resume") }
            header(FIXED_APPROVAL_HEADER, approvalRef)
            setBody(request)
        }
    }

    private companion object {
        const val FIXED_STOP_HEADER = "x-librechat-fixed-stop-token"
        const val FIXED_APPROVAL_HEADER = "x-librechat-fixed-approval-token"
    }
}
